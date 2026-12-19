package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.PendingRoute;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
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
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 阶段 1 路由骨架回归：规则层、权限过滤、缺参澄清、pendingRoute 回执/补参、兜底。
 */
class AgentRouterServiceStage1Test {

    private static final String REPORT_ASSISTANT_URL = "/super/airag/shreport/ShReportAssistant";
    private static final String CONV_ID = "conv-test-1";
    private static final String USER = "admin";

    private AgentRouterService service;
    private RouteSnapshot snapshot;
    private InMemoryStore store;
    private Set<String> userPermissions;

    @BeforeEach
    void setUp() {
        userPermissions = new java.util.HashSet<>(Set.of(REPORT_ASSISTANT_URL));
        store = new InMemoryStore();
        snapshot = buildSnapshot();

        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);
        RoutePermissionProvider provider = username -> username == null ? Set.of() : userPermissions;

        ClarifyService clarify = new ClarifyService();
        ReflectionTestUtils.setField(clarify, "sessionStore", store);

        RuleRouteLayer ruleLayer = new RuleRouteLayer();
        RouteParamValidator validator = new RouteParamValidator();
        RouteLogService logService = mock(RouteLogService.class);

        service = new AgentRouterService();
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "permissionProvider", provider);
        ReflectionTestUtils.setField(service, "ruleRouteLayer", ruleLayer);
        ReflectionTestUtils.setField(service, "paramValidator", validator);
        ReflectionTestUtils.setField(service, "clarifyService", clarify);
        ReflectionTestUtils.setField(service, "routeLogService", logService);
    }

    @Test
    void explicitSqlRuleExtractsSqlArgument() {
        RouteDecision decision = route("/sql SELECT count(*) FROM sh_survey_object");

        assertEquals(RouteConstants.LAYER_RULE, decision.getLayer());
        assertEquals("explicit_sql", decision.getRouteCode());
        assertEquals(RouteConstants.TARGET_MCP_TOOL, decision.getTargetType());
        assertEquals("shreport_query_data", decision.getTargetId());
        assertEquals("SELECT count(*) FROM sh_survey_object", decision.getArgs().get("sql"));
        assertFalse(decision.isClarify());
        assertFalse(decision.isFallback());
        assertEquals(1.0, decision.getConfidence());
    }

    @Test
    void sqlPrefixAndChineseColonRulesAreCaseInsensitive() {
        RouteDecision decision = route("执行SQL：select 1");
        assertEquals("explicit_sql", decision.getRouteCode());
        assertEquals("select 1", decision.getArgs().get("sql"));

        RouteDecision decision2 = route("SQL: select 2");
        assertEquals("explicit_sql", decision2.getRouteCode());
        assertEquals("select 2", decision2.getArgs().get("sql"));
    }

    @Test
    void naturalLanguageDoesNotMatchRuleLayerAndFallsBack() {
        RouteDecision decision = route("打开一张图");
        assertEquals(RouteConstants.LAYER_FALLBACK, decision.getLayer());
        assertTrue(decision.isFallback());
        assertEquals(RouteConstants.TARGET_LLM_CHAT, decision.getTargetType());
    }

    @Test
    void matchedRouteWithoutPermissionIsDeniedInsteadOfFallingBack() {
        userPermissions.clear();
        RouteDecision decision = route("/sql SELECT count(*) FROM sh_survey_object");
        // explicit_sql 无权限限制，仍应命中
        assertEquals("explicit_sql", decision.getRouteCode());

        RouteDecision denied = route("生成整份报告");
        assertEquals(RouteConstants.LAYER_RULE, denied.getLayer());
        assertEquals("flood_report_agent", denied.getRouteCode());
        assertTrue(denied.isDenied());
        assertTrue(denied.isClarify());
        assertNotNull(denied.getClarify());
        assertTrue(denied.getClarify().getQuestion().contains("山洪报告工作台"));
        assertFalse(denied.isFallback());
    }

    @Test
    void missingRequiredArgProducesClarifyAndPendingRouteThenArgFillResumes() {
        RouteDecision first = route("生成整份报告");
        assertEquals(RouteConstants.LAYER_RULE, first.getLayer());
        assertEquals("flood_report_agent", first.getRouteCode());
        assertTrue(first.isClarify());
        assertFalse(first.isDenied());
        assertTrue(first.getMissingArgs().contains("watershed"));
        assertEquals("generate", first.getArgs().get("action"));
        assertNotNull(store.get(CONV_ID, USER), "缺参澄清应保存 pendingRoute");

        RouteDecision second = route("大崖沟");
        assertEquals(RouteConstants.LAYER_RULE, second.getLayer());
        assertEquals("flood_report_agent", second.getRouteCode());
        assertFalse(second.isClarify());
        assertEquals("大崖沟", second.getArgs().get("watershed"));
        assertEquals("generate", second.getArgs().get("action"));
        assertNull(store.get(CONV_ID, USER), "补参后应清除 pendingRoute");
    }

    @Test
    void pendingRouteOptionReceiptResumesCorrectRoute() {
        PendingRoute pending = new PendingRoute();
        pending.setOriginalMessage("帮我查一下吕家河");
        pending.setCreatedAt(System.currentTimeMillis());
        pending.setExpiresAt(System.currentTimeMillis() + 60_000);
        List<ClarifyOption> options = new ArrayList<>();
        options.add(new ClarifyOption("opt1", "调查数据查询", "survey_data_agent", new LinkedHashMap<>()));
        options.add(new ClarifyOption("opt2", "生成报告", "flood_report_agent", new LinkedHashMap<>()));
        pending.setOptions(options);
        store.savePending(CONV_ID, USER, pending);

        RouteDecision decision = route("确认路由：opt1");
        assertEquals(RouteConstants.LAYER_RULE, decision.getLayer());
        assertEquals("survey_data_agent", decision.getRouteCode());
        assertEquals(RouteConstants.TARGET_SUB_AGENT, decision.getTargetType());
        assertFalse(decision.isClarify());
        assertNull(store.get(CONV_ID, USER));
    }

    @Test
    void receiptWithoutPendingResolvesRouteButValidatesRequiredArgs() {
        RouteDecision decision = route("确认路由：open_page");
        assertEquals("open_page", decision.getRouteCode());
        assertTrue(decision.isClarify());
        assertTrue(decision.getMissingArgs().contains("keyword"));
    }

    @Test
    void contextBoundWatershedFillsMissingArgForModifyChapterRule() {
        RouteContext ctx = baseContext("修改第3章：表格再细化");
        ctx.getPageContext().put("boundWatershed", "大崖沟流域");
        RouteDecision decision = service.route(ctx);
        assertEquals("flood_report_agent", decision.getRouteCode());
        assertEquals(RouteConstants.LAYER_RULE, decision.getLayer());
        assertFalse(decision.isClarify());
        assertEquals("modify", decision.getArgs().get("action"));
        assertEquals(3, decision.getArgs().get("chapterNo"));
        assertEquals("表格再细化", decision.getArgs().get("requirement"));
        assertEquals("大崖沟流域", decision.getArgs().get("watershed"));
    }

    @Test
    void pendingRouteDeviatingMessageIsDiscardedAndRerouted() {
        RouteDecision first = route("生成整份报告");
        assertTrue(first.isClarify());
        assertNotNull(store.get(CONV_ID, USER));

        RouteDecision second = route("/sql SELECT 1");
        assertEquals("explicit_sql", second.getRouteCode());
        assertNull(store.get(CONV_ID, USER));
    }

    @Test
    void ruleLayerDoesNotDoBroadKeywordGuess() {
        RouteContext ctx = baseContext("报告生成好了吗");
        RuleRouteLayer.RuleMatch match = new RuleRouteLayer().findMatch(snapshot, ctx);
        assertNull(match);
    }

    private RouteDecision route(String message) {
        return service.route(baseContext(message));
    }

    private RouteContext baseContext(String message) {
        RouteContext ctx = new RouteContext();
        ctx.setConversationId(CONV_ID);
        ctx.setUserId(USER);
        ctx.setUserMessage(message);
        return ctx;
    }

    private static RouteSnapshot buildSnapshot() {
        Map<String, String> cfg = new HashMap<>();
        cfg.put(RouteConstants.CFG_PENDING_TTL, "300");
        cfg.put(RouteConstants.CFG_MAX_CLARIFY_OPTIONS, "3");
        cfg.put(RouteConstants.CFG_RECEIPT_PREFIX, "确认路由：");
        cfg.put(RouteConstants.CFG_DEFAULT_QUESTION, "请确认您想执行哪项操作：");
        cfg.put(RouteConstants.CFG_MISSING_ARG_TEMPLATE, "请提供{param}：{description}");
        cfg.put(RouteConstants.CFG_NO_PERMISSION_TEMPLATE, "您没有使用「{route}」的权限。");
        cfg.put(RouteConstants.CFG_FILL_MAX_CHARS, "60");
        cfg.put(RouteConstants.CFG_RECENT_TURNS_LIMIT, "6");
        cfg.put(RouteConstants.CFG_LOG_MESSAGE_MAX_CHARS, "1000");
        cfg.put(RouteConstants.CFG_FALLBACK_ALL_TOOLS, "false");

        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.setSettings(new RouteSettings(cfg));

        addRoute(snapshot, "open_page", "打开系统页面", RouteConstants.TARGET_TOOL, "open_page", null,
                "{\"keyword\":{\"type\":\"string\",\"required\":true,\"description\":\"页面名称\"}}",
                "{\"tools\":[\"open_page\"]}", "打开一张图");
        addRoute(snapshot, "flood_report_agent", "山洪报告工作台", RouteConstants.TARGET_SUB_AGENT, "flood_report_agent",
                REPORT_ASSISTANT_URL,
                "{\"action\":{\"type\":\"string\",\"required\":true,\"enum\":[\"generate\",\"modify\",\"status\",\"export\",\"bind\"]},\"watershed\":{\"type\":\"string\",\"required\":true,\"fromContext\":\"boundWatershed\"},\"chapterNo\":{\"type\":\"integer\",\"required\":false},\"requirement\":{\"type\":\"string\",\"required\":false}}",
                "{\"tools\":[\"generate_flood_report\",\"get_flood_report_status\"],\"actionToolMap\":{\"generate\":\"generate_flood_report\",\"modify\":\"generate_flood_report\",\"status\":\"get_flood_report_status\"},\"directNoToolActions\":[\"bind\"]}",
                "帮我生成大崖沟流域的报告");
        addRoute(snapshot, "survey_data_agent", "调查数据查询", RouteConstants.TARGET_SUB_AGENT, "survey_data_agent",
                null,
                "{\"question\":{\"type\":\"string\",\"required\":true,\"defaultFrom\":\"userMessage\"}}",
                "{\"tools\":[],\"mcpPluginIds\":[\"2099990000000000106\"]}", "吕家河有多少隐患点");
        addRoute(snapshot, "explicit_sql", "显式 SQL 查询", RouteConstants.TARGET_MCP_TOOL, "shreport_query_data",
                null,
                "{\"sql\":{\"type\":\"string\",\"required\":true}}",
                "{\"mcpPluginId\":\"2099990000000000106\",\"tools\":[\"shreport_query_data\"]}", "执行SQL查询");

        snapshot.getRules().add(rule("r1", "explicit_sql", RouteConstants.MATCH_REGEX,
                "^(?:/sql|sql\\s*[:：]|执行\\s*sql\\s*[:：])\\s*([\\s\\S]+)$", "{\"sql\":\"$1\"}", 100));
        snapshot.getRules().add(rule("r2", "flood_report_agent", RouteConstants.MATCH_EXACT,
                "生成整份报告", "{\"action\":\"generate\"}", 90));
        snapshot.getRules().add(rule("r3", "flood_report_agent", RouteConstants.MATCH_REGEX,
                "^修改第([1-7])章(?:\\s*[：:]\\s*([\\s\\S]*))?$",
                "{\"action\":\"modify\",\"chapterNo\":\"$1\",\"requirement\":\"$2\"}", 90));
        snapshot.getRules().add(rule("r4", "flood_report_agent", RouteConstants.MATCH_EVENT,
                "^确认(?:使用)?流域[：:]\\s*([^|｜]+)[|｜](.+)$",
                "{\"action\":\"bind\",\"watershed\":\"$1\",\"watershedCode\":\"$2\"}", 95));
        snapshot.getRules().sort((a, b) -> Integer.compare(b.getPriority(), a.getPriority()));
        return snapshot;
    }

    private static void addRoute(RouteSnapshot snapshot, String code, String name, String targetType, String targetId,
                                 String requiredPermission, String paramSchema, String toolScope, String... examples) {
        AgentRoute route = new AgentRoute();
        route.setCode(code);
        route.setName(name);
        route.setTargetType(targetType);
        route.setTargetId(targetId);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setParamSchema(paramSchema);
        route.setToolScope(toolScope);
        route.setRequiredPermission(requiredPermission);
        route.setExamples("[\"" + String.join("\",\"", examples) + "\"]");
        snapshot.getRoutes().add(route);
        snapshot.getRouteByCode().put(code, route);
        snapshot.getParamSchemas().put(code, RouteRegistry.parseParamSchema(paramSchema));
        snapshot.getToolScopes().put(code, org.jeecg.modules.airag.router.model.ToolScope.parse(toolScope));
        snapshot.getExamples().put(code, RouteRegistry.parseExamples(route.getExamples()));
        snapshot.getThresholds().put(code, RouteRegistry.parseThresholds(null));
    }

    private static AgentRouteRule rule(String id, String routeCode, String matchType, String pattern, String argExtract, int priority) {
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

    static class InMemoryStore implements RouterSessionStore {
        private final Map<String, PendingRoute> map = new ConcurrentHashMap<>();

        private String key(String conv, String user) {
            return String.valueOf(conv) + ":" + String.valueOf(user);
        }

        @Override
        public PendingRoute getPending(String conversationId, String userId) {
            return map.get(key(conversationId, userId));
        }

        PendingRoute get(String conversationId, String userId) {
            return getPending(conversationId, userId);
        }

        void savePending(String conversationId, String userId, PendingRoute pending) {
            savePending(conversationId, userId, pending, 300);
        }

        @Override
        public void savePending(String conversationId, String userId, PendingRoute pending, int ttlSeconds) {
            map.put(key(conversationId, userId), pending);
        }

        @Override
        public void removePending(String conversationId, String userId) {
            map.remove(key(conversationId, userId));
        }
    }
}