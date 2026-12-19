package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.PendingRoute;
import org.jeecg.modules.airag.router.model.RouteClarify;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 阶段 4 路由漏斗集成测试：LLM 路由层选路、显式澄清选项过滤与 pendingRoute 点选续走、缺参澄清、异常兜底。
 */
class AgentRouterServiceStage4Test {

    private static final String CONV = "conv-stage4";
    private static final String USER = "admin";

    private RouteSnapshot snapshot;
    private AgentRouterServiceStage1Test.InMemoryStore store;
    private LlmRouteLayer llmLayer;
    private AgentRouterService service;

    @BeforeEach
    void setUp() {
        snapshot = snapshot();
        store = new AgentRouterServiceStage1Test.InMemoryStore();
        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);
        ClarifyService clarify = new ClarifyService();
        ReflectionTestUtils.setField(clarify, "sessionStore", store);
        llmLayer = mock(LlmRouteLayer.class);
        service = new AgentRouterService();
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "permissionProvider", (RoutePermissionProvider) u -> Set.of());
        ReflectionTestUtils.setField(service, "ruleRouteLayer", new RuleRouteLayer());
        ReflectionTestUtils.setField(service, "paramValidator", new RouteParamValidator());
        ReflectionTestUtils.setField(service, "clarifyService", clarify);
        ReflectionTestUtils.setField(service, "routeLogService", mock(RouteLogService.class));
        ReflectionTestUtils.setField(service, "llmRouteLayer", llmLayer);
    }

    @Test
    void llmRouteReturnsDecisionWithToolScopeAndPrompt() {
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(outcome("survey_data_agent",
                Map.of("question", "吕家河有多少隐患点"), 0.88, null, false));
        RouteDecision decision = service.route(ctx("吕家河有多少隐患点"));
        assertEquals(RouteConstants.LAYER_LLM, decision.getLayer());
        assertEquals("survey_data_agent", decision.getRouteCode());
        assertEquals(RouteConstants.TARGET_SUB_AGENT, decision.getTargetType());
        assertNotNull(decision.getToolScope());
        assertEquals(List.of("2099990000000000106"), decision.getToolScope().getMcpPluginIds());
        assertTrue(decision.getExecutionPrompt().contains("调查数据查询子智能体"));
    }

    @Test
    void ambiguousClarifyOptionsFilteredAndReceiptResumesRoute() {
        LlmRouteLayer.LlmOutcome clarifyOutcome = new LlmRouteLayer.LlmOutcome();
        clarifyOutcome.setConfidence(0.4);
        clarifyOutcome.setReason("模糊");
        RouteClarify clarify = new RouteClarify();
        clarify.setQuestion("您想对吕家河做哪项操作？");
        List<ClarifyOption> options = new ArrayList<>();
        options.add(new ClarifyOption("opt1", "查询调查数据", "survey_data_agent", new LinkedHashMap<>()));
        options.add(new ClarifyOption("opt2", "打开页面", "open_page", new LinkedHashMap<>()));
        options.add(new ClarifyOption("opt3", "不存在的路由", "ghost_route", new LinkedHashMap<>()));
        clarify.setOptions(options);
        clarifyOutcome.setClarify(clarify);
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(clarifyOutcome);

        RouteDecision decision = service.route(ctx("帮我查一下吕家河"));
        assertEquals(RouteConstants.LAYER_CLARIFY, decision.getLayer());
        assertEquals(RouteConstants.TARGET_CLARIFY, decision.getTargetType());
        assertTrue(decision.isClarify());
        assertEquals("您想对吕家河做哪项操作？", decision.getClarify().getQuestion());
        assertEquals(2, decision.getClarify().getOptions().size());
        assertEquals("survey_data_agent", decision.getClarify().getOptions().get(0).getRouteCode());

        PendingRoute pending = store.get(CONV, USER);
        assertNotNull(pending);
        assertEquals(2, pending.getOptions().size());

        RouteDecision resumed = service.route(ctx("确认路由：opt1"));
        assertEquals(RouteConstants.LAYER_RULE, resumed.getLayer());
        assertEquals("survey_data_agent", resumed.getRouteCode());
        assertFalse(resumed.isClarify());
        assertNull(store.get(CONV, USER));
    }

    @Test
    void lowConfidenceWithoutOptionsBuildsDefaultClarifyFromCatalog() {
        LlmRouteLayer.LlmOutcome outcome = new LlmRouteLayer.LlmOutcome();
        outcome.setConfidence(0.4);
        outcome.setClarifyFallback(true);
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(outcome);
        RouteDecision decision = service.route(ctx("帮我查一下吕家河"));
        assertEquals(RouteConstants.LAYER_CLARIFY, decision.getLayer());
        assertEquals("请确认您想执行哪项操作：", decision.getClarify().getQuestion());
        assertEquals(3, decision.getClarify().getOptions().size());
    }

    @Test
    void missingRequiredArgsProducesClarifyWithPendingRoute() {
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(outcome("open_page",
                Map.of(), 0.9, null, false));
        RouteDecision decision = service.route(ctx("打开一下"));
        assertEquals(RouteConstants.LAYER_LLM, decision.getLayer());
        assertEquals(RouteConstants.TARGET_CLARIFY, decision.getTargetType());
        assertTrue(decision.isClarify());
        assertTrue(decision.getMissingArgs().contains("keyword"));
        assertNotNull(store.get(CONV, USER));
    }

    @Test
    void llmFailureFallsBackToExistingToolLoop() {
        LlmRouteLayer.LlmOutcome failed = new LlmRouteLayer.LlmOutcome();
        failed.setFailed(true);
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(failed);
        RouteDecision decision = service.route(ctx("随便"));
        assertEquals(RouteConstants.LAYER_FALLBACK, decision.getLayer());
        assertTrue(decision.isFallback());
    }

    private static LlmRouteLayer.LlmOutcome outcome(String routeCode, Map<String, Object> args, double confidence,
                                                    RouteClarify clarify, boolean fallback) {
        LlmRouteLayer.LlmOutcome outcome = new LlmRouteLayer.LlmOutcome();
        outcome.setRouteCode(routeCode);
        outcome.setArgs(new LinkedHashMap<>(args));
        outcome.setConfidence(confidence);
        outcome.setReason("llm");
        outcome.setClarify(clarify);
        outcome.setClarifyFallback(fallback);
        return outcome;
    }

    private static RouteContext ctx(String message) {
        RouteContext ctx = new RouteContext();
        ctx.setConversationId(CONV);
        ctx.setUserId(USER);
        ctx.setUserMessage(message);
        return ctx;
    }

    private static RouteSnapshot snapshot() {
        Map<String, String> cfg = new HashMap<>();
        cfg.put(RouteConstants.CFG_SEMANTIC_HIGH, "0.82");
        cfg.put(RouteConstants.CFG_SEMANTIC_MID, "0.62");
        cfg.put(RouteConstants.CFG_SEMANTIC_MARGIN, "0.06");
        cfg.put(RouteConstants.CFG_SEMANTIC_DIRECT_ENABLED, "true");
        cfg.put(RouteConstants.CFG_SEMANTIC_SHADOW_ONLY, "false");
        cfg.put(RouteConstants.CFG_DECISION_THRESHOLD, "0.6");
        cfg.put(RouteConstants.CFG_LLM_THRESHOLD, "0.7");
        cfg.put(RouteConstants.CFG_MAX_CLARIFY_OPTIONS, "3");
        cfg.put(RouteConstants.CFG_PENDING_TTL, "300");
        cfg.put(RouteConstants.CFG_RECEIPT_PREFIX, "确认路由：");
        cfg.put(RouteConstants.CFG_DEFAULT_QUESTION, "请确认您想执行哪项操作：");
        cfg.put(RouteConstants.CFG_MISSING_ARG_TEMPLATE, "请提供{param}：{description}");
        cfg.put(RouteConstants.CFG_NO_PERMISSION_TEMPLATE, "无权限");
        cfg.put(RouteConstants.CFG_FILL_MAX_CHARS, "60");
        cfg.put(RouteConstants.CFG_RECENT_TURNS_LIMIT, "6");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.setSettings(new RouteSettings(cfg));
        addRoute(snapshot, "survey_data_agent", "调查数据查询", RouteConstants.TARGET_SUB_AGENT, "survey_data_agent",
                "{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}",
                "{\"tools\":[],\"mcpPluginIds\":[\"2099990000000000106\"]}",
                "你是调查数据查询子智能体。");
        addRoute(snapshot, "open_page", "打开系统页面", RouteConstants.TARGET_TOOL, "open_page",
                "{\"keyword\":{\"type\":\"string\",\"required\":true}}",
                "{\"tools\":[\"open_page\"]}", "打开页面后回复用户。");
        addRoute(snapshot, "llm_chat", "普通对话", RouteConstants.TARGET_LLM_CHAT, "llm_chat",
                "{}", "{\"tools\":[]}", null);
        return snapshot;
    }

    private static void addRoute(RouteSnapshot snapshot, String code, String name, String type, String targetId,
                                 String paramSchema, String toolScope, String executionPrompt) {
        AgentRoute route = new AgentRoute();
        route.setCode(code);
        route.setName(name);
        route.setTargetType(type);
        route.setTargetId(targetId);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setParamSchema(paramSchema);
        route.setToolScope(toolScope);
        route.setExecutionPrompt(executionPrompt);
        snapshot.getRoutes().add(route);
        snapshot.getRouteByCode().put(code, route);
        snapshot.getParamSchemas().put(code, RouteRegistry.parseParamSchema(paramSchema));
        snapshot.getToolScopes().put(code, ToolScope.parse(toolScope));
        snapshot.getExamples().put(code, new ArrayList<>());
        snapshot.getThresholds().put(code, new LinkedHashMap<>());
    }
}