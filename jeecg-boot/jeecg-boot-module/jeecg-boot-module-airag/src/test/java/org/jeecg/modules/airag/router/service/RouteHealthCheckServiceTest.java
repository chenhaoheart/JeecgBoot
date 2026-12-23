package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 健康检查测试：目标缺失、工具收窄失效、规则非法、示例/说明缺失、权限找不到、导航项参数非法、未接入能力提示。
 */
class RouteHealthCheckServiceTest {

    private RouteHealthCheckService service;

    @BeforeEach
    void setUp() {
        AgentRouteMapper routeMapper = mock(AgentRouteMapper.class);
        AgentRouteRuleMapper ruleMapper = mock(AgentRouteRuleMapper.class);
        AgentGuideItemMapper guideItemMapper = mock(AgentGuideItemMapper.class);
        CapabilityInventoryService inventoryService = mock(CapabilityInventoryService.class);
        RouteAdminSupportProvider supportProvider = mock(RouteAdminSupportProvider.class);
        when(supportProvider.allPermissions()).thenReturn(Set.of("airag:knowledge:list"));

        CapabilityInventoryService.InventorySnapshot snapshot = new CapabilityInventoryService.InventorySnapshot();
        snapshot.setJavaToolsAvailable(true);
        snapshot.setJavaToolNames(Set.of("open_page"));
        snapshot.setMcpAvailable(false);
        snapshot.setWorkflowsAvailable(false);
        Map<String, Object> unused = new LinkedHashMap<>();
        unused.put("key", "java:unused_tool");
        unused.put("type", CapabilityInventoryService.TYPE_JAVA_TOOL);
        unused.put("typeLabel", "Java 工具");
        unused.put("name", "unused_tool");
        unused.put("unreferenced", true);
        snapshot.getItems().add(unused);
        when(inventoryService.snapshot(anyBoolean())).thenReturn(snapshot);

        AgentRoute route = new AgentRoute();
        route.setId("id-1");
        route.setCode("bad_route");
        route.setName("问题路由");
        route.setTargetType(RouteConstants.TARGET_TOOL);
        route.setTargetId("missing_tool");
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setDescription("说明");
        route.setWhenToUse(null);
        route.setExamples("[]");
        route.setToolScope("{\"tools\":[\"ghost_tool\"]}");
        route.setRequiredPermission("missing:perm");
        route.setParamSchema("{}");
        when(routeMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(route)));

        AgentRouteRule badRule = new AgentRouteRule();
        badRule.setId("r1");
        badRule.setRouteCode("bad_route");
        badRule.setMatchType(RouteConstants.MATCH_REGEX);
        badRule.setPattern("(");
        badRule.setStatus(RouteConstants.STATUS_ENABLE);
        when(ruleMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(badRule)));

        AgentGuideItem badArgsGuide = new AgentGuideItem();
        badArgsGuide.setId("g1");
        badArgsGuide.setTitle("坏参数导航");
        badArgsGuide.setRouteCode("bad_route");
        badArgsGuide.setRouteArgs("not-json");
        badArgsGuide.setStatus(RouteConstants.STATUS_ENABLE);
        AgentGuideItem missingRouteGuide = new AgentGuideItem();
        missingRouteGuide.setId("g2");
        missingRouteGuide.setTitle("缺路由导航");
        missingRouteGuide.setRouteCode("missing_route");
        missingRouteGuide.setStatus(RouteConstants.STATUS_ENABLE);
        when(guideItemMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(badArgsGuide, missingRouteGuide)));

        service = new RouteHealthCheckService();
        ReflectionTestUtils.setField(service, "routeMapper", routeMapper);
        ReflectionTestUtils.setField(service, "ruleMapper", ruleMapper);
        ReflectionTestUtils.setField(service, "guideItemMapper", guideItemMapper);
        ReflectionTestUtils.setField(service, "capabilityInventoryService", inventoryService);
        ReflectionTestUtils.setField(service, "supportProvider", supportProvider);
    }

    @Test
    void checkReportsExpectedIssueCodes() {
        List<Map<String, Object>> issues = service.check(null);
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> issue : issues) {
            codes.add(String.valueOf(issue.get("code")));
        }
        assertTrue(codes.contains("ROUTE_TARGET_MISSING"));
        assertTrue(codes.contains("ROUTE_SCOPE_TOOL_MISSING"));
        assertTrue(codes.contains("ROUTE_NO_EXAMPLES"));
        assertTrue(codes.contains("ROUTE_NO_DESC"));
        assertTrue(codes.contains("ROUTE_PERMISSION_NOT_FOUND"));
        assertTrue(codes.contains("RULE_REGEX_INVALID"));
        assertTrue(codes.contains("GUIDE_ARGS_INVALID"));
        assertTrue(codes.contains("GUIDE_ROUTE_MISSING"));
        assertTrue(codes.contains("CAPABILITY_UNREFERENCED"));
    }

    @Test
    void checkFiltersByRouteCode() {
        List<Map<String, Object>> issues = service.check("bad_route");
        assertFalse(issues.isEmpty());
        for (Map<String, Object> issue : issues) {
            assertTrue("bad_route".equals(issue.get("routeCode")));
        }
    }
}
