package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.RouteCandidate;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.DecisionClient;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 3 决策层测试：固定选项单选、OTHER/低置信/非法 choice/异常降级、缺参输出、阈值配置化。
 */
class DecisionRouteLayerTest {

    private static final Set<String> ALLOWED = Set.of("survey_data_agent", "llm_chat", "open_page");

    @Test
    void selectsCandidateWithinFixedOptions() throws Exception {
        DecisionClient client = mock(DecisionClient.class);
        DecisionClient.DecisionResponse resp = response("survey_data_agent", 0.87, "像数据查询");
        JSONObject usage = new JSONObject();
        usage.put("totalTokens", 42);
        resp.setTokenUsage(usage);
        when(client.decide(any())).thenReturn(resp);
        DecisionRouteLayer layer = layer(client, true);

        RouteSnapshot snapshot = snapshot();
        RouteTrace trace = new RouteTrace("t");
        List<RouteCandidate> candidates = candidates();
        DecisionRouteLayer.DecisionOutcome outcome = layer.decide(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, candidates, trace);

        assertNotNull(outcome);
        assertTrue(outcome.isValid());
        assertEquals("survey_data_agent", outcome.getRouteCode());
        assertEquals("吕家河有多少隐患点", outcome.getArgs().get("question"));
        assertEquals(0.87, outcome.getConfidence(), 0.0001);
        assertNotNull(trace.getTokenUsage().get("decision"));

        ArgumentCaptor<DecisionClient.DecisionRequest> captor = ArgumentCaptor.forClass(DecisionClient.DecisionRequest.class);
        verify(client).decide(captor.capture());
        DecisionClient.DecisionRequest req = captor.getValue();
        assertEquals("decision-system-prompt", req.getSystemPrompt());
        assertEquals(2, req.getUserPayload().getJSONArray("options").size());
        assertEquals(2, req.getAllowedChoices().size());
    }

    @Test
    void otherLowConfidenceInvalidChoiceReturnNoDecision() throws Exception {
        for (DecisionClient.DecisionResponse resp : List.of(
                response("OTHER", 0.9, "不确定"),
                response("survey_data_agent", 0.3, "低置信"),
                response("not_in_options", 0.99, "编造路由"))) {
            DecisionClient client = mock(DecisionClient.class);
            when(client.decide(any())).thenReturn(resp);
            DecisionRouteLayer layer = layer(client, true);
            assertNull(layer.decide(ctx("吕家河有多少隐患点"), snapshot(), ALLOWED, candidates(), new RouteTrace("t")));
        }
    }

    @Test
    void clientExceptionDegradesToNull() throws Exception {
        DecisionClient client = mock(DecisionClient.class);
        when(client.decide(any())).thenThrow(new IllegalStateException("timeout"));
        DecisionRouteLayer layer = layer(client, true);
        RouteTrace trace = new RouteTrace("t");
        assertNull(layer.decide(ctx("吕家河有多少隐患点"), snapshot(), ALLOWED, candidates(), trace));
        assertNotNull(trace.getCandidates().get(RouteConstants.LAYER_DECISION));
    }

    @Test
    void missingDecisionThresholdSkipsWithoutCallingModel() throws Exception {
        DecisionClient client = mock(DecisionClient.class);
        DecisionRouteLayer layer = layer(client, true);
        RouteSnapshot snapshot = snapshot();
        snapshot.getSettings().asMap().remove(RouteConstants.CFG_DECISION_THRESHOLD);
        assertNull(layer.decide(ctx("x"), snapshot, ALLOWED, candidates(), new RouteTrace("t")));
        verify(client, never()).decide(any());
    }

    @Test
    void missingRequiredArgsMarkedInvalidForNextLayer() throws Exception {
        DecisionClient client = mock(DecisionClient.class);
        when(client.decide(any())).thenReturn(response("open_page", 0.92, "打开页面"));
        DecisionRouteLayer layer = layer(client, true);
        List<RouteCandidate> candidates = candidates();
        candidates.add(new RouteCandidate("open_page", "打开系统页面", 0.7, null));
        DecisionRouteLayer.DecisionOutcome outcome = layer.decide(ctx("打开一张图"), snapshot(), ALLOWED, candidates, new RouteTrace("t"));
        assertNotNull(outcome);
        assertFalse(outcome.isValid());
        assertEquals("open_page", outcome.getRouteCode());
        assertTrue(outcome.getMissingArgs().contains("keyword"));
    }

    @Test
    void missingPromptSkipsDecisionLayer() throws Exception {
        DecisionClient client = mock(DecisionClient.class);
        DecisionRouteLayer layer = layer(client, false);
        assertNull(layer.decide(ctx("x"), snapshot(), ALLOWED, candidates(), new RouteTrace("t")));
        verify(client, never()).decide(any());
    }

    @Test
    void routerServiceUsesDecisionLayerAndFallsBackWhenNoDecision() throws Exception {
        RouteSnapshot snapshot = snapshot();
        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);
        SemanticRouteLayer semantic = mock(SemanticRouteLayer.class);
        SemanticRouteLayer.SemanticResult semanticResult = new SemanticRouteLayer.SemanticResult();
        semanticResult.setHighConfidence(false);
        semanticResult.setRanked(candidates());
        semanticResult.setDecisionCandidates(candidates());
        when(semantic.match(any(), any(), any(), any())).thenReturn(semanticResult);

        DecisionRouteLayer decisionLayer = mock(DecisionRouteLayer.class);
        DecisionRouteLayer.DecisionOutcome outcome = new DecisionRouteLayer.DecisionOutcome();
        outcome.setRouteCode("survey_data_agent");
        outcome.setArgs(new LinkedHashMap<>(Map.of("question", "吕家河有多少隐患点")));
        outcome.setConfidence(0.87);
        outcome.setReason("ok");
        outcome.setValid(true);
        when(decisionLayer.decide(any(), any(), any(), any(), any())).thenReturn(outcome);

        ClarifyService clarify = new ClarifyService();
        ReflectionTestUtils.setField(clarify, "sessionStore", new AgentRouterServiceStage1Test.InMemoryStore());
        AgentRouterService service = new AgentRouterService();
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "permissionProvider", (RoutePermissionProvider) u -> Set.of());
        ReflectionTestUtils.setField(service, "ruleRouteLayer", new RuleRouteLayer());
        ReflectionTestUtils.setField(service, "paramValidator", new RouteParamValidator());
        ReflectionTestUtils.setField(service, "clarifyService", clarify);
        ReflectionTestUtils.setField(service, "routeLogService", mock(RouteLogService.class));
        ReflectionTestUtils.setField(service, "semanticRouteLayer", semantic);
        ReflectionTestUtils.setField(service, "decisionRouteLayer", decisionLayer);

        RouteContext ctx = ctx("吕家河有多少隐患点");
        RouteDecision decision = service.route(ctx);
        assertEquals(RouteConstants.LAYER_DECISION, decision.getLayer());
        assertEquals("survey_data_agent", decision.getRouteCode());
        assertEquals(0.87, decision.getConfidence(), 0.0001);

        when(decisionLayer.decide(any(), any(), any(), any(), any())).thenReturn(null);
        RouteDecision fallback = service.route(ctx);
        assertEquals(RouteConstants.LAYER_FALLBACK, fallback.getLayer());
        assertTrue(fallback.isFallback());
    }

    private static DecisionClient.DecisionResponse response(String choice, double confidence, String reason) {
        DecisionClient.DecisionResponse resp = new DecisionClient.DecisionResponse();
        resp.setChoice(choice);
        resp.setConfidence(confidence);
        resp.setReason(reason);
        return resp;
    }

    private static DecisionRouteLayer layer(DecisionClient client, boolean hasPrompt) {
        DecisionRouteLayer layer = new DecisionRouteLayer();
        ReflectionTestUtils.setField(layer, "decisionClient", client);
        RouterPromptService promptService = mock(RouterPromptService.class);
        when(promptService.loadDecisionPrompt(any())).thenReturn(hasPrompt ? "decision-system-prompt" : null);
        ReflectionTestUtils.setField(layer, "promptService", promptService);
        ReflectionTestUtils.setField(layer, "paramValidator", new RouteParamValidator());
        ReflectionTestUtils.setField(layer, "properties", new AgentRouterProperties());
        return layer;
    }

    private static RouteContext ctx(String message) {
        RouteContext ctx = new RouteContext();
        ctx.setConversationId("conv-decision");
        ctx.setUserId("u1");
        ctx.setUserMessage(message);
        return ctx;
    }

    private static List<RouteCandidate> candidates() {
        List<RouteCandidate> list = new ArrayList<>();
        list.add(new RouteCandidate("survey_data_agent", "调查数据查询", 0.75, "吕家河有多少隐患点"));
        list.add(new RouteCandidate("llm_chat", "普通对话", 0.66, "什么是山洪危险区"));
        return list;
    }

    private static RouteSnapshot snapshot() {
        Map<String, String> cfg = new HashMap<>();
        cfg.put(RouteConstants.CFG_DECISION_THRESHOLD, "0.6");
        cfg.put(RouteConstants.CFG_DECISION_MAX_OPTIONS, "5");
        cfg.put(RouteConstants.CFG_SEMANTIC_MIN_CANDIDATES, "2");
        cfg.put(RouteConstants.CFG_SEMANTIC_MAX_CANDIDATES, "5");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.setSettings(new RouteSettings(cfg));
        addRoute(snapshot, "survey_data_agent", "调查数据查询", RouteConstants.TARGET_SUB_AGENT, "survey_data_agent",
                "{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}", null);
        addRoute(snapshot, "llm_chat", "普通对话", RouteConstants.TARGET_LLM_CHAT, "llm_chat", "{}", null);
        addRoute(snapshot, "open_page", "打开系统页面", RouteConstants.TARGET_TOOL, "open_page",
                "{\"keyword\":{\"type\":\"string\",\"required\":true}}", null);
        return snapshot;
    }

    private static void addRoute(RouteSnapshot snapshot, String code, String name, String type, String targetId,
                                 String paramSchema, String whenToUse) {
        AgentRoute route = new AgentRoute();
        route.setCode(code);
        route.setName(name);
        route.setTargetType(type);
        route.setTargetId(targetId);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setParamSchema(paramSchema);
        route.setWhenToUse(whenToUse);
        route.setToolScope("{\"tools\":[]}");
        snapshot.getRoutes().add(route);
        snapshot.getRouteByCode().put(code, route);
        snapshot.getParamSchemas().put(code, RouteRegistry.parseParamSchema(paramSchema));
        snapshot.getToolScopes().put(code, ToolScope.parse(route.getToolScope()));
        snapshot.getExamples().put(code, new ArrayList<>());
        snapshot.getThresholds().put(code, new LinkedHashMap<>());
    }
}