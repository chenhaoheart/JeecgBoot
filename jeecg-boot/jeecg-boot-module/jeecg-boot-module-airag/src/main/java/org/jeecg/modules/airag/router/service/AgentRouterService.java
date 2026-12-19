package org.jeecg.modules.airag.router.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.PendingRoute;
import org.jeecg.modules.airag.router.model.RouteCandidate;
import org.jeecg.modules.airag.router.model.RouteClarify;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 通用智能体分层意图路由（Agent 分诊器）编排入口。
 * 第 0 层权限过滤 → 规则层 → 语义层 → 决策层 → LLM 路由层 → 澄清/兜底。
 * 语义/决策/LLM 层在后续阶段接入；任一层不可用或异常都降级到下一层，最终兜底现有 LLM+工具循环。
 */
@Slf4j
@Service
public class AgentRouterService {

    @Autowired
    private RouteRegistry routeRegistry;

    @Autowired(required = false)
    private RoutePermissionProvider permissionProvider;

    @Autowired
    private RuleRouteLayer ruleRouteLayer;

    @Autowired
    private RouteParamValidator paramValidator;

    @Autowired
    private ClarifyService clarifyService;

    @Autowired
    private RouteLogService routeLogService;

    @Autowired
    private AgentRouterProperties properties;

    @Autowired(required = false)
    private SemanticRouteLayer semanticRouteLayer;

    @Autowired(required = false)
    private DecisionRouteLayer decisionRouteLayer;

    @Autowired(required = false)
    private LlmRouteLayer llmRouteLayer;

    //update-begin---author:zcode---date:20261219---for:【通用智能体】路由阶段2/3/4 语义层、决策层与LLM路由层接入-----------
    public RouteDecision route(RouteContext ctx) {
        long start = System.currentTimeMillis();
        if (ctx == null) {
            ctx = new RouteContext();
        }
        String traceId = StringUtils.isNotBlank(ctx.getTraceId()) ? ctx.getTraceId()
                : UUID.randomUUID().toString().replace("-", "");
        ctx.setTraceId(traceId);
        RouteTrace trace = new RouteTrace(traceId);
        RouteSnapshot snapshot = routeRegistry.load();
        RouteSettings settings = snapshot.getSettings();
        Integer maxChars = settings.getInt(RouteConstants.CFG_LOG_MESSAGE_MAX_CHARS);
        if (maxChars != null) {
            ctx.setLogMessageMaxChars(maxChars);
        }

        RouteDecision decision = null;
        String finalResult = null;
        try {
            Set<String> permissions = resolvePermissions(ctx);
            Set<String> allowedCodes = allowedCodes(snapshot, permissions);

            // 1) 前端快捷指令/按钮直接携带路由编码
            if (StringUtils.isNotBlank(ctx.getDirectRouteCode())) {
                decision = routeDirect(ctx, snapshot, allowedCodes, trace);
            }
            // 2) 澄清 pendingRoute 回执/补参/路由回执
            if (decision == null) {
                decision = tryPending(ctx, snapshot, allowedCodes, trace);
            }
            // 3) 规则层
            if (decision == null) {
                decision = tryRule(ctx, snapshot, allowedCodes, trace);
            }
            // 4) 后续阶段：语义层 / 决策层 / LLM 路由层（由子类阶段接入）
            if (decision == null) {
                decision = routeAfterRules(ctx, snapshot, allowedCodes, trace);
            }
            // 5) 兜底：现有 LLM + 工具循环
            if (decision == null) {
                decision = fallbackDecision(settings);
                trace.putCandidate(RouteConstants.LAYER_FALLBACK, "no layer matched");
            }
            decision.setTraceId(traceId);
            if (decision.isClarify() && !decision.isDenied()) {
                clarifyService.savePendingFromDecision(decision, ctx, snapshot);
            }
            finalResult = RouteLogService.resultOf(decision);
        } catch (Exception e) {
            log.error("[AgentRouter]路由过程异常，降级现有 LLM+工具循环: {}", e.getMessage(), e);
            decision = fallbackDecision(settings);
            decision.setTraceId(traceId);
            decision.setReason("router error: " + e.getMessage());
            finalResult = RouteConstants.RESULT_ERROR;
        } finally {
            routeLogService.log(ctx, decision, trace, start, finalResult);
        }
        return decision;
    }

    /**
     * 规则层之后的扩展点：阶段 2 语义层；后续阶段继续接决策层、LLM 路由层。
     */
    protected RouteDecision routeAfterRules(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes, RouteTrace trace) {
        List<RouteCandidate> semanticCandidates = new ArrayList<>();
        if (semanticRouteLayer != null) {
            try {
                SemanticRouteLayer.SemanticResult semantic = semanticRouteLayer.match(ctx, snapshot, allowedCodes, trace);
                if (semantic != null) {
                    if (semantic.isHighConfidence() && !semantic.getRanked().isEmpty()) {
                        RouteCandidate top = semantic.getRanked().get(0);
                        AgentRoute route = snapshot.route(top.getRouteCode());
                        if (route != null && allowedCodes.contains(route.getCode())) {
                            RouteParamValidator.Result validated = paramValidator.validate(route, ctx, new LinkedHashMap<>(), snapshot);
                            if (validated.isValid()) {
                                return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_SEMANTIC,
                                        top.getScore(), semantic.getReason(), snapshot, trace);
                            }
                            trace.putCandidate(RouteConstants.LAYER_SEMANTIC + "_MISSING_ARGS", validated.getMissingArgs());
                            semanticCandidates.add(top);
                        }
                    } else if (semantic.getDecisionCandidates() != null) {
                        semanticCandidates.addAll(semantic.getDecisionCandidates());
                    }
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]语义层异常已跳过: {}", e.getMessage());
                trace.putCandidate(RouteConstants.LAYER_SEMANTIC + "_ERROR", e.getMessage());
            }
        }
        return routeAfterSemantic(ctx, snapshot, allowedCodes, trace, semanticCandidates);
    }

    /**
     * 语义层之后进入决策层（固定选项单选）；决策层不可用或低置信时继续后续层。
     */
    protected RouteDecision routeAfterSemantic(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                                               RouteTrace trace, List<RouteCandidate> semanticCandidates) {
        List<RouteCandidate> nextCandidates = semanticCandidates == null ? new ArrayList<>() : new ArrayList<>(semanticCandidates);
        if (decisionRouteLayer != null && !nextCandidates.isEmpty()) {
            try {
                DecisionRouteLayer.DecisionOutcome outcome = decisionRouteLayer.decide(ctx, snapshot, allowedCodes, nextCandidates, trace);
                if (outcome != null && outcome.getRouteCode() != null) {
                    AgentRoute route = snapshot.route(outcome.getRouteCode());
                    if (route != null && allowedCodes.contains(route.getCode())) {
                        if (outcome.isValid()) {
                            return routedDecision(route, outcome.getArgs(), RouteConstants.LAYER_DECISION,
                                    outcome.getConfidence(), outcome.getReason(), snapshot, trace);
                        }
                        // 决策已选定路由但缺必填参数：把该路由作为建议路由交给后续 LLM 路由层补参
                        nextCandidates = new ArrayList<>();
                        nextCandidates.add(new RouteCandidate(route.getCode(), route.getName(), outcome.getConfidence(), null));
                        trace.putCandidate(RouteConstants.LAYER_DECISION + "_SUGGESTED", route.getCode());
                    }
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]决策层异常已跳过: {}", e.getMessage());
                trace.putCandidate(RouteConstants.LAYER_DECISION + "_ERROR", e.getMessage());
            }
        }
        return routeAfterDecision(ctx, snapshot, allowedCodes, trace, nextCandidates);
    }

    /**
     * 决策层之后进入 LLM 路由层：模糊/多意图/需要推理参数的请求由配置的路由提示词输出结构化 JSON；
     * 低置信/缺必填参数进入澄清，模型调用异常/不可用时返回 null 由 route() 兜底现有 LLM+工具循环。
     */
    protected RouteDecision routeAfterDecision(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                                               RouteTrace trace, List<RouteCandidate> suggestedCandidates) {
        if (llmRouteLayer == null) {
            return null;
        }
        try {
            LlmRouteLayer.LlmOutcome outcome = llmRouteLayer.route(ctx, snapshot, allowedCodes, trace, suggestedCandidates);
            if (outcome == null || outcome.isFailed()) {
                return null;
            }
            RouteSettings settings = snapshot.getSettings();
            if (outcome.getClarify() != null || outcome.isClarifyFallback()) {
                RouteClarify clarify = outcome.getClarify();
                List<ClarifyOption> rawOptions = clarify == null || clarify.getOptions() == null
                        ? new ArrayList<>() : clarify.getOptions();
                List<ClarifyOption> filtered = filterClarifyOptions(rawOptions, snapshot, allowedCodes);
                if (filtered.isEmpty()) {
                    List<AgentRoute> optionRoutes = new ArrayList<>();
                    if (suggestedCandidates != null) {
                        for (RouteCandidate candidate : suggestedCandidates) {
                            AgentRoute route = candidate == null ? null : snapshot.route(candidate.getRouteCode());
                            if (route != null && RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                                    && allowedCodes.contains(route.getCode()) && !optionRoutes.contains(route)) {
                                optionRoutes.add(route);
                            }
                        }
                    }
                    if (optionRoutes.isEmpty()) {
                        for (AgentRoute route : snapshot.getRoutes()) {
                            if (route != null && RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                                    && allowedCodes.contains(route.getCode())) {
                                optionRoutes.add(route);
                            }
                        }
                    }
                    filtered = clarifyService.optionsFromRoutes(optionRoutes, settings);
                }
                List<ClarifyOption> normalized = clarifyService.normalizeOptions(filtered, settings);
                String question = clarify != null && StringUtils.isNotBlank(clarify.getQuestion())
                        ? clarify.getQuestion() : settings.getString(RouteConstants.CFG_DEFAULT_QUESTION);
                RouteDecision decision = new RouteDecision();
                decision.setTargetType(RouteConstants.TARGET_CLARIFY);
                decision.setLayer(RouteConstants.LAYER_CLARIFY);
                decision.setConfidence(outcome.getConfidence());
                decision.setReason(StringUtils.defaultIfBlank(outcome.getReason(), "llm clarify"));
                decision.setClarify(new RouteClarify(StringUtils.defaultString(question), normalized));
                trace.putCandidate(RouteConstants.LAYER_CLARIFY, "options=" + normalized.size());
                return decision;
            }
            if (StringUtils.isNotBlank(outcome.getRouteCode())) {
                AgentRoute route = snapshot.route(outcome.getRouteCode());
                if (route == null || !allowedCodes.contains(route.getCode())) {
                    return null;
                }
                RouteParamValidator.Result validated = paramValidator.validate(route, ctx, outcome.getArgs(), snapshot);
                if (!validated.isValid()) {
                    RouteDecision decision = missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_LLM, trace);
                    decision.setArgs(validated.getArgs());
                    return decision;
                }
                return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_LLM,
                        outcome.getConfidence(), outcome.getReason(), snapshot, trace);
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]LLM 路由层异常已降级: {}", e.getMessage());
            trace.putCandidate(RouteConstants.LAYER_LLM + "_ERROR", e.getMessage());
        }
        return null;
    }

    private List<ClarifyOption> filterClarifyOptions(List<ClarifyOption> rawOptions, RouteSnapshot snapshot, Set<String> allowedCodes) {
        List<ClarifyOption> out = new ArrayList<>();
        if (rawOptions == null) {
            return out;
        }
        for (ClarifyOption option : rawOptions) {
            if (option == null) {
                continue;
            }
            String routeCode = StringUtils.trimToNull(option.getRouteCode());
            if (routeCode == null && snapshot.route(option.getCode()) != null) {
                routeCode = option.getCode();
            }
            if (routeCode == null) {
                continue;
            }
            AgentRoute route = snapshot.route(routeCode);
            if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                    || !allowedCodes.contains(routeCode)) {
                continue;
            }
            option.setRouteCode(routeCode);
            if (option.getArgs() == null) {
                option.setArgs(new LinkedHashMap<>());
            }
            out.add(option);
        }
        return out;
    }

    protected Set<String> resolvePermissions(RouteContext ctx) {
        if (ctx.getPermissions() != null) {
            return ctx.getPermissions();
        }
        Set<String> resolved = new HashSet<>();
        if (permissionProvider != null && StringUtils.isNotBlank(ctx.getUserId())) {
            try {
                Set<String> perms = permissionProvider.resolvePermissions(ctx.getUserId());
                if (perms != null) {
                    resolved.addAll(perms);
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]解析用户路由权限失败: {}", e.getMessage());
            }
        }
        ctx.setPermissions(resolved);
        return resolved;
    }

    protected Set<String> allowedCodes(RouteSnapshot snapshot, Set<String> permissions) {
        Set<String> allowed = new LinkedHashSet<>();
        for (AgentRoute route : snapshot.getRoutes()) {
            if (route != null && isAllowed(route, permissions)) {
                allowed.add(route.getCode());
            }
        }
        return allowed;
    }

    public boolean isAllowed(AgentRoute route, Set<String> permissions) {
        if (route == null) {
            return false;
        }
        String required = route.getRequiredPermission();
        if (StringUtils.isBlank(required)) {
            return true;
        }
        if (permissions == null || permissions.isEmpty()) {
            return false;
        }
        for (String part : required.split("[,|]")) {
            String permission = part == null ? "" : part.trim();
            if (!permission.isEmpty() && permissions.contains(permission)) {
                return true;
            }
        }
        return false;
    }

    private RouteDecision routeDirect(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes, RouteTrace trace) {
        AgentRoute route = snapshot.route(ctx.getDirectRouteCode());
        if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())) {
            return null;
        }
        if (!allowedCodes.contains(route.getCode())) {
            return deniedDecision(route, snapshot, trace, RouteConstants.LAYER_RULE);
        }
        RouteParamValidator.Result validated = paramValidator.validate(route, ctx, ctx.getDirectRouteArgs(), snapshot);
        if (!validated.isValid()) {
            return missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_RULE, trace);
        }
        return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_RULE, 1.0,
                "direct routeCode", snapshot, trace);
    }

    private RouteDecision tryPending(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes, RouteTrace trace) {
        RouteSettings settings = snapshot.getSettings();
        PendingRoute pending = clarifyService.loadPending(ctx, snapshot);
        if (pending != null) {
            ClarifyOption option = clarifyService.findOption(pending, ctx.getUserMessage(), settings);
            if (option != null) {
                String routeCode = StringUtils.defaultIfBlank(option.getRouteCode(), option.getCode());
                AgentRoute route = snapshot.route(routeCode);
                clarifyService.clearPending(ctx);
                if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())) {
                    return null;
                }
                if (!allowedCodes.contains(route.getCode())) {
                    return deniedDecision(route, snapshot, trace, RouteConstants.LAYER_RULE);
                }
                RouteParamValidator.Result validated = paramValidator.validate(route, ctx, option.getArgs(), snapshot);
                if (!validated.isValid()) {
                    RouteDecision decision = missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_RULE, trace);
                    decision.setArgs(validated.getArgs());
                    return decision;
                }
                trace.putCandidate(RouteConstants.LAYER_RULE, "pendingOption=" + option.getCode());
                return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_RULE, 1.0,
                        "pendingRoute option confirmed", snapshot, trace);
            }
            // 缺参澄清后用户直接补充参数
            Integer fillMax = settings.getInt(RouteConstants.CFG_FILL_MAX_CHARS);
            String message = StringUtils.trimToEmpty(ctx.getUserMessage());
            if (!pending.getMissingArgs().isEmpty() && StringUtils.isNotBlank(pending.getRouteCode())
                    && !clarifyService.isReceiptMessage(message, settings)
                    && ruleRouteLayer.findMatch(snapshot, ctx) == null
                    && fillMax != null && !message.isEmpty() && message.length() <= fillMax) {
                AgentRoute route = snapshot.route(pending.getRouteCode());
                clarifyService.clearPending(ctx);
                if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())) {
                    return null;
                }
                if (!allowedCodes.contains(route.getCode())) {
                    return deniedDecision(route, snapshot, trace, RouteConstants.LAYER_RULE);
                }
                Map<String, Object> args = pending.getArgs() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pending.getArgs());
                args.put(pending.getMissingArgs().get(0), message);
                RouteParamValidator.Result validated = paramValidator.validate(route, ctx, args, snapshot);
                if (!validated.isValid()) {
                    return missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_RULE, trace);
                }
                trace.putCandidate(RouteConstants.LAYER_RULE, "pendingArgFill=" + pending.getMissingArgs().get(0));
                return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_RULE, 1.0,
                        "pendingRoute arg supplied", snapshot, trace);
            }
            // 用户偏离澄清内容：丢弃 pendingRoute 重新路由
            clarifyService.clearPending(ctx);
        }

        // 无 pendingRoute 时，识别「确认路由：routeCode」回执（前端按钮/快捷指令）
        String receiptCode = clarifyService.extractReceiptCode(ctx.getUserMessage(), settings);
        if (StringUtils.isNotBlank(receiptCode)) {
            AgentRoute route = snapshot.route(receiptCode);
            if (route != null && RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())) {
                if (!allowedCodes.contains(route.getCode())) {
                    return deniedDecision(route, snapshot, trace, RouteConstants.LAYER_RULE);
                }
                RouteParamValidator.Result validated = paramValidator.validate(route, ctx, null, snapshot);
                if (!validated.isValid()) {
                    return missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_RULE, trace);
                }
                trace.putCandidate(RouteConstants.LAYER_RULE, "receipt=" + receiptCode);
                return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_RULE, 1.0,
                        "receipt routeCode", snapshot, trace);
            }
        }
        return null;
    }

    private RouteDecision tryRule(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes, RouteTrace trace) {
        RuleRouteLayer.RuleMatch match = ruleRouteLayer.findMatch(snapshot, ctx);
        if (match == null) {
            return null;
        }
        AgentRoute route = match.getRoute();
        if (!allowedCodes.contains(route.getCode())) {
            return deniedDecision(route, snapshot, trace, RouteConstants.LAYER_RULE);
        }
        RouteParamValidator.Result validated = paramValidator.validate(route, ctx, match.getArgs(), snapshot);
        trace.putCandidate(RouteConstants.LAYER_RULE, match.getRule().getId() + " -> " + route.getCode());
        if (!validated.isValid()) {
            RouteDecision decision = missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_RULE, trace);
            decision.setArgs(validated.getArgs());
            return decision;
        }
        return routedDecision(route, validated.getArgs(), RouteConstants.LAYER_RULE, 1.0,
                "rule:" + match.getRule().getId(), snapshot, trace);
    }

    protected RouteDecision routedDecision(AgentRoute route, Map<String, Object> args, String layer, double confidence,
                                           String reason, RouteSnapshot snapshot, RouteTrace trace) {
        RouteDecision decision = new RouteDecision();
        decision.setRouteCode(route.getCode());
        decision.setTargetType(route.getTargetType());
        decision.setTargetId(route.getTargetId());
        decision.setArgs(args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args));
        decision.setConfidence(confidence);
        decision.setLayer(layer);
        decision.setReason(reason);
        ToolScope scope = snapshot.getToolScopes().get(route.getCode());
        decision.setToolScope(scope == null ? new ToolScope() : copyScope(scope));
        decision.setExecutionPrompt(route.getExecutionPrompt());
        if (!trace.getCandidates().containsKey(layer)) {
            trace.putCandidate(layer, route.getCode() + ":" + confidence);
        }
        return decision;
    }

    protected RouteDecision missingArgDecision(AgentRoute route, RouteParamValidator.Result validated, RouteSnapshot snapshot,
                                               String layer, RouteTrace trace) {
        RouteDecision decision = new RouteDecision();
        decision.setRouteCode(route.getCode());
        decision.setTargetType(RouteConstants.TARGET_CLARIFY);
        decision.setTargetId(route.getTargetId());
        decision.setArgs(validated.getArgs() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(validated.getArgs()));
        decision.setConfidence(0.0);
        decision.setLayer(layer);
        decision.setMissingArgs(new ArrayList<>(validated.getMissingArgs()));
        decision.setClarify(clarifyService.buildMissingArgClarify(route, validated.getMissingArgs(), snapshot, snapshot.getSettings()));
        decision.setReason("missing required args: " + validated.getMissingArgs());
        decision.setExecutionPrompt(route.getExecutionPrompt());
        trace.putCandidate(layer, "clarify missing=" + validated.getMissingArgs() + " route=" + route.getCode());
        return decision;
    }

    protected RouteDecision deniedDecision(AgentRoute route, RouteSnapshot snapshot, RouteTrace trace, String layer) {
        RouteDecision decision = new RouteDecision();
        decision.setRouteCode(route.getCode());
        decision.setTargetType(RouteConstants.TARGET_CLARIFY);
        decision.setTargetId(route.getTargetId());
        decision.setLayer(layer);
        decision.setConfidence(1.0);
        decision.setDenied(true);
        decision.setClarify(clarifyService.buildNoPermissionClarify(route, snapshot.getSettings()));
        decision.setReason("no permission: " + route.getCode());
        trace.putCandidate(layer, "denied=" + route.getCode());
        return decision;
    }

    protected RouteDecision fallbackDecision(RouteSettings settings) {
        RouteDecision decision = new RouteDecision();
        decision.setRouteCode("llm_chat");
        decision.setTargetType(RouteConstants.TARGET_LLM_CHAT);
        decision.setTargetId("llm_chat");
        decision.setLayer(RouteConstants.LAYER_FALLBACK);
        decision.setConfidence(0.0);
        decision.setFallback(true);
        decision.setReason("fallback to existing llm tool loop");
        return decision;
    }

    protected ToolScope copyScope(ToolScope source) {
        ToolScope scope = new ToolScope();
        scope.setTools(new ArrayList<>(source.getTools()));
        scope.setMcpPluginIds(new ArrayList<>(source.getMcpPluginIds()));
        scope.setMcpPluginId(source.getMcpPluginId());
        scope.setActionToolMap(new LinkedHashMap<>(source.getActionToolMap()));
        scope.setDirectNoToolActions(new ArrayList<>(source.getDirectNoToolActions()));
        scope.setSuppressTools(source.isSuppressTools());
        return scope;
    }

    public RouteSnapshot loadSnapshot() {
        return routeRegistry.load();
    }

    public AgentRouterProperties getProperties() {
        return properties;
    }
}