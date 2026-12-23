package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 路由运营台配置维护校验：路由/规则/导航项保存前校验、规范化、警告与审计字段。
 */
class AgentRouteAdminServiceTest {

    private AgentRouteAdminService service;
    private AgentRouteMapper routeMapper;
    private AgentRouteRuleMapper ruleMapper;
    private AgentGuideItemMapper guideItemMapper;
    private CapabilityInventoryService capabilityInventoryService;

    @BeforeEach
    void setUp() {
        routeMapper = mock(AgentRouteMapper.class);
        ruleMapper = mock(AgentRouteRuleMapper.class);
        guideItemMapper = mock(AgentGuideItemMapper.class);
        capabilityInventoryService = mock(CapabilityInventoryService.class);
        RouteAdminSupportProvider supportProvider = mock(RouteAdminSupportProvider.class);
        when(supportProvider.allPermissions()).thenReturn(Set.of("airag:knowledge:list"));
        RouterAdminAuthHelper authHelper = mock(RouterAdminAuthHelper.class);
        when(authHelper.currentUsername()).thenReturn("admin");

        CapabilityInventoryService.InventorySnapshot snapshot = new CapabilityInventoryService.InventorySnapshot();
        snapshot.setJavaToolsAvailable(true);
        snapshot.setJavaToolNames(Set.of("open_page"));
        snapshot.setMcpAvailable(false);
        snapshot.setWorkflowsAvailable(false);
        when(capabilityInventoryService.snapshot(anyBoolean())).thenReturn(snapshot);

        when(routeMapper.selectCount(any())).thenReturn(0L);
        when(routeMapper.insert(any(AgentRoute.class))).thenReturn(1);
        when(routeMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(ruleMapper.insert(any(AgentRouteRule.class))).thenReturn(1);
        when(ruleMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(guideItemMapper.insert(any(AgentGuideItem.class))).thenReturn(1);

        service = new AgentRouteAdminService();
        ReflectionTestUtils.setField(service, "routeMapper", routeMapper);
        ReflectionTestUtils.setField(service, "ruleMapper", ruleMapper);
        ReflectionTestUtils.setField(service, "guideItemMapper", guideItemMapper);
        ReflectionTestUtils.setField(service, "capabilityInventoryService", capabilityInventoryService);
        ReflectionTestUtils.setField(service, "supportProvider", supportProvider);
        ReflectionTestUtils.setField(service, "authHelper", authHelper);
    }

    @Test
    void saveRouteNormalizesAndReturnsWarnings() {
        AgentRoute input = route(null, "my_route", "我的路由", "TOOL", "open_page");
        input.setExamples("");
        input.setDescription(null);
        input.setWhenToUse(null);
        input.setToolScope("{\"tools\":[\"open_page\"]}");

        Map<String, Object> result = service.saveRoute(input);

        @SuppressWarnings("unchecked")
        java.util.List<String> warnings = (java.util.List<String>) result.get("warnings");
        assertTrue(warnings.stream().anyMatch(w -> w.contains("示例问法")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("description")));
        ArgumentCaptor<AgentRoute> captor = ArgumentCaptor.forClass(AgentRoute.class);
        verify(routeMapper).insert(captor.capture());
        AgentRoute saved = captor.getValue();
        assertNotNull(saved.getId());
        assertEquals("[]", saved.getExamples());
        assertEquals("enable", saved.getStatus());
        assertEquals("admin", saved.getCreateBy());
        assertNotNull(saved.getCreateTime());
    }

    @Test
    void saveRouteRejectsInvalidCodeAndJsonExamples() {
        IllegalArgumentException codeError = assertThrows(IllegalArgumentException.class,
                () -> service.saveRoute(route(null, "Bad-Code", "名称", "TOOL", "open_page")));
        assertTrue(codeError.getMessage().contains("路由编码"));

        AgentRoute badExamples = route(null, "valid_code", "名称", "TOOL", "open_page");
        badExamples.setExamples("not-json");
        IllegalArgumentException examplesError = assertThrows(IllegalArgumentException.class, () -> service.saveRoute(badExamples));
        assertTrue(examplesError.getMessage().contains("示例问法"));
    }

    @Test
    void saveRouteRejectsMissingTargetToolAndUnknownScopeTool() {
        AgentRoute missingTarget = route(null, "missing_target", "不存在目标", "TOOL", "ghost_tool");
        IllegalArgumentException targetError = assertThrows(IllegalArgumentException.class, () -> service.saveRoute(missingTarget));
        assertTrue(targetError.getMessage().contains("目标 Java 工具不存在"));

        AgentRoute unknownScope = route(null, "scope_route", "范围工具", "LLM_CHAT", "llm_chat");
        unknownScope.setToolScope("{\"tools\":[\"ghost_tool\"]}");
        IllegalArgumentException scopeError = assertThrows(IllegalArgumentException.class, () -> service.saveRoute(unknownScope));
        assertTrue(scopeError.getMessage().contains("tool_scope 中的 Java 工具不存在"));
    }

    @Test
    void saveRouteWritesActionMappingWarningButStillSaves() {
        AgentRoute input = route(null, "mapping_route", "动作映射", "LLM_CHAT", "llm_chat");
        input.setParamSchema("{\"action\":{\"enum\":[\"generate\"]}}");
        input.setToolScope("{\"actionToolMap\":{\"unknown_action\":\"open_page\"}}");
        input.setExamples("[\"示例一\"]");
        input.setDescription("说明");
        input.setWhenToUse("时机");

        Map<String, Object> result = service.saveRoute(input);
        @SuppressWarnings("unchecked")
        java.util.List<String> warnings = (java.util.List<String>) result.get("warnings");
        assertTrue(warnings.stream().anyMatch(w -> w.contains("actionToolMap")));
        verify(routeMapper).insert(any(AgentRoute.class));
    }

    @Test
    void saveRuleValidatesRegexAndJsonExtract() {
        when(routeMapper.selectCount(any())).thenReturn(1L);
        AgentRouteRule invalidRegex = new AgentRouteRule();
        invalidRegex.setRouteCode("explicit_sql");
        invalidRegex.setMatchType("regex");
        invalidRegex.setPattern("(a+)+");
        IllegalArgumentException regexError = assertThrows(IllegalArgumentException.class, () -> service.saveRule(invalidRegex));
        assertTrue(regexError.getMessage().contains("正则表达式"));

        AgentRouteRule invalidJson = new AgentRouteRule();
        invalidJson.setRouteCode("explicit_sql");
        invalidJson.setMatchType("regex");
        invalidJson.setPattern("^(/sql)(.+)$");
        invalidJson.setArgExtract("{bad json");
        IllegalArgumentException jsonError = assertThrows(IllegalArgumentException.class, () -> service.saveRule(invalidJson));
        assertTrue(jsonError.getMessage().contains("arg_extract"));

        AgentRouteRule valid = new AgentRouteRule();
        valid.setRouteCode("explicit_sql");
        valid.setMatchType("regex");
        valid.setPattern("^(/sql)(.+)$");
        valid.setArgExtract("{\"sql\":\"$1\"}");
        Map<String, Object> result = service.saveRule(valid);
        assertNotNull(result.get("id"));
        ArgumentCaptor<AgentRouteRule> captor = ArgumentCaptor.forClass(AgentRouteRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(100, captor.getValue().getPriority());
        assertEquals("enable", captor.getValue().getStatus());
        assertEquals("admin", captor.getValue().getCreateBy());
    }

    @Test
    void saveGuideItemValidatesPromptAndRouteReference() {
        AgentGuideItem missingPrompt = new AgentGuideItem();
        missingPrompt.setGroupCode("g");
        missingPrompt.setGroupTitle("分组");
        missingPrompt.setTitle("标题");
        missingPrompt.setPrompt(" ");
        IllegalArgumentException promptError = assertThrows(IllegalArgumentException.class, () -> service.saveGuideItem(missingPrompt));
        assertTrue(promptError.getMessage().contains("prompt"));

        AgentGuideItem missingRoute = new AgentGuideItem();
        missingRoute.setGroupCode("g");
        missingRoute.setGroupTitle("分组");
        missingRoute.setTitle("标题");
        missingRoute.setPrompt("问题");
        missingRoute.setRouteCode("not_exists");
        IllegalArgumentException routeError = assertThrows(IllegalArgumentException.class, () -> service.saveGuideItem(missingRoute));
        assertTrue(routeError.getMessage().contains("关联路由不存在"));

        AgentGuideItem valid = new AgentGuideItem();
        valid.setGroupCode("g");
        valid.setGroupTitle("分组");
        valid.setTitle("标题");
        valid.setPrompt("问题");
        valid.setRouteArgs("{\"action\":\"list\"}");
        Map<String, Object> result = service.saveGuideItem(valid);
        assertNotNull(result.get("id"));
        verify(guideItemMapper).insert(any(AgentGuideItem.class));
    }

    private AgentRoute route(String id, String code, String name, String targetType, String targetId) {
        AgentRoute route = new AgentRoute();
        route.setId(id);
        route.setCode(code);
        route.setName(name);
        route.setTargetType(targetType);
        route.setTargetId(targetId);
        route.setParamSchema("{}");
        route.setExamples("[\"示例\"]");
        route.setDescription("说明");
        route.setWhenToUse("时机");
        return route;
    }
}
