package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteLayerStep;
import org.jeecg.modules.airag.router.model.RoutePreviewOptions;
import org.jeecg.modules.airag.router.model.RoutePreviewResult;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 试路由（preview）回归：返回分层步骤、不写日志/不保存 pending、支持层开关与忽略权限、无副作用。
 */
class AgentRoutePreviewTest {

    private AgentRouterService service;
    private RouteLogService logService;
    private RouterSessionStore sessionStore;
    private SemanticRouteLayer semanticLayer;
    private LlmRouteLayer llmLayer;

    @BeforeEach
    void setUp() {
        RouteSnapshot snapshot = buildSnapshot();
        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);

        ClarifyService clarify = new ClarifyService();
        sessionStore = mock(RouterSessionStore.class);
        ReflectionTestUtils.setField(clarify, "sessionStore", sessionStore);

        logService = mock(RouteLogService.class);
        semanticLayer = mock(SemanticRouteLayer.class);
        llmLayer = mock(LlmRouteLayer.class);

        service = new AgentRouterService();
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "ruleRouteLayer", new RuleRouteLayer());
        ReflectionTestUtils.setField(service, "paramValidator", new RouteParamValidator());
        ReflectionTestUtils.setField(service, "clarifyService", clarify);
        ReflectionTestUtils.setField(service, "routeLogService", logService);
        ReflectionTestUtils.setField(service, "semanticRouteLayer", semanticLayer);
        ReflectionTestUtils.setField(service, "llmRouteLayer", llmLayer);
    }

    @Test
    void ruleHitPreviewReturnsStepsWithoutLoggingOrPending() {
        RouteContext ctx = ctx("/sql SELECT 1", Set.of());
        RoutePreviewResult result = service.preview(ctx, new RoutePreviewOptions());

        assertTrue(result.isDryRun());
        assertEquals("explicit_sql", result.getDecision().getRouteCode());
        assertEquals(RouteConstants.LAYER_RULE, result.getDecision().getLayer());
        assertEquals("SELECT 1", result.getDecision().getArgs().get("sql"));
        List<String> layers = new ArrayList<>();
        for (RouteLayerStep step : result.getSteps()) {
            layers.add(step.getLayer());
        }
        assertEquals(List.of("PERMISSION", "RULE", "SEMANTIC", "DECISION", "LLM", "FINAL"), layers);
        assertEquals("HIT", result.getSteps().get(1).getStatus());
        assertEquals("SKIP", result.getSteps().get(2).getStatus());
        assertFalse(result.getWarnings().isEmpty());

        verify(logService, never()).log(any(), any(), any(), anyLong(), any());
        verify(sessionStore, never()).savePending(any(), any(), any(), anyInt());
        verify(semanticLayer, never()).match(any(), any(), any(), any());
        verify(llmLayer, never()).route(any(), any(), any(), any(), any());
    }

    @Test
    void clarifyPreviewDoesNotPersistPendingRoute() {
        RouteContext ctx = ctx("生成整份报告", Set.of("/super/airag/shreport/ShReportAssistant"));
        RoutePreviewResult result = service.preview(ctx, new RoutePreviewOptions());

        assertEquals("flood_report_agent", result.getDecision().getRouteCode());
        assertTrue(result.getDecision().isClarify());
        assertTrue(result.getDecision().getMissingArgs().contains("watershed"));
        verify(logService, never()).log(any(), any(), any(), anyLong(), any());
        verify(sessionStore, never()).savePending(any(), any(), any(), anyInt());
    }

    @Test
    void ignorePermissionsAllowsDeniedRouteInPreview() {
        RouteContext deniedCtx = ctx("锁定命令", Set.of());
        RoutePreviewResult denied = service.preview(deniedCtx, new RoutePreviewOptions());
        assertTrue(denied.getDecision().isDenied());
        assertEquals("DENIED", denied.getSteps().get(1).getStatus());

        RouteContext ignoredCtx = ctx("锁定命令", Set.of());
        RoutePreviewOptions options = new RoutePreviewOptions();
        options.setIgnorePermissions(true);
        RoutePreviewResult allowed = service.preview(ignoredCtx, options);
        assertFalse(allowed.getDecision().isDenied());
        assertEquals("locked_route", allowed.getDecision().getRouteCode());
        assertEquals(RouteConstants.LAYER_RULE, allowed.getDecision().getLayer());
    }

    @Test
    void layerTogglesSkipModelLayersAndDoNotInvokeThem() {
        RouteContext ctx = ctx("什么也不命中", Set.of());
        RoutePreviewOptions options = new RoutePreviewOptions();
        options.setSemantic(false);
        options.setDecision(false);
        options.setLlm(false);
        RoutePreviewResult result = service.preview(ctx, options);

        assertEquals(RouteConstants.LAYER_FALLBACK, result.getDecision().getLayer());
        assertTrue(result.getDecision().isFallback());
        assertEquals("SKIP", findStep(result, "SEMANTIC").getStatus());
        assertEquals("SKIP", findStep(result, "DECISION").getStatus());
        assertEquals("SKIP", findStep(result, "LLM").getStatus());
        assertEquals("FALLBACK", findStep(result, "FINAL").getStatus());
        verify(semanticLayer, never()).match(any(), any(), any(), any());
        verify(llmLayer, never()).route(any(), any(), any(), any(), any());
        assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("未启用模型相关层")));
    }

    @Test
    void enabledSemanticLayerIsInvokedAndRecorded() {
        when(semanticLayer.match(any(), any(), any(), any())).thenReturn(null);
        when(llmLayer.route(any(), any(), any(), any(), any())).thenReturn(null);
        RouteContext ctx = ctx("什么也不命中", Set.of());
        RoutePreviewOptions options = new RoutePreviewOptions();
        options.setDecision(false);
        options.setLlm(false);
        RoutePreviewResult result = service.preview(ctx, options);

        verify(semanticLayer).match(any(), any(), any(), any());
        RouteLayerStep semantic = findStep(result, "SEMANTIC");
        assertNotNull(semantic);
        assertEquals("MISS", semantic.getStatus());
    }

    private static RouteLayerStep findStep(RoutePreviewResult result, String layer) {
        for (RouteLayerStep step : result.getSteps()) {
            if (layer.equals(step.getLayer())) {
                return step;
            }
        }
        return null;
    }

    private RouteContext ctx(String message, Set<String> permissions) {
        RouteContext ctx = new RouteContext();
        ctx.setUserMessage(message);
        ctx.setPermissions(permissions);
        return ctx;
    }

    private RouteSnapshot buildSnapshot() {
        RouteSnapshot snapshot = new RouteSnapshot();
        Map<String, String> config = new LinkedHashMap<>();
        config.put(RouteConstants.CFG_NO_PERMISSION_TEMPLATE, "您没有使用「{route}」的权限。");
        config.put(RouteConstants.CFG_MISSING_ARG_TEMPLATE, "请提供{param}：{description}");
        snapshot.setSettings(new RouteSettings(config));

        addRoute(snapshot, "explicit_sql", "显式 SQL", RouteConstants.TARGET_MCP_TOOL, "shreport_query_data", null,
                "{\"sql\":{\"type\":\"string\",\"required\":true}}");
        addRoute(snapshot, "locked_route", "锁定页面", RouteConstants.TARGET_TOOL, "open_page", "/menu/locked", "{}");
        addRoute(snapshot, "flood_report_agent", "山洪报告助手", RouteConstants.TARGET_SUB_AGENT, "flood_report_agent",
                "/super/airag/shreport/ShReportAssistant",
                "{\"action\":{\"type\":\"string\",\"required\":true,\"enum\":[\"generate\"]}," +
                        "\"watershed\":{\"type\":\"string\",\"required\":true}}");

        snapshot.getRules().add(rule("r1", "explicit_sql", RouteConstants.MATCH_REGEX,
                "^(?:/sql|sql[ ]*[:：])[ ]*(.+)$", "{\"sql\":\"$1\"}", 100));
        snapshot.getRules().add(rule("r2", "locked_route", RouteConstants.MATCH_EXACT, "锁定命令", null, 90));
        snapshot.getRules().add(rule("r3", "flood_report_agent", RouteConstants.MATCH_EXACT, "生成整份报告",
                "{\"action\":\"generate\"}", 90));
        return snapshot;
    }

    private void addRoute(RouteSnapshot snapshot, String code, String name, String targetType, String targetId,
                          String requiredPermission, String paramSchema) {
        AgentRoute route = new AgentRoute();
        route.setId("id-" + code);
        route.setCode(code);
        route.setName(name);
        route.setTargetType(targetType);
        route.setTargetId(targetId);
        route.setRequiredPermission(requiredPermission);
        route.setParamSchema(paramSchema);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        snapshot.getRoutes().add(route);
        snapshot.getRouteByCode().put(code, route);
        snapshot.getToolScopes().put(code, org.jeecg.modules.airag.router.model.ToolScope.parse(null));
        snapshot.getParamSchemas().put(code, RouteRegistry.parseParamSchema(paramSchema));
        snapshot.getExamples().put(code, new ArrayList<>());
        snapshot.getThresholds().put(code, new LinkedHashMap<>());
    }

    private AgentRouteRule rule(String id, String routeCode, String matchType, String pattern, String argExtract, int priority) {
        AgentRouteRule rule = new AgentRouteRule();
        rule.setId(id);
        rule.setRouteCode(routeCode);
        rule.setMatchType(matchType);
        rule.setPattern(pattern);
        rule.setArgExtract(argExtract);
        rule.setPriority(priority);
        rule.setStatus(RouteConstants.STATUS_ENABLE);
        return rule;
    }
}
