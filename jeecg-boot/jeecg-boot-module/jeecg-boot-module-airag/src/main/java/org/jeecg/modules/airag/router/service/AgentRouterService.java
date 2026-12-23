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
import org.jeecg.modules.airag.router.model.RoutePreviewOptions;
import org.jeecg.modules.airag.router.model.RoutePreviewResult;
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

    /** 试路由选项（仅 preview 执行期间存在）；正常 route() 链路为 null，不记录调试步骤 */
    private final ThreadLocal<RoutePreviewOptions> previewOptionsHolder = new ThreadLocal<>();

    /**
     * 试路由（沙盒预览）：执行与真实路由一致的分层漏斗并返回分层步骤，但不执行任何工具/子智能体/工作流，
     * 不保存 pendingRoute、不读写会话、不写 ai_agent_route_log。仅启用决策/LLM 层时会真实调用模型。
     */
    public RoutePreviewResult preview(RouteContext ctx, RoutePreviewOptions options) {
        long start = System.currentTimeMillis();
        if (ctx == null) {
            ctx = new RouteContext();
        }
        if (options == null) {
            options = new RoutePreviewOptions();
        }
        RoutePreviewResult result = new RoutePreviewResult();
        String traceId = "preview-" + UUID.randomUUID().toString().replace("-", "");
        ctx.setTraceId(traceId);
        result.setTraceId(traceId);
        RouteTrace trace = new RouteTrace(traceId);
        RouteSnapshot snapshot = routeRegistry.load();
        RouteSettings settings = snapshot.getSettings();
        RouteDecision decision = null;
        previewOptionsHolder.set(options);
        try {
            Set<String> permissions = resolvePermissions(ctx);
            Set<String> allowedCodes = options.isIgnorePermissions()
                    ? allRouteCodes(snapshot) : allowedCodes(snapshot, permissions);
            trace.addStep("PERMISSION", "OK", 0, permissionDetail(snapshot, allowedCodes, options.isIgnorePermissions()));

            long ruleStart = System.currentTimeMillis();
            decision = tryRule(ctx, snapshot, allowedCodes, trace);
            long ruleCost = System.currentTimeMillis() - ruleStart;
            if (decision != null) {
                Map<String, Object> ruleDetail = new LinkedHashMap<>();
                ruleDetail.put("routeCode", decision.getRouteCode());
                ruleDetail.put("args", decision.getArgs());
                ruleDetail.put("reason", decision.getReason());
                ruleDetail.put("missingArgs", decision.getMissingArgs());
                ruleDetail.put("denied", decision.isDenied());
                trace.addStep(RouteConstants.LAYER_RULE, decision.isDenied() ? "DENIED" : (decision.isClarify() ? "CLARIFY" : "HIT"),
                        ruleCost, ruleDetail);
            } else {
                trace.addStep(RouteConstants.LAYER_RULE, "MISS", ruleCost, "无规则命中");
            }
            if (decision == null) {
                decision = routeAfterRules(ctx, snapshot, allowedCodes, trace);
            }
            if (decision == null) {
                decision = fallbackDecision(settings);
                trace.putCandidate(RouteConstants.LAYER_FALLBACK, "no layer matched");
            }
            decision.setTraceId(traceId);
        } catch (Exception e) {
            log.warn("[AgentRouter]试路由异常，返回兜底结果: {}", e.getMessage());
            decision = fallbackDecision(snapshot.getSettings());
            decision.setTraceId(traceId);
            decision.setReason("preview error: " + e.getMessage());
            result.getWarnings().add("试路由过程异常，已返回兜底结果：" + e.getMessage());
        } finally {
            previewOptionsHolder.remove();
        }
        ensurePreviewLayerSteps(trace, decision);
        Map<String, Object> finalDetail = new LinkedHashMap<>();
        finalDetail.put("routeCode", decision.getRouteCode());
        finalDetail.put("targetType", decision.getTargetType());
        finalDetail.put("layer", decision.getLayer());
        finalDetail.put("confidence", decision.getConfidence());
        finalDetail.put("reason", decision.getReason());
        finalDetail.put("denied", decision.isDenied());
        finalDetail.put("fallback", decision.isFallback());
        finalDetail.put("clarify", decision.isClarify());
        finalDetail.put("missingArgs", decision.getMissingArgs());
        trace.addStep("FINAL", decisionStatus(decision), 0, finalDetail);
        result.setDecision(decision);
        result.setSteps(trace.getSteps());
        result.setCandidates(trace.getCandidates());
        result.setTokenUsage(trace.getTokenUsage());
        result.setLatencyMs(System.currentTimeMillis() - start);
        if (options.isSemantic() || options.isDecision() || options.isLlm()) {
            result.getWarnings().add("已启用模型相关层，试路由会真实调用模型并消耗 token；不会执行工具、子智能体或工作流，不写 pendingRoute 与路由日志");
        } else {
            result.getWarnings().add("未启用模型相关层，仅解析规则与权限（不消耗 token）；不会执行任何真实动作");
        }
        return result;
    }

    private Set<String> allRouteCodes(RouteSnapshot snapshot) {
        Set<String> codes = new LinkedHashSet<>();
        for (AgentRoute route : snapshot.getRoutes()) {
            if (route != null && StringUtils.isNotBlank(route.getCode())) {
                codes.add(route.getCode());
            }
        }
        return codes;
    }

    private Map<String, Object> permissionDetail(RouteSnapshot snapshot, Set<String> allowedCodes, boolean ignorePermissions) {
        Map<String, Object> detail = new LinkedHashMap<>();
        List<String> filtered = new ArrayList<>();
        int total = 0;
        for (AgentRoute route : snapshot.getRoutes()) {
            if (route == null || StringUtils.isBlank(route.getCode())) {
                continue;
            }
            total++;
            if (!allowedCodes.contains(route.getCode())) {
                filtered.add(route.getCode());
            }
        }
        detail.put("totalRoutes", total);
        detail.put("visibleRoutes", allowedCodes.size());
        detail.put("filteredRoutes", filtered);
        detail.put("ignorePermissions", ignorePermissions);
        return detail;
    }

    private void ensurePreviewLayerSteps(RouteTrace trace, RouteDecision decision) {
        Set<String> existing = new LinkedHashSet<>();
        for (org.jeecg.modules.airag.router.model.RouteLayerStep step : trace.getSteps()) {
            if (step != null && step.getLayer() != null) {
                existing.add(step.getLayer());
            }
        }
        String[] layers = {RouteConstants.LAYER_SEMANTIC, RouteConstants.LAYER_DECISION, RouteConstants.LAYER_LLM};
        for (String layer : layers) {
            if (existing.contains(layer)) {
                continue;
            }
            String detail = "前置层已命中或未到达该层";
            if (decision != null && layer.equals(decision.getLayer())) {
                detail = "已命中该层";
            }
            trace.addStep(layer, "SKIP", 0, detail);
        }
        // 按固定漏斗顺序重排步骤（PERMISSION/RULE/SEMANTIC/DECISION/LLM/FINAL）
        List<String> order = List.of("PERMISSION", RouteConstants.LAYER_RULE, RouteConstants.LAYER_SEMANTIC,
                RouteConstants.LAYER_DECISION, RouteConstants.LAYER_LLM, "FINAL");
        trace.getSteps().sort((a, b) -> Integer.compare(orderIndex(order, a == null ? null : a.getLayer()),
                orderIndex(order, b == null ? null : b.getLayer())));
    }

    private static int orderIndex(List<String> order, String layer) {
        int index = order.indexOf(layer);
        return index < 0 ? order.size() : index;
    }

    private static String decisionStatus(RouteDecision decision) {
        if (decision == null) {
            return "ERROR";
        }
        if (decision.isDenied()) {
            return "DENIED";
        }
        if (decision.isClarify()) {
            return "CLARIFY";
        }
        if (decision.isFallback()) {
            return "FALLBACK";
        }
        return "HIT";
    }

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
        RoutePreviewOptions options = previewOptionsHolder.get();
        boolean preview = options != null;
        List<RouteCandidate> semanticCandidates = new ArrayList<>();
        if (preview && !options.isSemantic()) {
            trace.addStep(RouteConstants.LAYER_SEMANTIC, "SKIP", 0, "试路由已关闭语义层");
        } else if (semanticRouteLayer != null) {
            long start = System.currentTimeMillis();
            boolean errored = false;
            try {
                SemanticRouteLayer.SemanticResult semantic = semanticRouteLayer.match(ctx, snapshot, allowedCodes, trace);
                if (semantic != null) {
                    if (semantic.isHighConfidence() && !semantic.getRanked().isEmpty()) {
                        RouteCandidate top = semantic.getRanked().get(0);
                        AgentRoute route = snapshot.route(top.getRouteCode());
                        if (route != null && allowedCodes.contains(route.getCode())) {
                            RouteParamValidator.Result validated = paramValidator.validate(route, ctx, new LinkedHashMap<>(), snapshot);
                            if (validated.isValid()) {
                                RouteDecision decision = routedDecision(route, validated.getArgs(), RouteConstants.LAYER_SEMANTIC,
                                        top.getScore(), semantic.getReason(), snapshot, trace);
                                if (preview) {
                                    trace.addStep(RouteConstants.LAYER_SEMANTIC, "HIT",
                                            System.currentTimeMillis() - start, routeStepDetail(decision, trace));
                                }
                                return decision;
                            }
                            trace.putCandidate(RouteConstants.LAYER_SEMANTIC + "_MISSING_ARGS", validated.getMissingArgs());
                            semanticCandidates.add(top);
                        }
                    } else if (semantic.getDecisionCandidates() != null) {
                        semanticCandidates.addAll(semantic.getDecisionCandidates());
                    }
                }
            } catch (Exception e) {
                errored = true;
                log.warn("[AgentRouter]语义层异常已跳过: {}", e.getMessage());
                trace.putCandidate(RouteConstants.LAYER_SEMANTIC + "_ERROR", e.getMessage());
            }
            if (preview) {
                Object detail = trace.getCandidates().get(RouteConstants.LAYER_SEMANTIC);
                String status = errored ? "ERROR" : previewStatusFromCandidate(detail, semanticCandidates);
                trace.addStep(RouteConstants.LAYER_SEMANTIC, status, System.currentTimeMillis() - start, detail);
            }
        } else if (preview) {
            trace.addStep(RouteConstants.LAYER_SEMANTIC, "SKIP", 0, "语义层不可用");
        }
        return routeAfterSemantic(ctx, snapshot, allowedCodes, trace, semanticCandidates);
    }

    /**
     * 语义层之后进入决策层（固定选项单选）；决策层不可用或低置信时继续后续层。
     */
    protected RouteDecision routeAfterSemantic(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                                               RouteTrace trace, List<RouteCandidate> semanticCandidates) {
        RoutePreviewOptions options = previewOptionsHolder.get();
        boolean preview = options != null;
        List<RouteCandidate> nextCandidates = semanticCandidates == null ? new ArrayList<>() : new ArrayList<>(semanticCandidates);
        if (preview && !options.isDecision()) {
            trace.addStep(RouteConstants.LAYER_DECISION, "SKIP", 0, "试路由已关闭决策层");
        } else if (decisionRouteLayer != null && !nextCandidates.isEmpty()) {
            long start = System.currentTimeMillis();
            boolean errored = false;
            try {
                DecisionRouteLayer.DecisionOutcome outcome = decisionRouteLayer.decide(ctx, snapshot, allowedCodes, nextCandidates, trace);
                if (outcome != null && outcome.getRouteCode() != null) {
                    AgentRoute route = snapshot.route(outcome.getRouteCode());
                    if (route != null && allowedCodes.contains(route.getCode())) {
                        if (outcome.isValid()) {
                            RouteDecision decision = routedDecision(route, outcome.getArgs(), RouteConstants.LAYER_DECISION,
                                    outcome.getConfidence(), outcome.getReason(), snapshot, trace);
                            if (preview) {
                                trace.addStep(RouteConstants.LAYER_DECISION, "HIT",
                                        System.currentTimeMillis() - start, routeStepDetail(decision, trace));
                            }
                            return decision;
                        }
                        // 决策已选定路由但缺必填参数：把该路由作为建议路由交给后续 LLM 路由层补参
                        nextCandidates = new ArrayList<>();
                        nextCandidates.add(new RouteCandidate(route.getCode(), route.getName(), outcome.getConfidence(), null));
                        trace.putCandidate(RouteConstants.LAYER_DECISION + "_SUGGESTED", route.getCode());
                    }
                }
            } catch (Exception e) {
                errored = true;
                log.warn("[AgentRouter]决策层异常已跳过: {}", e.getMessage());
                trace.putCandidate(RouteConstants.LAYER_DECISION + "_ERROR", e.getMessage());
            }
            if (preview) {
                Object detail = trace.getCandidates().get(RouteConstants.LAYER_DECISION);
                trace.addStep(RouteConstants.LAYER_DECISION, errored ? "ERROR" : previewDecisionStatus(detail),
                        System.currentTimeMillis() - start, detail);
            }
        } else if (preview) {
            trace.addStep(RouteConstants.LAYER_DECISION, "SKIP", 0,
                    decisionRouteLayer == null ? "决策层不可用" : "无候选进入决策层");
        }
        return routeAfterDecision(ctx, snapshot, allowedCodes, trace, nextCandidates);
    }

    /**
     * 决策层之后进入 LLM 路由层：模糊/多意图/需要推理参数的请求由配置的路由提示词输出结构化 JSON；
     * 低置信/缺必填参数进入澄清，模型调用异常/不可用时返回 null 由 route() 兜底现有 LLM+工具循环。
     */
    protected RouteDecision routeAfterDecision(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes,
                                               RouteTrace trace, List<RouteCandidate> suggestedCandidates) {
        RoutePreviewOptions options = previewOptionsHolder.get();
        boolean preview = options != null;
        if (preview && !options.isLlm()) {
            trace.addStep(RouteConstants.LAYER_LLM, "SKIP", 0, "试路由已关闭 LLM 路由层");
            return null;
        }
        if (llmRouteLayer == null) {
            if (preview) {
                trace.addStep(RouteConstants.LAYER_LLM, "SKIP", 0, "LLM 路由层不可用");
            }
            return null;
        }
        long start = System.currentTimeMillis();
        try {
            LlmRouteLayer.LlmOutcome outcome = llmRouteLayer.route(ctx, snapshot, allowedCodes, trace, suggestedCandidates);
            if (outcome == null || outcome.isFailed()) {
                if (preview) {
                    trace.addStep(RouteConstants.LAYER_LLM, outcome == null ? "SKIP" : "ERROR",
                            System.currentTimeMillis() - start, trace.getCandidates().get(RouteConstants.LAYER_LLM));
                }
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
                if (preview) {
                    trace.addStep(RouteConstants.LAYER_LLM, "CLARIFY",
                            System.currentTimeMillis() - start, trace.getCandidates().get(RouteConstants.LAYER_LLM));
                }
                return decision;
            }
            if (StringUtils.isNotBlank(outcome.getRouteCode())) {
                AgentRoute route = snapshot.route(outcome.getRouteCode());
                if (route == null || !allowedCodes.contains(route.getCode())) {
                    if (preview) {
                        trace.addStep(RouteConstants.LAYER_LLM, "MISS",
                                System.currentTimeMillis() - start, trace.getCandidates().get(RouteConstants.LAYER_LLM));
                    }
                    return null;
                }
                RouteParamValidator.Result validated = paramValidator.validate(route, ctx, outcome.getArgs(), snapshot);
                if (!validated.isValid()) {
                    RouteDecision decision = missingArgDecision(route, validated, snapshot, RouteConstants.LAYER_LLM, trace);
                    decision.setArgs(validated.getArgs());
                    if (preview) {
                        trace.addStep(RouteConstants.LAYER_LLM, "CLARIFY",
                                System.currentTimeMillis() - start, trace.getCandidates().get(RouteConstants.LAYER_LLM));
                    }
                    return decision;
                }
                RouteDecision decision = routedDecision(route, validated.getArgs(), RouteConstants.LAYER_LLM,
                        outcome.getConfidence(), outcome.getReason(), snapshot, trace);
                if (preview) {
                    trace.addStep(RouteConstants.LAYER_LLM, "HIT",
                            System.currentTimeMillis() - start, routeStepDetail(decision, trace));
                }
                return decision;
            }
            if (preview) {
                trace.addStep(RouteConstants.LAYER_LLM, "MISS",
                        System.currentTimeMillis() - start, trace.getCandidates().get(RouteConstants.LAYER_LLM));
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]LLM 路由层异常已降级: {}", e.getMessage());
            trace.putCandidate(RouteConstants.LAYER_LLM + "_ERROR", e.getMessage());
            if (preview) {
                trace.addStep(RouteConstants.LAYER_LLM, "ERROR", System.currentTimeMillis() - start, e.getMessage());
            }
        }
        return null;
    }

    private static String previewStatusFromCandidate(Object candidate, List<RouteCandidate> candidates) {
        if (candidate instanceof Map<?, ?> map) {
            Object status = map.get("status");
            if ("skipped".equals(status)) {
                return "SKIP";
            }
            if ("error".equals(status)) {
                return "ERROR";
            }
        }
        if (candidates != null && !candidates.isEmpty()) {
            return "CANDIDATES";
        }
        return "MISS";
    }

    private static String previewDecisionStatus(Object candidate) {
        if (candidate instanceof Map<?, ?> map) {
            Object result = map.get("result");
            Object status = map.get("status");
            if ("missing_args".equals(result)) {
                return "CANDIDATES";
            }
            if ("error".equals(status)) {
                return "ERROR";
            }
            if ("skipped".equals(status) || "empty".equals(status)) {
                return "SKIP";
            }
            if ("selected".equals(result)) {
                return "HIT";
            }
        }
        return "MISS";
    }

    private static Map<String, Object> routeStepDetail(RouteDecision decision, RouteTrace trace) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("routeCode", decision.getRouteCode());
        detail.put("confidence", decision.getConfidence());
        detail.put("reason", decision.getReason());
        detail.put("args", decision.getArgs());
        Object candidate = trace.getCandidates().get(decision.getLayer());
        if (candidate != null) {
            detail.put("trace", candidate);
        }
        return detail;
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