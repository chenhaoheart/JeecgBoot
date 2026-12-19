package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.model.ToolScope;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 4 LLM 路由层测试：结构化 JSON 解析、非法重试、低置信澄清、显式澄清选项、异常降级。
 */
class LlmRouteLayerTest {

    private static final Set<String> ALLOWED = Set.of("survey_data_agent", "llm_chat", "open_page", "kb_agent");

    @Test
    void routesValidJson() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        when(handler.completionsWithUsage(anyString(), any(), any())).thenReturn(resp(
                "{\"routeCode\":\"survey_data_agent\",\"args\":{\"question\":\"吕家河有多少隐患点\"},\"confidence\":0.86,\"reason\":\"数据查询\",\"clarify\":null}",
                120));
        LlmRouteLayer layer = layer(handler, "llm-system-prompt");
        RouteTrace trace = new RouteTrace("t");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("吕家河有多少隐患点"), snapshot(), ALLOWED, trace, List.of());
        assertNotNull(outcome);
        assertFalse(outcome.isFailed());
        assertEquals("survey_data_agent", outcome.getRouteCode());
        assertEquals("吕家河有多少隐患点", outcome.getArgs().get("question"));
        assertEquals(0.86, outcome.getConfidence(), 0.0001);
        assertNotNull(trace.getTokenUsage().get("llm"));
        verify(handler, times(1)).completionsWithUsage(anyString(), any(), any());
    }

    @Test
    void retriesOnceOnInvalidJsonThenSucceeds() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        when(handler.completionsWithUsage(anyString(), any(), any()))
                .thenReturn(resp("not-json", 10))
                .thenReturn(resp("{\"routeCode\":\"llm_chat\",\"args\":{},\"confidence\":0.9,\"reason\":\"咨询\"}", 10));
        LlmRouteLayer layer = layer(handler, "prompt");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("什么是山洪危险区"), snapshot(), ALLOWED, new RouteTrace("t"), List.of());
        assertNotNull(outcome);
        assertEquals("llm_chat", outcome.getRouteCode());
        verify(handler, times(2)).completionsWithUsage(anyString(), any(), any());
    }

    @Test
    void retriesOnUnknownRouteCodeAndFallsBackToClarifyAfterRetries() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        when(handler.completionsWithUsage(anyString(), any(), any()))
                .thenReturn(resp("{\"routeCode\":\"ghost_route\",\"args\":{},\"confidence\":0.99,\"reason\":\"x\"}", 5));
        LlmRouteLayer layer = layer(handler, "prompt");
        RouteTrace trace = new RouteTrace("t");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("随便问问"), snapshot(), ALLOWED, trace, List.of());
        assertNotNull(outcome);
        assertTrue(outcome.isClarifyFallback());
        assertNull(outcome.getRouteCode());
        verify(handler, times(2)).completionsWithUsage(anyString(), any(), any());
        assertNotNull(trace.getCandidates().get(RouteConstants.LAYER_LLM));
    }

    @Test
    void lowConfidenceWithoutClarifyRequestsClarifyFallback() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        when(handler.completionsWithUsage(anyString(), any(), any())).thenReturn(resp(
                "{\"routeCode\":\"survey_data_agent\",\"args\":{\"question\":\"x\"},\"confidence\":0.4,\"reason\":\"拿不准\"}", 5));
        LlmRouteLayer layer = layer(handler, "prompt");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("帮我查一下吕家河"), snapshot(), ALLOWED, new RouteTrace("t"), List.of());
        assertNotNull(outcome);
        assertTrue(outcome.isClarifyFallback());
        assertNull(outcome.getRouteCode());
    }

    @Test
    void parsesExplicitClarifyWithOptions() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        String json = "{\"routeCode\":null,\"args\":{},\"confidence\":0.4,\"reason\":\"模糊\",\"clarify\":{\"question\":\"您想做什么？\",\"options\":[{\"code\":\"opt1\",\"label\":\"查询调查数据\",\"routeCode\":\"survey_data_agent\",\"args\":{\"question\":\"吕家河有多少隐患点\"}},{\"code\":\"opt2\",\"label\":\"闲聊\",\"routeCode\":\"llm_chat\",\"args\":{}}]}}";
        when(handler.completionsWithUsage(anyString(), any(), any())).thenReturn(resp(json, 20));
        LlmRouteLayer layer = layer(handler, "prompt");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("帮我查一下吕家河"), snapshot(), ALLOWED, new RouteTrace("t"), List.of());
        assertNotNull(outcome);
        assertNotNull(outcome.getClarify());
        assertEquals("您想做什么？", outcome.getClarify().getQuestion());
        assertEquals(2, outcome.getClarify().getOptions().size());
        assertEquals("survey_data_agent", outcome.getClarify().getOptions().get(0).getRouteCode());
    }

    @Test
    void modelCallExceptionMarksFailedForFallback() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        when(handler.completionsWithUsage(anyString(), any(), any())).thenThrow(new IllegalStateException("model down"));
        LlmRouteLayer layer = layer(handler, "prompt");
        LlmRouteLayer.LlmOutcome outcome = layer.route(ctx("x"), snapshot(), ALLOWED, new RouteTrace("t"), List.of());
        assertNotNull(outcome);
        assertTrue(outcome.isFailed());
    }

    @Test
    void missingThresholdSkipsLlmLayer() throws Exception {
        AIChatHandler handler = mock(AIChatHandler.class);
        LlmRouteLayer layer = layer(handler, "prompt");
        RouteSnapshot snapshot = snapshot();
        snapshot.getSettings().asMap().remove(RouteConstants.CFG_LLM_THRESHOLD);
        assertNull(layer.route(ctx("x"), snapshot, ALLOWED, new RouteTrace("t"), List.of()));
        verify(handler, times(0)).completionsWithUsage(anyString(), any(), any());
    }

    private static JSONObject resp(String text, int totalTokens) {
        JSONObject resp = new JSONObject();
        resp.put("text", text);
        resp.put("inputTokens", totalTokens / 2);
        resp.put("outputTokens", totalTokens / 2);
        resp.put("totalTokens", totalTokens);
        return resp;
    }

    private static LlmRouteLayer layer(AIChatHandler handler, String prompt) {
        LlmRouteLayer layer = new LlmRouteLayer();
        ReflectionTestUtils.setField(layer, "aiChatHandler", handler);
        RouterPromptService promptService = mock(RouterPromptService.class);
        when(promptService.loadLlmPrompt(any())).thenReturn(prompt);
        ReflectionTestUtils.setField(layer, "promptService", promptService);
        ReflectionTestUtils.setField(layer, "properties", new AgentRouterProperties());
        return layer;
    }

    private static RouteContext ctx(String message) {
        RouteContext ctx = new RouteContext();
        ctx.setConversationId("conv-llm");
        ctx.setUserId("u1");
        ctx.setUserMessage(message);
        return ctx;
    }

    private static RouteSnapshot snapshot() {
        Map<String, String> cfg = new HashMap<>();
        cfg.put(RouteConstants.CFG_LLM_THRESHOLD, "0.7");
        cfg.put(RouteConstants.CFG_LLM_MAX_RETRIES, "1");
        cfg.put(RouteConstants.CFG_LLM_RETRY_TEMPLATE, "retry: {error}");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.setSettings(new RouteSettings(cfg));
        addRoute(snapshot, "survey_data_agent", "调查数据查询", RouteConstants.TARGET_SUB_AGENT, "survey_data_agent",
                "{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}");
        addRoute(snapshot, "llm_chat", "普通对话", RouteConstants.TARGET_LLM_CHAT, "llm_chat", "{}");
        addRoute(snapshot, "open_page", "打开系统页面", RouteConstants.TARGET_TOOL, "open_page",
                "{\"keyword\":{\"type\":\"string\",\"required\":true}}");
        addRoute(snapshot, "kb_agent", "知识库", RouteConstants.TARGET_SUB_AGENT, "kb_agent",
                "{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}");
        return snapshot;
    }

    private static void addRoute(RouteSnapshot snapshot, String code, String name, String type, String targetId, String paramSchema) {
        AgentRoute route = new AgentRoute();
        route.setCode(code);
        route.setName(name);
        route.setTargetType(type);
        route.setTargetId(targetId);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setParamSchema(paramSchema);
        route.setToolScope("{\"tools\":[]}");
        snapshot.getRoutes().add(route);
        snapshot.getRouteByCode().put(code, route);
        snapshot.getParamSchemas().put(code, RouteRegistry.parseParamSchema(paramSchema));
        snapshot.getToolScopes().put(code, ToolScope.parse(route.getToolScope()));
        snapshot.getExamples().put(code, new ArrayList<>());
        snapshot.getThresholds().put(code, new LinkedHashMap<>());
    }
}