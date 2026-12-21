package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.model.AgentGuideGroupVO;
import org.jeecg.modules.airag.router.model.AgentGuideItemVO;
import org.jeecg.modules.airag.router.model.AgentGuideVO;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashSet;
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
 * 通用智能体新建对话导航（AgentGuideService）回归：
 * 开关、路由启用状态、用户权限过滤、空分组过滤、route_args 解析降级、tips 解析与异常降级。
 */
class AgentGuideServiceTest {

    private static final String REPORT_MENU_PERMISSION = "/super/airag/shreport/ShReportAssistant";
    private static final String KNOWLEDGE_PERMISSION = "airag:knowledge:list";

    private AgentGuideService service;
    private AgentGuideItemMapper mapper;
    private RouteSnapshot snapshot;
    private Map<String, Set<String>> userPermissions;

    @BeforeEach
    void setUp() {
        snapshot = buildSnapshot();
        RouteRegistry registry = mock(RouteRegistry.class);
        when(registry.load()).thenReturn(snapshot);
        mapper = mock(AgentGuideItemMapper.class);
        when(mapper.selectList(any())).thenReturn(buildItems());

        userPermissions = new LinkedHashMap<>();
        RoutePermissionProvider provider = username -> username == null
                ? Set.of()
                : userPermissions.getOrDefault(username, Set.of());

        service = new AgentGuideService();
        ReflectionTestUtils.setField(service, "guideItemMapper", mapper);
        ReflectionTestUtils.setField(service, "routeRegistry", registry);
        ReflectionTestUtils.setField(service, "permissionProvider", provider);
        // 使用真实的 AgentRouterService.isAllowed 校验路由权限
        ReflectionTestUtils.setField(service, "agentRouterService", new AgentRouterService());
    }

    @Test
    void disabledSettingReturnsEmptyGuide() {
        Map<String, String> cfg = new LinkedHashMap<>(snapshot.getSettings().asMap());
        cfg.put(RouteConstants.CFG_GUIDE_ENABLED, "FALSE");
        snapshot.setSettings(new RouteSettings(cfg));

        AgentGuideVO guide = service.buildGuide("admin");

        assertFalse(guide.isEnabled());
        assertTrue(guide.getGroups().isEmpty());
    }

    @Test
    void missingEnabledSettingDefaultsToEnabled() {
        Map<String, String> cfg = new LinkedHashMap<>(snapshot.getSettings().asMap());
        cfg.remove(RouteConstants.CFG_GUIDE_ENABLED);
        snapshot.setSettings(new RouteSettings(cfg));
        userPermissions.put("admin", fullPermissions());

        AgentGuideVO guide = service.buildGuide("admin");

        assertTrue(guide.isEnabled());
        assertEquals(6, guide.getGroups().size());
    }

    @Test
    void disabledOrMissingRouteCodeItemsAreFiltered() {
        userPermissions.put("admin", fullPermissions());
        RouteSnapshot custom = snapshot;
        // flood_report_agent 路由停用，且增加一条不存在的 route_code 项
        for (AgentRoute route : custom.getRoutes()) {
            if ("flood_report_agent".equals(route.getCode())) {
                route.setStatus("disable");
            }
        }
        List<AgentGuideItem> items = buildItems();
        items.add(item("2099990000000000490", "report", "山洪报告", "desc", "icon", 40,
                "不存在的路由项", "不存在", "不存在的路由项", "not_exists_route", "{\"action\":\"status\"}", null, 99, "enable"));
        when(mapper.selectList(any())).thenReturn(items);

        AgentGuideVO guide = service.buildGuide("admin");

        List<String> groupCodes = groupCodes(guide);
        assertFalse(groupCodes.contains("report"));
        assertTrue(groupCodes.contains("material"));
        assertEquals(5, guide.getGroups().size());
    }

    @Test
    void userWithoutPermissionsCannotSeeReportKnowledgeOrMaterialGroups() {
        userPermissions.put("lowuser", new HashSet<>());

        AgentGuideVO guide = service.buildGuide("lowuser");

        List<String> groupCodes = groupCodes(guide);
        assertEquals(List.of("navigate", "data", "chat"), groupCodes);
    }

    @Test
    void unauthenticatedUserOnlySeesPublicGroups() {
        AgentGuideVO guide = service.buildGuide(null);

        assertEquals(List.of("navigate", "data", "chat"), groupCodes(guide));
    }

    @Test
    void userWithFullPermissionsSeesAllSixGroupsInOrder() {
        userPermissions.put("admin", fullPermissions());

        AgentGuideVO guide = service.buildGuide("admin");

        assertEquals(List.of("navigate", "knowledge", "data", "report", "material", "chat"), groupCodes(guide));
        assertTrue(guide.isEnabled());
        assertEquals("你好，我是山水安澜智能助手", guide.getTitle());
        assertEquals("可以直接提问，也可以从下面选择常用操作开始", guide.getSubtitle());
        assertEquals(List.of("提示一", "提示二"), guide.getTips());
        // 组内按 sort_no 排序，组头取同组首条记录
        AgentGuideGroupVO navigate = guide.getGroups().get(0);
        assertEquals("页面导航", navigate.getTitle());
        assertEquals("打开系统功能页面", navigate.getDescription());
        assertEquals("ant-design:compass-outlined", navigate.getIcon());
        assertEquals(10, navigate.getSortNo());
        assertEquals("打开一张图", navigate.getItems().get(0).getTitle());
        assertEquals("打开图像识别", navigate.getItems().get(1).getTitle());
        assertEquals("打开AI应用管理", navigate.getItems().get(2).getTitle());
        assertEquals("打开山洪报告助手", navigate.getItems().get(3).getTitle());
    }

    @Test
    void emptyGroupsAreFilteredOut() {
        userPermissions.put("lowuser", new HashSet<>());
        List<AgentGuideItem> items = buildItems();
        // 仅保留一个无权限路由项的分组
        items.removeIf(item -> !"knowledge".equals(item.getGroupCode()));
        items.add(item("2099990000000000491", "onlyhidden", "隐藏组", "desc", "icon", 70,
                "隐藏命令", "隐藏命令", "隐藏命令", "kb_agent", "{\"question\":\"x\"}", null, 10, "enable"));
        when(mapper.selectList(any())).thenReturn(items);

        AgentGuideVO guide = service.buildGuide("lowuser");

        assertTrue(guide.isEnabled());
        assertTrue(guide.getGroups().isEmpty());
    }

    @Test
    void routeArgsValidJsonParsedAsObject() {
        userPermissions.put("admin", fullPermissions());

        AgentGuideVO guide = service.buildGuide("admin");

        AgentGuideItemVO reportItem = findItem(guide, "2099990000000000411");
        assertNotNull(reportItem);
        assertEquals("flood_report_agent", reportItem.getRouteCode());
        assertNotNull(reportItem.getRouteArgs());
        assertEquals("generate", reportItem.getRouteArgs().get("action"));
        assertEquals("大崖沟流域", reportItem.getRouteArgs().get("watershed"));

        AgentGuideItemVO chatItem = findItem(guide, "2099990000000000418");
        assertNotNull(chatItem);
        assertNull(chatItem.getRouteCode());
        assertNull(chatItem.getRouteArgs());
    }

    @Test
    void invalidRouteArgsJsonDegradesToNullWithoutFailingGuide() {
        userPermissions.put("admin", fullPermissions());
        List<AgentGuideItem> items = buildItems();
        items.add(item("2099990000000000492", "navigate", "页面导航", "打开系统功能页面", "ant-design:compass-outlined", 10,
                "非法参数项", "非法参数", "非法参数项", "open_page", "{not-json", null, 50, "enable"));
        items.add(item("2099990000000000493", "navigate", "页面导航", "打开系统功能页面", "ant-design:compass-outlined", 10,
                "数组参数项", "数组参数", "数组参数项", "open_page", "[1,2]", null, 60, "enable"));
        items.add(item("2099990000000000494", "navigate", "页面导航", "打开系统功能页面", "ant-design:compass-outlined", 10,
                "空白参数项", "空白参数", "空白参数项", "open_page", "   ", null, 70, "enable"));
        when(mapper.selectList(any())).thenReturn(items);

        AgentGuideVO guide = service.buildGuide("admin");

        assertTrue(guide.isEnabled());
        AgentGuideItemVO invalidItem = findItem(guide, "2099990000000000492");
        assertNotNull(invalidItem);
        assertEquals("open_page", invalidItem.getRouteCode());
        assertNull(invalidItem.getRouteArgs());
        assertNull(findItem(guide, "2099990000000000493").getRouteArgs());
        assertNull(findItem(guide, "2099990000000000494").getRouteArgs());
        // 其它项不受影响
        assertNotNull(findItem(guide, "2099990000000000401").getRouteArgs());
    }

    @Test
    void tipsAreParsedFromJsonArray() {
        assertEquals(List.of("a", "b"), AgentGuideService.parseTips("[\"a\",\"b\"]"));
        assertTrue(AgentGuideService.parseTips("not-json").isEmpty());
        assertTrue(AgentGuideService.parseTips("{\"a\":1}").isEmpty());
        assertTrue(AgentGuideService.parseTips("").isEmpty());
        assertTrue(AgentGuideService.parseTips(null).isEmpty());
    }

    @Test
    void missingTitleAndSubtitleReturnEmptyStrings() {
        Map<String, String> cfg = new LinkedHashMap<>();
        cfg.put(RouteConstants.CFG_GUIDE_ENABLED, "true");
        snapshot.setSettings(new RouteSettings(cfg));
        userPermissions.put("admin", fullPermissions());

        AgentGuideVO guide = service.buildGuide("admin");

        assertEquals("", guide.getTitle());
        assertEquals("", guide.getSubtitle());
        assertTrue(guide.getTips().isEmpty());
    }

    @Test
    void itemRequiredPermissionOverridesRoutePermission() {
        List<AgentGuideItem> items = new ArrayList<>();
        items.add(item("2099990000000000495", "navigate", "页面导航", "desc", "icon", 10,
                "需额外权限", "需额外权限", "需额外权限", "open_page", "{\"keyword\":\"一张图\"}", "custom:guide:perm", 10, "enable"));
        items.add(item("2099990000000000496", "navigate", "页面导航", "desc", "icon", 10,
                "无额外权限", "无额外权限", "无额外权限", "open_page", "{\"keyword\":\"图像识别\"}", null, 20, "enable"));
        when(mapper.selectList(any())).thenReturn(items);

        userPermissions.put("userA", Set.of());
        AgentGuideVO withoutPerm = service.buildGuide("userA");
        assertEquals(1, withoutPerm.getGroups().get(0).getItems().size());
        assertEquals("无额外权限", withoutPerm.getGroups().get(0).getItems().get(0).getTitle());

        userPermissions.put("userB", Set.of("custom:guide:perm"));
        AgentGuideVO withPerm = service.buildGuide("userB");
        assertEquals(2, withPerm.getGroups().get(0).getItems().size());
    }

    @Test
    void itemSpecifiedPermissionIsNonEmptyCheck() {
        assertTrue(AgentGuideService.matchesPermission(null, Set.of()));
        assertTrue(AgentGuideService.matchesPermission(" ", Set.of()));
        assertFalse(AgentGuideService.matchesPermission("a", Set.of()));
        assertTrue(AgentGuideService.matchesPermission("a,b", Set.of("b")));
        assertTrue(AgentGuideService.matchesPermission("a|b", Set.of("a")));
        assertFalse(AgentGuideService.matchesPermission("a,b", Set.of("c")));
    }

    @Test
    void disabledItemStatusIsFiltered() {
        userPermissions.put("admin", fullPermissions());
        List<AgentGuideItem> items = buildItems();
        items.get(0).setStatus("disable");
        when(mapper.selectList(any())).thenReturn(items);

        AgentGuideVO guide = service.buildGuide("admin");

        assertNull(findItem(guide, "2099990000000000401"));
        assertNotNull(findItem(guide, "2099990000000000402"));
    }

    @Test
    void mapperFailureDegradesToDisabledGuide() {
        when(mapper.selectList(any())).thenThrow(new RuntimeException("db down"));

        AgentGuideVO guide = service.buildGuide("admin");

        assertFalse(guide.isEnabled());
        assertTrue(guide.getGroups().isEmpty());
    }

    @Test
    void nullDependenciesReturnDisabledGuide() {
        AgentGuideService bare = new AgentGuideService();
        AgentGuideVO guide = bare.buildGuide("admin");

        assertFalse(guide.isEnabled());
        assertTrue(guide.getGroups().isEmpty());
    }

    // ============================================================ fixtures ============================================================

    private Set<String> fullPermissions() {
        return Set.of(REPORT_MENU_PERMISSION, KNOWLEDGE_PERMISSION);
    }

    private List<String> groupCodes(AgentGuideVO guide) {
        List<String> codes = new ArrayList<>();
        for (AgentGuideGroupVO group : guide.getGroups()) {
            codes.add(group.getCode());
        }
        return codes;
    }

    private AgentGuideItemVO findItem(AgentGuideVO guide, String id) {
        for (AgentGuideGroupVO group : guide.getGroups()) {
            for (AgentGuideItemVO item : group.getItems()) {
                if (id.equals(item.getId())) {
                    return item;
                }
            }
        }
        return null;
    }

    private RouteSnapshot buildSnapshot() {
        RouteSnapshot s = new RouteSnapshot();
        addRoute(s, route("open_page", "enable", null));
        addRoute(s, route("kb_agent", "enable", KNOWLEDGE_PERMISSION));
        addRoute(s, route("survey_data_agent", "enable", null));
        addRoute(s, route("flood_report_agent", "enable", REPORT_MENU_PERMISSION));
        addRoute(s, route("report_material", "enable", REPORT_MENU_PERMISSION));
        addRoute(s, route("llm_chat", "enable", null));

        Map<String, String> cfg = new LinkedHashMap<>();
        cfg.put(RouteConstants.CFG_GUIDE_ENABLED, "true");
        cfg.put(RouteConstants.CFG_GUIDE_TITLE, "你好，我是山水安澜智能助手");
        cfg.put(RouteConstants.CFG_GUIDE_SUBTITLE, "可以直接提问，也可以从下面选择常用操作开始");
        cfg.put(RouteConstants.CFG_GUIDE_TIPS, "[\"提示一\",\"提示二\"]");
        s.setSettings(new RouteSettings(cfg));
        return s;
    }

    private AgentRoute route(String code, String status, String requiredPermission) {
        AgentRoute route = new AgentRoute();
        route.setId("route-" + code);
        route.setCode(code);
        route.setName(code);
        route.setStatus(status);
        route.setRequiredPermission(requiredPermission);
        return route;
    }

    private void addRoute(RouteSnapshot s, AgentRoute route) {
        s.getRoutes().add(route);
        s.getRouteByCode().put(route.getCode(), route);
    }

    private List<AgentGuideItem> buildItems() {
        List<AgentGuideItem> items = new ArrayList<>();
        String navDesc = "打开系统功能页面";
        String navIcon = "ant-design:compass-outlined";
        // navigate（刻意乱序，验证排序）
        items.add(item("2099990000000000401", "navigate", "页面导航", navDesc, navIcon, 10,
                "打开一张图", "进入一张图", "打开一张图", "open_page", "{\"keyword\":\"一张图\"}", null, 10, "enable"));
        items.add(item("2099990000000000402", "navigate", "页面导航", navDesc, navIcon, 10,
                "打开图像识别", "进入图像识别", "打开图像识别", "open_page", "{\"keyword\":\"图像识别\"}", null, 20, "enable"));
        items.add(item("2099990000000000404", "navigate", "页面导航", navDesc, navIcon, 10,
                "打开山洪报告助手", "进入山洪报告助手", "打开山洪报告助手", "open_page", "{\"keyword\":\"山洪报告助手\"}", null, 40, "enable"));
        items.add(item("2099990000000000403", "navigate", "页面导航", navDesc, navIcon, 10,
                "打开AI应用管理", "进入AI应用管理", "打开AI应用管理", "open_page", "{\"keyword\":\"AI应用管理\"}", null, 30, "enable"));
        // knowledge
        items.add(item("2099990000000000405", "knowledge", "知识库问答", "查询一期成果知识库", "ant-design:book-outlined", 20,
                "大崖沟一期成果报告摘要", "查看摘要", "大崖沟一期成果报告摘要", "kb_agent", "{\"question\":\"大崖沟一期成果报告摘要\"}", null, 10, "enable"));
        // data
        items.add(item("2099990000000000408", "data", "调查数据查询", "查询调查成果库", "ant-design:bar-chart-outlined", 30,
                "吕家河有多少隐患点", "统计隐患点", "吕家河有多少隐患点", "survey_data_agent", "{\"question\":\"吕家河有多少隐患点\"}", null, 10, "enable"));
        // report
        items.add(item("2099990000000000411", "report", "山洪报告", "生成与修改报告", "ant-design:file-done-outlined", 40,
                "生成整份报告", "生成整份报告", "帮我生成大崖沟流域的整份报告", "flood_report_agent",
                "{\"action\":\"generate\",\"watershed\":\"大崖沟流域\"}", null, 10, "enable"));
        items.add(item("2099990000000000415", "report", "山洪报告", "生成与修改报告", "ant-design:file-done-outlined", 40,
                "导出 Word 报告", "导出报告", "导出Word报告", "flood_report_agent", "{\"action\":\"export\"}", null, 50, "enable"));
        // material
        items.add(item("2099990000000000416", "material", "流域资料", "查看与上传流域资料", "ant-design:folder-open-outlined", 50,
                "当前流域有哪些资料", "查看清单", "当前流域有哪些资料", "report_material", "{\"action\":\"list\"}", null, 10, "enable"));
        // chat
        items.add(item("2099990000000000418", "chat", "普通问答", "概念咨询与写作建议", "ant-design:message-outlined", 60,
                "什么是山洪危险区", "了解概念", "什么是山洪危险区", null, null, null, 10, "enable"));
        return items;
    }

    private AgentGuideItem item(String id, String groupCode, String groupTitle, String groupDesc, String groupIcon,
                                Integer groupSort, String title, String description, String prompt,
                                String routeCode, String routeArgs, String requiredPermission,
                                Integer sortNo, String status) {
        AgentGuideItem item = new AgentGuideItem();
        item.setId(id);
        item.setGroupCode(groupCode);
        item.setGroupTitle(groupTitle);
        item.setGroupDesc(groupDesc);
        item.setGroupIcon(groupIcon);
        item.setGroupSort(groupSort);
        item.setTitle(title);
        item.setDescription(description);
        item.setIcon("ant-design:file-outlined");
        item.setPrompt(prompt);
        item.setRouteCode(routeCode);
        item.setRouteArgs(routeArgs);
        item.setRequiredPermission(requiredPermission);
        item.setSortNo(sortNo);
        item.setStatus(status);
        return item;
    }
}