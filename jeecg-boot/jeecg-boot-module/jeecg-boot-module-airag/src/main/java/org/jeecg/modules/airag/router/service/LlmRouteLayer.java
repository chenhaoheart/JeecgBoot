package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.RouteCandidate;
import org.jeecg.modules.airag.router.model.RouteClarify;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 第 4 层：LLM 路由层。把有权限的路由目录（精简版）+ 用户消息 + 上下文交给配置的 LLM，
 * 要求输出结构化 JSON（routeCode/args/confidence/reason/clarify）；提示词来自 AI应用管理（airag_app）。
 * JSON 非法/routeCode 不在目录时按配置重试；仍失败返回澄清兜底，调用异常由上层回退现有 LLM+工具循环。
 */
@Slf4j
@Component
public class LlmRouteLayer {

    @Autowired(required = false)
    private AIChatHandler aiChatHandler;

    @Autowired
    private RouterPromptService promptService;

    @Autowired
    private AgentRouterProperties properties;

    @Data
    public static class LlmOutcome {
        private String routeCode;
        private Map<String, Object> args = new LinkedHashMap<>();
        private double confidence;
        private String reason;
        /** 模型显式返回的澄清（可为空） */
        private RouteClarify clarify;
        /** 需要上层用默认文案/候选路由合成澄清 */
        private boolean clarifyFallback;
        /** LLM 路由层是否因异常放弃（上层可回退兜底） */
        private boolean failed;
    }

    public LlmOutcome route(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                            RouteTrace trace, List<RouteCandidate> suggestedCandidates) {
        RouteSettings settings = snapshot.getSettings();
        if (aiChatHandler == null) {
            trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "skipped", "reason", "ai chat handler unavailable"));
            return null;
        }
        Double llmThreshold = settings.getDouble(RouteConstants.CFG_LLM_THRESHOLD);
        if (llmThreshold == null) {
            trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "skipped", "reason", "llm_threshold missing"));
            return null;
        }
        List<AgentRoute> routes = buildCatalog(snapshot, allowedCodes);
        if (routes.isEmpty()) {
            trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "skipped", "reason", "no allowed routes"));
            return null;
        }
        AgentRoute suggestedRoute = suggestedCandidates == null || suggestedCandidates.isEmpty()
                ? null : snapshot.route(suggestedCandidates.get(0).getRouteCode());
        String systemPrompt = promptService.loadLlmPrompt(suggestedRoute == null ? null : suggestedRoute.getLlmPrompt());
        if (StringUtils.isBlank(systemPrompt)) {
            trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "skipped", "reason", "llm prompt missing"));
            return null;
        }
        Integer maxRetries = settings.getInt(RouteConstants.CFG_LLM_MAX_RETRIES);
        int retries = maxRetries == null || maxRetries < 0 ? 0 : maxRetries;
        JSONObject payload = buildPayload(ctx, snapshot, routes, suggestedCandidates);
        List<dev.langchain4j.data.message.ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(systemPrompt));
        messages.add(UserMessage.from(payload.toJSONString()));

        String lastError = null;
        JSONObject usageTotal = new JSONObject(true);
        for (int attempt = 0; attempt <= retries; attempt++) {
            JSONObject resp;
            try {
                AIChatParams params = new AIChatParams();
                params.setTemperature(properties.getLlmTemperature());
                params.setTimeout(properties.getLlmTimeoutMs());
                resp = aiChatHandler.completionsWithUsage(properties.getLlmModelId(), messages, params);
            } catch (Exception e) {
                log.warn("[AgentRouter]LLM 路由层调用失败，降级现有 LLM+工具循环: {}", e.getMessage());
                trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "error", "reason", e.getMessage()));
                LlmOutcome failedOutcome = new LlmOutcome();
                failedOutcome.setFailed(true);
                return failedOutcome;
            }
            accumulateUsage(usageTotal, resp);
            String text = resp == null ? null : resp.getString("text");
            try {
                Parsed parsed = parseOutput(text, allowedCodes);
                trace.putTokenUsage("llm", buildUsageRecord(usageTotal, attempt + 1, properties.getLlmModelId()));
                finalizeOutcome(parsed, llmThreshold, snapshot, ctx, allowedCodes, trace, attempt + 1);
                if (parsed.routeCode == null || parsed.confidence < llmThreshold) {
                    LlmOutcome outcome = new LlmOutcome();
                    outcome.setConfidence(parsed.confidence);
                    outcome.setReason(parsed.reason);
                    if (parsed.clarify != null) {
                        outcome.setClarify(parsed.clarify);
                    } else {
                        outcome.setClarifyFallback(true);
                    }
                    return outcome;
                }
                LlmOutcome outcome = new LlmOutcome();
                outcome.setRouteCode(parsed.routeCode);
                outcome.setArgs(parsed.args);
                outcome.setConfidence(parsed.confidence);
                outcome.setReason(StringUtils.defaultIfBlank(parsed.reason, "llm:" + parsed.routeCode));
                return outcome;
            } catch (Exception e) {
                lastError = e.getMessage();
                log.warn("[AgentRouter]LLM 路由输出非法（第{}次）：{}", attempt + 1, lastError);
                if (attempt < retries) {
                    String retryTemplate = settings.getString(RouteConstants.CFG_LLM_RETRY_TEMPLATE);
                    if (StringUtils.isNotBlank(retryTemplate)) {
                        messages.add(UserMessage.from(retryTemplate.replace("{error}", StringUtils.defaultString(lastError))));
                    }
                }
            }
        }
        trace.putTokenUsage("llm", buildUsageRecord(usageTotal, retries + 1, properties.getLlmModelId()));
        trace.putCandidate(RouteConstants.LAYER_LLM, Map.of("status", "invalid_after_retry",
                "reason", StringUtils.defaultString(lastError)));
        LlmOutcome clarify = new LlmOutcome();
        clarify.setClarifyFallback(true);
        return clarify;
    }

    private void finalizeOutcome(Parsed parsed, double threshold, RouteSnapshot snapshot, RouteContext ctx,
                                 Set<String> allowedCodes, RouteTrace trace, int attempts) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", "ok");
        detail.put("attempts", attempts);
        detail.put("routeCode", parsed.routeCode);
        detail.put("confidence", parsed.confidence);
        detail.put("threshold", threshold);
        detail.put("reason", parsed.reason);
        detail.put("hasClarify", parsed.clarify != null);
        detail.put("args", parsed.args);
        trace.putCandidate(RouteConstants.LAYER_LLM, detail);
    }

    private static void accumulateUsage(JSONObject total, JSONObject resp) {
        if (resp == null) {
            return;
        }
        for (String key : List.of("inputTokens", "outputTokens", "totalTokens")) {
            long value = resp.getLongValue(key);
            if (value > 0) {
                total.put(key, total.getLongValue(key) + value);
            }
        }
        if (resp.getBooleanValue("estimated")) {
            total.put("estimated", true);
        }
    }

    private static JSONObject buildUsageRecord(JSONObject total, int calls, String modelId) {
        JSONObject record = new JSONObject(true);
        record.putAll(total);
        record.put("calls", calls);
        if (StringUtils.isNotBlank(modelId)) {
            record.put("modelId", modelId);
        }
        return record;
    }

    private List<AgentRoute> buildCatalog(RouteSnapshot snapshot, Set<String> allowedCodes) {
        List<AgentRoute> routes = new ArrayList<>();
        for (AgentRoute route : snapshot.getRoutes()) {
            if (route != null && RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                    && allowedCodes.contains(route.getCode())) {
                routes.add(route);
            }
        }
        return routes;
    }

    private JSONObject buildPayload(RouteContext ctx, RouteSnapshot snapshot, List<AgentRoute> routes,
                                    List<RouteCandidate> suggestedCandidates) {
        JSONObject payload = new JSONObject(true);
        payload.put("userMessage", ctx.getUserMessage());
        JSONObject context = new JSONObject(true);
        context.put("pagePath", ctx.getPagePath());
        context.put("sessionType", ctx.getSessionType());
        context.put("pageContext", ctx.safePageContext());
        context.put("reportContext", ctx.safeReportContext());
        payload.put("context", context);
        payload.put("recentTurns", ctx.getRecentTurns() == null ? new ArrayList<>() : ctx.getRecentTurns());
        JSONArray routeArray = new JSONArray();
        for (AgentRoute route : routes) {
            JSONObject item = new JSONObject(true);
            item.put("code", route.getCode());
            item.put("name", route.getName());
            item.put("targetType", route.getTargetType());
            item.put("description", route.getDescription());
            item.put("whenToUse", route.getWhenToUse());
            item.put("paramSchema", parseJsonOrString(route.getParamSchema()));
            List<String> requiredArgs = new ArrayList<>();
            List<RouteParamSpec> specs = snapshot.getParamSchemas().getOrDefault(route.getCode(), new ArrayList<>());
            for (RouteParamSpec spec : specs) {
                if (spec.isRequired()) {
                    requiredArgs.add(spec.getName());
                }
            }
            item.put("requiredArgs", requiredArgs);
            routeArray.add(item);
        }
        payload.put("routes", routeArray);
        if (suggestedCandidates != null && !suggestedCandidates.isEmpty()) {
            List<String> codes = new ArrayList<>();
            for (RouteCandidate candidate : suggestedCandidates) {
                if (candidate != null && StringUtils.isNotBlank(candidate.getRouteCode())) {
                    codes.add(candidate.getRouteCode());
                }
            }
            payload.put("suggestedRouteCodes", codes);
        }
        return payload;
    }

    private static Object parseJsonOrString(String json) {
        if (StringUtils.isBlank(json)) {
            return new JSONObject();
        }
        try {
            return JSON.parse(json);
        } catch (Exception e) {
            return json;
        }
    }

    private static class Parsed {
        String routeCode;
        Map<String, Object> args = new LinkedHashMap<>();
        double confidence;
        String reason;
        RouteClarify clarify;
    }

    private Parsed parseOutput(String text, Set<String> allowedCodes) {
        JSONObject obj = OpenAiCompatDecisionClient.parseJsonObject(text);
        Parsed parsed = new Parsed();
        parsed.routeCode = StringUtils.trimToNull(obj.getString("routeCode"));
        if (parsed.routeCode != null && !allowedCodes.contains(parsed.routeCode)) {
            throw new IllegalArgumentException("routeCode not in catalog: " + parsed.routeCode);
        }
        JSONObject argsObj = obj.getJSONObject("args");
        if (argsObj != null) {
            parsed.args.putAll(argsObj);
        }
        Object confidence = obj.get("confidence");
        if (confidence instanceof Number number) {
            parsed.confidence = number.doubleValue();
        } else if (confidence != null) {
            try {
                parsed.confidence = Double.parseDouble(confidence.toString().trim());
            } catch (Exception ignored) {
                parsed.confidence = 0.0;
            }
        }
        parsed.reason = obj.getString("reason");
        parsed.clarify = parseClarify(obj.getJSONObject("clarify"));
        if (parsed.routeCode == null && parsed.clarify == null) {
            throw new IllegalArgumentException("missing routeCode and clarify");
        }
        return parsed;
    }

    private RouteClarify parseClarify(JSONObject clarifyObj) {
        if (clarifyObj == null || clarifyObj.isEmpty()) {
            return null;
        }
        RouteClarify clarify = new RouteClarify();
        clarify.setQuestion(clarifyObj.getString("question"));
        JSONArray options = clarifyObj.getJSONArray("options");
        List<ClarifyOption> list = new ArrayList<>();
        if (options != null) {
            for (Object item : options) {
                if (!(item instanceof JSONObject opt)) {
                    continue;
                }
                ClarifyOption option = new ClarifyOption();
                option.setCode(opt.getString("code"));
                option.setLabel(opt.getString("label"));
                option.setRouteCode(opt.getString("routeCode"));
                JSONObject argsObj = opt.getJSONObject("args");
                if (argsObj != null) {
                    option.setArgs(new LinkedHashMap<>(argsObj));
                }
                list.add(option);
            }
        }
        clarify.setOptions(list);
        return clarify;
    }
}