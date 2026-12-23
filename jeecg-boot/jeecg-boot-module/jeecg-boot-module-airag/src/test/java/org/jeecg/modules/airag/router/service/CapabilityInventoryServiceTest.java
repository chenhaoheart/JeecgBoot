package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.flow.entity.AiragFlow;
import org.jeecg.modules.airag.flow.service.IAiragFlowService;
import org.jeecg.modules.airag.llm.entity.AiragMcp;
import org.jeecg.modules.airag.llm.mapper.AiragMcpMapper;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.model.CapabilityDescriptor;
import org.jeecg.modules.airag.router.model.MenuPageDescriptor;
import org.jeecg.modules.airag.router.spi.CapabilityDescriptorProvider;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 能力台账聚合测试：Java 工具/MCP/子智能体/动作/工作流/页面协议与引用关系。
 */
class CapabilityInventoryServiceTest {

    private CapabilityInventoryService service;
    private AgentRouteMapper routeMapper;
    private AgentRouteRuleMapper ruleMapper;
    private AiragMcpMapper mcpMapper;
    private IAiragFlowService flowService;
    private CapabilityDescriptorProvider descriptorProvider;
    private RouteAdminSupportProvider supportProvider;

    @BeforeEach
    void setUp() throws Exception {
        routeMapper = mock(AgentRouteMapper.class);
        ruleMapper = mock(AgentRouteRuleMapper.class);
        mcpMapper = mock(AiragMcpMapper.class);
        flowService = mock(IAiragFlowService.class);
        descriptorProvider = mock(CapabilityDescriptorProvider.class);
        supportProvider = mock(RouteAdminSupportProvider.class);

        when(routeMapper.selectList(any())).thenReturn(buildRoutes());
        when(ruleMapper.selectList(any())).thenReturn(buildRules());
        when(descriptorProvider.describeJavaTools()).thenReturn(buildDescriptors());

        AiragMcp mcp = new AiragMcp();
        mcp.setId("mcp1");
        mcp.setName("山洪调查数据库");
        mcp.setDescr("调查数据查询");
        mcp.setStatus("enable");
        mcp.setTools("[{\"name\":\"shreport_query_data\",\"description\":\"执行只读查询\"}]");
        when(mcpMapper.selectList(any())).thenReturn(List.of(mcp));

        AiragFlow flow = mock(AiragFlow.class);
        when(flow.getId()).thenReturn("flow1");
        when(flow.getName()).thenReturn("报告章节流程");
        when(flow.getDescr()).thenReturn("生成报告章节");
        when(flow.getApplicationName()).thenReturn("山洪报告");
        when(flow.getStatus()).thenReturn("enable");
        when(flowService.list()).thenReturn(List.of(flow));

        when(supportProvider.allPageMenus()).thenReturn(List.of(new MenuPageDescriptor("一张图", "/onemap")));
        when(supportProvider.allPermissions()).thenReturn(Set.of("airag:knowledge:list"));

        service = new CapabilityInventoryService();
        ReflectionTestUtils.setField(service, "routeMapper", routeMapper);
        ReflectionTestUtils.setField(service, "ruleMapper", ruleMapper);
        ReflectionTestUtils.setField(service, "mcpMapper", mcpMapper);
        ReflectionTestUtils.setField(service, "flowService", flowService);
        ReflectionTestUtils.setField(service, "descriptorProvider", descriptorProvider);
        ReflectionTestUtils.setField(service, "supportProvider", supportProvider);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inventoryAggregatesAllCapabilityTypesAndReferences() {
        Map<String, Object> result = service.inventory(null, null, null, true);
        List<Map<String, Object>> items = (List<Map<String, Object>>) result.get("items");
        assertNotNull(items);

        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> item : items) {
            byKey.put(String.valueOf(item.get("key")), item);
        }
        assertTrue(byKey.containsKey("java:open_page"));
        assertTrue(byKey.containsKey("java:gen_report"));
        assertTrue(byKey.containsKey("mcp:mcp1:shreport_query_data"));
        assertTrue(byKey.containsKey("subagent:flood_report_agent"));
        assertTrue(byKey.containsKey("action:flood_report_agent:generate"));
        assertTrue(byKey.containsKey("action:flood_report_agent:modify"));
        assertTrue(byKey.containsKey("workflow:flow1"));
        assertTrue(byKey.containsKey("pages"));
        assertTrue(byKey.containsKey("event:r1"));

        List<String> genRefs = (List<String>) byKey.get("java:gen_report").get("referencedRoutes");
        assertTrue(genRefs.contains("flood_report_agent"));
        List<String> mcpRefs = (List<String>) byKey.get("mcp:mcp1:shreport_query_data").get("referencedRoutes");
        assertTrue(mcpRefs.contains("survey_data_agent"));
        assertEquals(true, byKey.get("workflow:flow1").get("unreferenced"));

        Map<String, Object> generateMeta = (Map<String, Object>) byKey.get("action:flood_report_agent:generate").get("meta");
        assertEquals("gen_report", generateMeta.get("mappedTool"));
        assertEquals(false, generateMeta.get("directNoTool"));
        Map<String, Object> modifyMeta = (Map<String, Object>) byKey.get("action:flood_report_agent:modify").get("meta");
        assertEquals(true, modifyMeta.get("directNoTool"));

        List<String> pageRefs = (List<String>) byKey.get("pages").get("referencedRoutes");
        assertTrue(pageRefs.contains("open_page"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filteringByTypeAndUnreferencedKeepsGlobalCounts() {
        Map<String, Object> mcpOnly = service.inventory(CapabilityInventoryService.TYPE_MCP_TOOL, null, null, false);
        List<Map<String, Object>> items = (List<Map<String, Object>>) mcpOnly.get("items");
        assertEquals(1, items.size());
        assertEquals(CapabilityInventoryService.TYPE_MCP_TOOL, items.get(0).get("type"));
        assertTrue(((Map<String, Object>) mcpOnly.get("counts")).containsKey(CapabilityInventoryService.TYPE_ACTION));

        Map<String, Object> unreferenced = service.inventory(null, null, true, false);
        List<Map<String, Object>> unrefItems = (List<Map<String, Object>>) unreferenced.get("items");
        assertTrue(unrefItems.stream().anyMatch(i -> "workflow:flow1".equals(i.get("key"))));
        assertTrue(unrefItems.stream().allMatch(i -> Boolean.TRUE.equals(i.get("unreferenced"))));
    }

    private List<AgentRoute> buildRoutes() {
        List<AgentRoute> routes = new ArrayList<>();
        routes.add(route("open_page", "打开页面", RouteConstants.TARGET_TOOL, "open_page",
                "{\"tools\":[\"open_page\"]}", "{}"));
        routes.add(route("survey_data_agent", "调查数据查询", RouteConstants.TARGET_SUB_AGENT, "survey_data_agent",
                "{\"tools\":[],\"mcpPluginIds\":[\"mcp1\"]}", "{}"));
        routes.add(route("flood_report_agent", "山洪报告助手", RouteConstants.TARGET_SUB_AGENT, "flood_report_agent",
                "{\"tools\":[\"gen_report\"],\"actionToolMap\":{\"generate\":\"gen_report\"},\"directNoToolActions\":[\"modify\"]}",
                "{\"action\":{\"type\":\"string\",\"required\":true,\"enum\":[\"generate\",\"modify\"]}}"));
        return routes;
    }

    private AgentRoute route(String code, String name, String targetType, String targetId, String toolScope, String paramSchema) {
        AgentRoute route = new AgentRoute();
        route.setId("id-" + code);
        route.setCode(code);
        route.setName(name);
        route.setTargetType(targetType);
        route.setTargetId(targetId);
        route.setStatus(RouteConstants.STATUS_ENABLE);
        route.setToolScope(toolScope);
        route.setParamSchema(paramSchema);
        route.setExamples("[\"示例\"]");
        return route;
    }

    private List<AgentRouteRule> buildRules() {
        AgentRouteRule rule = new AgentRouteRule();
        rule.setId("r1");
        rule.setRouteCode("flood_report_agent");
        rule.setMatchType(RouteConstants.MATCH_EVENT);
        rule.setPattern("^确认流域：(.+)$");
        rule.setPriority(95);
        rule.setStatus(RouteConstants.STATUS_ENABLE);
        return new ArrayList<>(List.of(rule));
    }

    private List<CapabilityDescriptor> buildDescriptors() {
        CapabilityDescriptor openPage = descriptor("open_page", "打开系统页面", "GeneralAgentTools");
        CapabilityDescriptor gen = descriptor("gen_report", "生成报告", "GeneralAgentTools");
        CapabilityDescriptor unused = descriptor("unused_tool", "未接入工具", "JeecgBizToolsProvider");
        return new ArrayList<>(Arrays.asList(openPage, gen, unused));
    }

    private CapabilityDescriptor descriptor(String name, String description, String source) {
        CapabilityDescriptor descriptor = new CapabilityDescriptor();
        descriptor.setName(name);
        descriptor.setDescription(description);
        descriptor.setSource(source);
        return descriptor;
    }
}
