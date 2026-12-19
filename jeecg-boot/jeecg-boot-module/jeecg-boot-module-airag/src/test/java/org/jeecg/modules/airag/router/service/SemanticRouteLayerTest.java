package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteEmbedding;
import org.jeecg.modules.airag.router.mapper.AgentRouteEmbeddingMapper;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.EmbeddingClient;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 2 语义层测试：阈值/候选/margin/影子模式/路由级阈值覆盖/embedding 失败降级/向量缓存。
 */
class SemanticRouteLayerTest {

    private static final Set<String> ALLOWED = Set.of("survey_data_agent", "llm_chat", "open_page");

    @Test
    void highScoreAndMarginMarksHighConfidence() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f});
        SemanticRouteLayer layer = layer(client, null, 60);
        RouteSnapshot snapshot = baseSnapshot(true, false);
        snapshot.getRoutes().get(0).setName(null);

        SemanticRouteLayer.SemanticResult result = layer.match(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, new RouteTrace("t"));
        assertNotNull(result);
        assertTrue(result.isHighConfidence());
        assertNotNull(result.getReason());
        assertEquals("survey_data_agent", result.getRanked().get(0).getRouteCode());
        assertEquals(1.0, result.getRanked().get(0).getScore(), 0.0001);
    }

    @Test
    void midScoreReturnsDecisionCandidatesWithoutDirectMatch() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("查询数据", new float[]{0.8f, 0.6f});
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f});
        SemanticRouteLayer layer = layer(client, null, 60);
        RouteSnapshot snapshot = baseSnapshot(true, false);
        snapshot.getRoutes().get(0).setName(null);

        SemanticRouteLayer.SemanticResult result = layer.match(ctx("查询数据"), snapshot, ALLOWED, new RouteTrace("t"));
        assertNotNull(result);
        assertFalse(result.isHighConfidence());
        assertEquals(2, result.getDecisionCandidates().size());
    }

    @Test
    void shadowModeNeverMarksHighConfidence() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f});
        SemanticRouteLayer layer = layer(client, null, 60);
        RouteSnapshot snapshot = baseSnapshot(true, true);
        snapshot.getRoutes().get(0).setName(null);

        SemanticRouteLayer.SemanticResult result = layer.match(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, new RouteTrace("t"));
        assertNotNull(result);
        assertFalse(result.isHighConfidence());
        assertTrue(result.getRanked().get(0).getScore() > 0.9);
    }

    @Test
    void routeLevelThresholdOverrideIsApplied() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少个隐患点", new float[]{0.9f, 0.3f});
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f});
        SemanticRouteLayer layer = layer(client, null, 60);
        RouteSnapshot snapshot = baseSnapshot(true, false);
        snapshot.getRoutes().get(0).setName(null);
        Map<String, Object> override = new LinkedHashMap<>();
        override.put("semanticHigh", 0.99);
        snapshot.getThresholds().put("survey_data_agent", override);

        SemanticRouteLayer.SemanticResult result = layer.match(ctx("吕家河有多少个隐患点"), snapshot, ALLOWED, new RouteTrace("t"));
        assertNotNull(result);
        assertFalse(result.isHighConfidence());
    }

    @Test
    void embeddingFailureSkipsSemanticLayer() {
        EmbeddingClient failing = new EmbeddingClient() {
            @Override
            public String modelId() {
                return "test-embed";
            }

            @Override
            public float[] embed(String text) {
                throw new IllegalStateException("embedding service down");
            }
        };
        SemanticRouteLayer layer = layer(failing, null, 60);
        RouteSnapshot snapshot = baseSnapshot(false, false);
        RouteTrace trace = new RouteTrace("t");
        assertNull(layer.match(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, trace));
        assertNotNull(trace.getCandidates().get(RouteConstants.LAYER_SEMANTIC));
    }

    @Test
    void missingThresholdsSkipsSemanticLayerInsteadOfUsingCodeDefaults() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        SemanticRouteLayer layer = layer(client, null, 60);
        RouteSnapshot snapshot = baseSnapshot(true, false);
        snapshot.getSettings().asMap().remove(RouteConstants.CFG_SEMANTIC_HIGH);
        assertNull(layer.match(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, new RouteTrace("t")));
    }

    @Test
    void cachedExampleVectorAvoidsReembedding() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f});
        RouteSnapshot snapshot = baseSnapshot(true, false);
        // 去掉路由名/描述，只保留示例文本，便于构造已缓存的示例向量
        AgentRoute survey = snapshot.getRoutes().get(0);
        survey.setName(null);
        survey.setDescription(null);
        survey.setWhenToUse(null);
        AgentRoute chat = snapshot.getRoutes().get(1);
        chat.setName(null);
        chat.setDescription(null);
        chat.setWhenToUse(null);
        // 只缓存 survey 的示例，chat 示例仍需向量化
        AgentRouteEmbedding row = new AgentRouteEmbedding();
        row.setRouteCode("survey_data_agent");
        row.setExampleHash(SemanticRouteLayer.sha256("吕家河有多少隐患点"));
        row.setExampleText("吕家河有多少隐患点");
        row.setModelId("test-embed");
        row.setEmbedding("[1.0,0.0]");
        AgentRouteEmbeddingMapper mapper = mock(AgentRouteEmbeddingMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(row));

        SemanticRouteLayer layer = layer(client, mapper, 60);
        layer.match(ctx("吕家河有多少隐患点"), snapshot, ALLOWED, new RouteTrace("t"));
        assertEquals(1, java.util.Collections.frequency(client.embedded, "吕家河有多少隐患点"), "已缓存的示例不应再次向量化，只应向量化查询本身");
    }

    @Test
    void serviceIntegrationRoutesHighConfidenceAndFallsBackWhenArgsMissing() {
        FakeEmbeddingClient client = new FakeEmbeddingClient();
        client.vectors.put("吕家河有多少隐患点", new float[]{1f, 0f});
        client.vectors.put("打开一张图", new float[]{0f, 0f, 1f});
        client.vectors.put("什么是山洪危险区", new float[]{0f, 1f, 0f});
        SemanticRouteLayer layer = layer(client, null, 60);

        RouteSnapshot snapshot = baseSnapshot(true, false);
        AgentRoute openPage = openPageRoute();
        snapshot.getRoutes().add(openPage);
        snapshot.getRouteByCode().put("open_page", openPage);
        snapshot.getParamSchemas().put("open_page", RouteRegistry.parseParamSchema("{\"keyword\":{\"type\":\"string\",\"required\":true}}"));
        snapshot.getToolScopes().put("open_page", ToolScope.parse("{\"tools\":[\"open_page\"]}"));
        snapshot.getExamples().put("open_page", RouteRegistry.parseExamples(openPage.getExamples()));
        snapshot.getThresholds().put("open_page", new LinkedHashMap<>());

        AgentRouterService service = serviceWithSemantic(layer, snapshot);
        RouteDecision surveyDecision = service.route(ctx("吕家河有多少隐患点"));
        assertEquals(RouteConstants.LAYER_SEMANTIC, surveyDecision.getLayer());
        assertEquals("survey_data_agent", surveyDecision.getRouteCode());
        assertFalse(surveyDecision.isClarify());

        // 语义高分但缺少必填参数 keyword：不直接路由，阶段2回退现有 LLM+工具循环
        RouteDecision openDecision = service.route(ctx("打开一张图"));
        assertEquals(RouteConstants.LAYER_FALLBACK, openDecision.getLayer());
        assertTrue(openDecision.isFallback());
    }

    private static AgentRouterService serviceWithSemantic(SemanticRouteLayer layer, RouteSnapshot snapshot) {
        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);
        RoutePermissionProvider provider = username -> Set.of();
        ClarifyService clarify = new ClarifyService();
        ReflectionTestUtils.setField(clarify, "sessionStore", new AgentRouterServiceStage1Test.InMemoryStore());
        AgentRouterService service = new AgentRouterService();
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "permissionProvider", provider);
        ReflectionTestUtils.setField(service, "ruleRouteLayer", new RuleRouteLayer());
        ReflectionTestUtils.setField(service, "paramValidator", new RouteParamValidator());
        ReflectionTestUtils.setField(service, "clarifyService", clarify);
        ReflectionTestUtils.setField(service, "routeLogService", mock(RouteLogService.class));
        ReflectionTestUtils.setField(service, "semanticRouteLayer", layer);
        return service;
    }

    private static SemanticRouteLayer layer(EmbeddingClient client, AgentRouteEmbeddingMapper mapper, int ttl) {
        SemanticRouteLayer layer = new SemanticRouteLayer();
        ReflectionTestUtils.setField(layer, "embeddingClient", client);
        ReflectionTestUtils.setField(layer, "embeddingMapper", mapper);
        AgentRouterProperties props = new AgentRouterProperties();
        props.setEmbeddingCacheTtlSeconds(ttl);
        ReflectionTestUtils.setField(layer, "properties", props);
        return layer;
    }

    private static RouteContext ctx(String message) {
        RouteContext ctx = new RouteContext();
        ctx.setConversationId("conv-semantic");
        ctx.setUserId("u1");
        ctx.setUserMessage(message);
        return ctx;
    }

    private static RouteSnapshot baseSnapshot(boolean directEnabled, boolean shadowOnly) {
        Map<String, String> cfg = new HashMap<>();
        cfg.put(RouteConstants.CFG_SEMANTIC_HIGH, "0.82");
        cfg.put(RouteConstants.CFG_SEMANTIC_MID, "0.62");
        cfg.put(RouteConstants.CFG_SEMANTIC_MARGIN, "0.06");
        cfg.put(RouteConstants.CFG_SEMANTIC_MIN_CANDIDATES, "2");
        cfg.put(RouteConstants.CFG_SEMANTIC_MAX_CANDIDATES, "5");
        cfg.put(RouteConstants.CFG_SEMANTIC_AGGREGATE, "max");
        cfg.put(RouteConstants.CFG_SEMANTIC_DIRECT_ENABLED, String.valueOf(directEnabled));
        cfg.put(RouteConstants.CFG_SEMANTIC_SHADOW_ONLY, String.valueOf(shadowOnly));
        cfg.put(RouteConstants.CFG_MAX_CLARIFY_OPTIONS, "3");
        cfg.put(RouteConstants.CFG_PENDING_TTL, "300");
        cfg.put(RouteConstants.CFG_RECEIPT_PREFIX, "确认路由：");
        cfg.put(RouteConstants.CFG_MISSING_ARG_TEMPLATE, "请提供{param}：{description}");
        cfg.put(RouteConstants.CFG_NO_PERMISSION_TEMPLATE, "无权限");
        cfg.put(RouteConstants.CFG_SEMANTIC_REASON_TEMPLATE, "语义最接近 {name} ({score})");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.setSettings(new RouteSettings(cfg));

        AgentRoute survey = new AgentRoute();
        survey.setCode("survey_data_agent");
        survey.setName("调查数据查询");
        survey.setDescription("查询调查统计数据");
        survey.setTargetType(RouteConstants.TARGET_SUB_AGENT);
        survey.setTargetId("survey_data_agent");
        survey.setStatus(RouteConstants.STATUS_ENABLE);
        survey.setExamples("[\"吕家河有多少隐患点\"]");
        survey.setParamSchema("{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}");
        survey.setToolScope("{\"tools\":[],\"mcpPluginIds\":[\"2099990000000000106\"]}");
        snapshot.getRoutes().add(survey);
        snapshot.getRouteByCode().put(survey.getCode(), survey);
        snapshot.getParamSchemas().put(survey.getCode(), RouteRegistry.parseParamSchema(survey.getParamSchema()));
        snapshot.getToolScopes().put(survey.getCode(), ToolScope.parse(survey.getToolScope()));
        snapshot.getExamples().put(survey.getCode(), RouteRegistry.parseExamples(survey.getExamples()));
        snapshot.getThresholds().put(survey.getCode(), new LinkedHashMap<>());

        AgentRoute chat = new AgentRoute();
        chat.setCode("llm_chat");
        chat.setName("普通对话");
        chat.setDescription("概念咨询与闲聊");
        chat.setTargetType(RouteConstants.TARGET_LLM_CHAT);
        chat.setTargetId("llm_chat");
        chat.setStatus(RouteConstants.STATUS_ENABLE);
        chat.setExamples("[\"什么是山洪危险区\"]");
        chat.setParamSchema("{}");
        chat.setToolScope("{\"tools\":[]}");
        snapshot.getRoutes().add(chat);
        snapshot.getRouteByCode().put(chat.getCode(), chat);
        snapshot.getParamSchemas().put(chat.getCode(), RouteRegistry.parseParamSchema(chat.getParamSchema()));
        snapshot.getToolScopes().put(chat.getCode(), ToolScope.parse(chat.getToolScope()));
        snapshot.getExamples().put(chat.getCode(), RouteRegistry.parseExamples(chat.getExamples()));
        snapshot.getThresholds().put(chat.getCode(), new LinkedHashMap<>());
        return snapshot;
    }

    private static AgentRoute openPageRoute() {
        AgentRoute route = new AgentRoute();
        route.setCode("open_page");
        route.setName("打开系统页面");
        route.setTargetType(RouteConstants.TARGET_TOOL);
        route.setTargetId("open_page");
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setExamples("[\"打开一张图\"]");
        route.setParamSchema("{\"keyword\":{\"type\":\"string\",\"required\":true}}");
        route.setToolScope("{\"tools\":[\"open_page\"]}");
        return route;
    }

    static class FakeEmbeddingClient implements EmbeddingClient {
        final Map<String, float[]> vectors = new HashMap<>();
        final List<String> embedded = new ArrayList<>();

        @Override
        public String modelId() {
            return "test-embed";
        }

        @Override
        public float[] embed(String text) {
            embedded.add(text);
            float[] vector = vectors.get(text);
            if (vector == null) {
                throw new IllegalStateException("no fake vector for: " + text);
            }
            return vector;
        }
    }
}