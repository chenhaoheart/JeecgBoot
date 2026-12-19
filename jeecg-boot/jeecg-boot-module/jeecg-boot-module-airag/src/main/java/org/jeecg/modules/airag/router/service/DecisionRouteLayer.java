package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.RouteCandidate;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.spi.DecisionClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 第 3 层：决策路由（固定选项单选）。
 * 语义层收窄到 2~5 个候选后，调用 OpenAI 兼容 Decision API 从固定选项中单选；
 * 提示词来自 AI应用管理（airag_app），选项来自 ai_agent_route 路由目录，阈值来自 ai_agent_route_config。
 */
@Slf4j
@Component
public class DecisionRouteLayer {

    @Autowired(required = false)
    private DecisionClient decisionClient;

    @Autowired
    private RouterPromptService promptService;

    @Autowired
    private RouteParamValidator paramValidator;

    @Autowired
    private AgentRouterProperties properties;

    @Data
    public static class DecisionOutcome {
        private String routeCode;
        private Map<String, Object> args = new LinkedHashMap<>();
        private double confidence;
        private String reason;
        private List<String> missingArgs = new ArrayList<>();
        private boolean valid;
    }

    public DecisionOutcome decide(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                                  List<RouteCandidate> candidates, RouteTrace trace) {
        RouteSettings settings = snapshot.getSettings();
        if (decisionClient == null) {
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "skipped", "reason", "decision client unavailable"));
            return null;
        }
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        Double threshold = settings.getDouble(RouteConstants.CFG_DECISION_THRESHOLD);
        if (threshold == null) {
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "skipped", "reason", "decision_threshold missing"));
            return null;
        }
        Integer minCandidates = settings.getInt(RouteConstants.CFG_SEMANTIC_MIN_CANDIDATES);
        Integer maxOptions = settings.getInt(RouteConstants.CFG_DECISION_MAX_OPTIONS);
        if (maxOptions == null) {
            maxOptions = settings.getInt(RouteConstants.CFG_SEMANTIC_MAX_CANDIDATES);
        }
        int max = maxOptions == null || maxOptions < 1 ? candidates.size() : maxOptions;
        int min = minCandidates == null ? 0 : minCandidates;

        List<AgentRoute> options = new ArrayList<>();
        List<String> allowedChoices = new ArrayList<>();
        for (RouteCandidate candidate : candidates) {
            if (candidate == null || options.size() >= max) {
                continue;
            }
            AgentRoute route = snapshot.route(candidate.getRouteCode());
            if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                    || !allowedCodes.contains(route.getCode())) {
                continue;
            }
            options.add(route);
            allowedChoices.add(route.getCode());
        }
        if (options.size() < min || options.isEmpty()) {
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "skipped",
                    "reason", "not enough candidates", "candidates", allowedChoices));
            return null;
        }
        AgentRoute topRoute = options.get(0);
        String systemPrompt = promptService.loadDecisionPrompt(topRoute.getDecisionPrompt());
        if (StringUtils.isBlank(systemPrompt)) {
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "skipped", "reason", "decision prompt missing"));
            return null;
        }

        JSONObject payload = buildPayload(ctx, snapshot, options);
        DecisionClient.DecisionRequest request = new DecisionClient.DecisionRequest();
        request.setSystemPrompt(systemPrompt);
        request.setUserPayload(payload);
        request.setAllowedChoices(allowedChoices);
        request.setModelId(properties.getDecisionModelId());
        request.setTemperature(properties.getDecisionTemperature());
        request.setTimeoutMs(properties.getDecisionTimeoutMs());

        DecisionClient.DecisionResponse response;
        try {
            response = decisionClient.decide(request);
        } catch (Exception e) {
            log.warn("[AgentRouter]决策层调用失败，降级 LLM 路由层: {}", e.getMessage());
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "error",
                    "reason", e.getMessage(), "options", allowedChoices));
            return null;
        }
        if (response == null) {
            trace.putCandidate(RouteConstants.LAYER_DECISION, Map.of("status", "empty", "options", allowedChoices));
            return null;
        }
        if (response.getTokenUsage() != null) {
            trace.putTokenUsage("decision", response.getTokenUsage());
        }
        String choice = StringUtils.trimToNull(response.getChoice());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", "ok");
        detail.put("options", allowedChoices);
        detail.put("choice", choice);
        detail.put("confidence", response.getConfidence());
        detail.put("threshold", threshold);
        detail.put("reason", response.getReason());
        detail.put("modelId", properties.getDecisionModelId());
        if (choice == null || "OTHER".equalsIgnoreCase(choice)) {
            detail.put("result", "OTHER");
            trace.putCandidate(RouteConstants.LAYER_DECISION, detail);
            return null;
        }
        AgentRoute chosen = null;
        for (AgentRoute route : options) {
            if (route.getCode().equals(choice)) {
                chosen = route;
                break;
            }
        }
        if (chosen == null) {
            detail.put("result", "invalid_choice");
            trace.putCandidate(RouteConstants.LAYER_DECISION, detail);
            return null;
        }
        if (response.getConfidence() < threshold) {
            detail.put("result", "low_confidence");
            trace.putCandidate(RouteConstants.LAYER_DECISION, detail);
            return null;
        }
        RouteParamValidator.Result validated = paramValidator.validate(chosen, ctx, new LinkedHashMap<>(), snapshot);
        DecisionOutcome outcome = new DecisionOutcome();
        outcome.setRouteCode(chosen.getCode());
        outcome.setArgs(validated.getArgs());
        outcome.setConfidence(response.getConfidence());
        outcome.setReason(StringUtils.defaultIfBlank(response.getReason(), "decision:" + chosen.getCode()));
        outcome.setValid(validated.isValid());
        if (!validated.isValid()) {
            outcome.setMissingArgs(new ArrayList<>(validated.getMissingArgs()));
            detail.put("result", "missing_args");
            detail.put("missingArgs", validated.getMissingArgs());
        } else {
            detail.put("result", "selected");
        }
        trace.putCandidate(RouteConstants.LAYER_DECISION, detail);
        return outcome;
    }

    private JSONObject buildPayload(RouteContext ctx, RouteSnapshot snapshot, List<AgentRoute> options) {
        JSONObject payload = new JSONObject(true);
        payload.put("userMessage", ctx.getUserMessage());
        JSONObject context = new JSONObject(true);
        context.put("reportContext", ctx.safeReportContext());
        context.put("pagePath", ctx.getPagePath());
        context.put("sessionType", ctx.getSessionType());
        context.put("pageContext", ctx.safePageContext());
        payload.put("context", context);
        payload.put("recentTurns", ctx.getRecentTurns() == null ? new ArrayList<>() : ctx.getRecentTurns());

        JSONArray optionArray = new JSONArray();
        for (AgentRoute route : options) {
            JSONObject item = new JSONObject(true);
            item.put("code", route.getCode());
            item.put("name", route.getName());
            item.put("whenToUse", route.getWhenToUse());
            item.put("description", route.getDescription());
            List<String> requiredArgs = new ArrayList<>();
            List<RouteParamSpec> specs = snapshot.getParamSchemas().getOrDefault(route.getCode(), new ArrayList<>());
            for (RouteParamSpec spec : specs) {
                if (spec.isRequired()) {
                    requiredArgs.add(spec.getName());
                }
            }
            item.put("requiredArgs", requiredArgs);
            optionArray.add(item);
        }
        payload.put("options", optionArray);
        return payload;
    }
}