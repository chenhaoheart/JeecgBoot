package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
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
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.CapabilityDescriptorProvider;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 路由运营台能力台账：实时探测现有数据源（工具描述 SPI、MCP 配置、路由目录、规则、工作流、菜单）并聚合。
 * 不新建能力表，短缓存（30s），支持手动刷新。
 */
@Slf4j
@Service
public class CapabilityInventoryService {

    private static final long CACHE_TTL_MS = 30_000L;

    public static final String TYPE_JAVA_TOOL = "JAVA_TOOL";
    public static final String TYPE_MCP_TOOL = "MCP_TOOL";
    public static final String TYPE_SUB_AGENT = "SUB_AGENT";
    public static final String TYPE_ACTION = "ACTION";
    public static final String TYPE_WORKFLOW = "WORKFLOW";
    public static final String TYPE_PAGE_HANDOFF = "PAGE_HANDOFF";
    public static final String TYPE_LLM_CHAT = "LLM_CHAT";

    private static final Map<String, String> TYPE_LABELS = new LinkedHashMap<>();

    static {
        TYPE_LABELS.put(TYPE_JAVA_TOOL, "Java 工具");
        TYPE_LABELS.put(TYPE_MCP_TOOL, "MCP 工具");
        TYPE_LABELS.put(TYPE_SUB_AGENT, "子智能体");
        TYPE_LABELS.put(TYPE_ACTION, "领域动作/脚本");
        TYPE_LABELS.put(TYPE_WORKFLOW, "工作流");
        TYPE_LABELS.put(TYPE_PAGE_HANDOFF, "页面与交接");
        TYPE_LABELS.put(TYPE_LLM_CHAT, "普通对话");
    }

    @Data
    public static class InventorySnapshot {
        private List<Map<String, Object>> items = new ArrayList<>();
        private List<String> warnings = new ArrayList<>();
        private long updatedAt;
        private Set<String> javaToolNames = new LinkedHashSet<>();
        private Set<String> mcpToolNames = new LinkedHashSet<>();
        private Map<String, String> mcpPluginStatus = new LinkedHashMap<>();
        private Set<String> workflowIds = new LinkedHashSet<>();
        private boolean javaToolsAvailable;
        private boolean mcpAvailable;
        private boolean workflowsAvailable;
        private boolean pagesAvailable;
        private List<MenuPageDescriptor> pages = new ArrayList<>();
    }

    @Autowired(required = false)
    private AgentRouteMapper routeMapper;
    @Autowired(required = false)
    private AgentRouteRuleMapper ruleMapper;
    @Autowired(required = false)
    private AiragMcpMapper mcpMapper;
    @Autowired(required = false)
    private IAiragFlowService flowService;
    @Autowired(required = false)
    private CapabilityDescriptorProvider descriptorProvider;
    @Autowired(required = false)
    private RouteAdminSupportProvider supportProvider;

    private volatile InventorySnapshot cache;
    private volatile long cachedAt;

    /**
     * 获取能力快照（默认 30s 缓存，refresh=true 强制刷新）。
     */
    public synchronized InventorySnapshot snapshot(boolean refresh) {
        long now = System.currentTimeMillis();
        if (!refresh && cache != null && now - cachedAt < CACHE_TTL_MS) {
            return cache;
        }
        InventorySnapshot snapshot = buildSnapshot();
        snapshot.setUpdatedAt(now);
        cache = snapshot;
        cachedAt = now;
        return snapshot;
    }

    /**
     * 能力台账接口数据：按类型/关键字/是否未接入过滤，并返回全量统计。
     */
    public Map<String, Object> inventory(String type, String keyword, Boolean unreferenced, boolean refresh) {
        InventorySnapshot snapshot = snapshot(refresh);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String typeKey : TYPE_LABELS.keySet()) {
            counts.put(typeKey, 0);
        }
        int totalUnreferenced = 0;
        for (Map<String, Object> item : snapshot.getItems()) {
            String itemType = str(item.get("type"));
            counts.merge(itemType, 1, Integer::sum);
            if (Boolean.TRUE.equals(item.get("unreferenced"))) {
                totalUnreferenced++;
            }
        }
        List<Map<String, Object>> filtered = new ArrayList<>();
        String keywordLower = StringUtils.trimToEmpty(keyword).toLowerCase(Locale.ROOT);
        for (Map<String, Object> item : snapshot.getItems()) {
            if (StringUtils.isNotBlank(type) && !type.equalsIgnoreCase(str(item.get("type")))) {
                continue;
            }
            if (Boolean.TRUE.equals(unreferenced) && !Boolean.TRUE.equals(item.get("unreferenced"))) {
                continue;
            }
            if (!keywordLower.isEmpty()) {
                String haystack = (str(item.get("name")) + " " + str(item.get("description")) + " "
                        + str(item.get("source")) + " " + str(item.get("key"))).toLowerCase(Locale.ROOT);
                if (!haystack.contains(keywordLower)) {
                    continue;
                }
            }
            filtered.add(item);
        }
        List<Map<String, Object>> types = new ArrayList<>();
        for (Map.Entry<String, String> entry : TYPE_LABELS.entrySet()) {
            Map<String, Object> typeItem = new LinkedHashMap<>();
            typeItem.put("type", entry.getKey());
            typeItem.put("label", entry.getValue());
            typeItem.put("count", counts.getOrDefault(entry.getKey(), 0));
            types.add(typeItem);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", filtered);
        result.put("types", types);
        result.put("counts", counts);
        result.put("total", snapshot.getItems().size());
        result.put("totalUnreferenced", totalUnreferenced);
        result.put("updatedAt", snapshot.getUpdatedAt());
        result.put("warnings", snapshot.getWarnings());
        return result;
    }

    private InventorySnapshot buildSnapshot() {
        InventorySnapshot snapshot = new InventorySnapshot();
        List<AgentRoute> routes = loadRoutes();
        List<AgentRouteRule> rules = loadRules();
        buildJavaTools(snapshot, routes);
        buildMcpTools(snapshot, routes);
        buildSubAgentsActionsAndChat(snapshot, routes);
        buildWorkflows(snapshot, routes);
        buildPagesAndProtocols(snapshot, routes, rules);
        for (Map<String, Object> item : snapshot.getItems()) {
            List<?> refs = (List<?>) item.get("referencedRoutes");
            item.put("unreferenced", refs == null || refs.isEmpty());
        }
        return snapshot;
    }

    private void buildJavaTools(InventorySnapshot snapshot, List<AgentRoute> routes) {
        if (descriptorProvider == null) {
            snapshot.getWarnings().add("Java 工具描述提供者不可用，Java 工具台账可能不完整");
            return;
        }
        snapshot.setJavaToolsAvailable(true);
        try {
            List<CapabilityDescriptor> descriptors = descriptorProvider.describeJavaTools();
            if (descriptors == null) {
                return;
            }
            for (CapabilityDescriptor descriptor : descriptors) {
                if (descriptor == null || StringUtils.isBlank(descriptor.getName())) {
                    continue;
                }
                snapshot.getJavaToolNames().add(descriptor.getName());
                List<String> refs = new ArrayList<>();
                for (AgentRoute route : routes) {
                    if (RouteConfigUtils.routeReferencesTool(route, descriptor.getName())) {
                        refs.add(route.getCode());
                    }
                }
                Map<String, Object> item = baseItem("java:" + descriptor.getName(), TYPE_JAVA_TOOL,
                        descriptor.getName(), descriptor.getDescription(), descriptor.getSource(), "available",
                        descriptor.getAuthDescription());
                item.put("parametersSchema", descriptor.getParametersSchema());
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("generalAgentTool", descriptor.isGeneralAgentTool());
                item.put("meta", meta);
                snapshot.getItems().add(item);
            }
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取 Java 工具描述失败: {}", e.getMessage());
            snapshot.getWarnings().add("Java 工具描述读取失败：" + e.getMessage());
        }
    }

    private void buildMcpTools(InventorySnapshot snapshot, List<AgentRoute> routes) {
        if (mcpMapper == null) {
            snapshot.getWarnings().add("MCP 配置不可用，MCP 工具台账可能不完整");
            return;
        }
        snapshot.setMcpAvailable(true);
        try {
            List<AiragMcp> mcps = mcpMapper.selectList(null);
            if (mcps == null) {
                return;
            }
            for (AiragMcp mcp : mcps) {
                if (mcp == null || StringUtils.isBlank(mcp.getId())) {
                    continue;
                }
                snapshot.getMcpPluginStatus().put(mcp.getId(), StringUtils.defaultString(mcp.getStatus()));
                List<String> pluginRefs = mcpReferencingRoutes(routes, mcp.getId(), null);
                JSONArray tools = RouteConfigUtils.tryParseArray(mcp.getTools());
                if (tools == null || tools.isEmpty()) {
                    Map<String, Object> item = baseItem("mcp-plugin:" + mcp.getId(), TYPE_MCP_TOOL,
                            mcp.getName(), StringUtils.defaultIfBlank(mcp.getDescr(), "MCP 插件（工具列表未同步或为空）"),
                            "MCP 配置 airag_mcp", StringUtils.defaultIfBlank(mcp.getStatus(), "unknown"), null);
                    item.put("referencedRoutes", pluginRefs);
                    item.put("meta", mcpMeta(mcp, true));
                    snapshot.getItems().add(item);
                    continue;
                }
                for (Object obj : tools) {
                    if (!(obj instanceof JSONObject toolConfig)) {
                        continue;
                    }
                    String toolName = StringUtils.trimToNull(toolConfig.getString("name"));
                    if (toolName == null) {
                        continue;
                    }
                    snapshot.getMcpToolNames().add(toolName);
                    List<String> refs = mcpReferencingRoutes(routes, mcp.getId(), toolName);
                    Map<String, Object> item = baseItem("mcp:" + mcp.getId() + ":" + toolName, TYPE_MCP_TOOL,
                            toolName, toolConfig.getString("description"), "MCP：" + StringUtils.defaultString(mcp.getName()),
                            StringUtils.defaultIfBlank(mcp.getStatus(), "unknown"), null);
                    Object schema = toolConfig.containsKey("inputSchema") ? toolConfig.get("inputSchema") : toolConfig.get("parameters");
                    if (schema != null) {
                        try {
                            item.put("parametersSchema", JSON.toJSONString(schema));
                        } catch (Exception ignored) {
                        }
                    }
                    item.put("referencedRoutes", refs);
                    item.put("meta", mcpMeta(mcp, false));
                    snapshot.getItems().add(item);
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取 MCP 工具台账失败: {}", e.getMessage());
            snapshot.getWarnings().add("MCP 工具台账读取失败：" + e.getMessage());
        }
    }

    private Map<String, Object> mcpMeta(AiragMcp mcp, boolean toolsEmpty) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("mcpId", mcp.getId());
        meta.put("mcpName", mcp.getName());
        meta.put("category", mcp.getCategory());
        meta.put("mcpType", mcp.getType());
        meta.put("status", mcp.getStatus());
        meta.put("synced", mcp.getSynced());
        meta.put("updateTime", mcp.getUpdateTime());
        meta.put("toolsEmpty", toolsEmpty);
        return meta;
    }

    private List<String> mcpReferencingRoutes(List<AgentRoute> routes, String pluginId, String toolName) {
        List<String> refs = new ArrayList<>();
        for (AgentRoute route : routes) {
            if (route == null) {
                continue;
            }
            ToolScope scope = RouteConfigUtils.scopeOf(route);
            boolean hit = scope.allowPlugin(pluginId);
            if (!hit && toolName != null) {
                hit = RouteConstants.TARGET_MCP_TOOL.equalsIgnoreCase(route.getTargetType())
                        && toolName.equals(route.getTargetId());
            }
            if (!hit && toolName != null) {
                hit = scope.getTools().contains(toolName) || scope.getActionToolMap().containsValue(toolName);
            }
            if (hit && StringUtils.isNotBlank(route.getCode())) {
                refs.add(route.getCode());
            }
        }
        return refs;
    }

    private void buildSubAgentsActionsAndChat(InventorySnapshot snapshot, List<AgentRoute> routes) {
        for (AgentRoute route : routes) {
            if (route == null || StringUtils.isBlank(route.getCode())) {
                continue;
            }
            ToolScope scope = RouteConfigUtils.scopeOf(route);
            if (RouteConstants.TARGET_SUB_AGENT.equalsIgnoreCase(route.getTargetType())) {
                Map<String, Object> item = baseItem("subagent:" + route.getCode(), TYPE_SUB_AGENT,
                        route.getName(), route.getDescription(), "路由目录 ai_agent_route（子智能体入口）",
                        StringUtils.defaultIfBlank(route.getStatus(), "unknown"), route.getRequiredPermission());
                List<String> refs = new ArrayList<>();
                refs.add(route.getCode());
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("routeCode", route.getCode());
                meta.put("targetId", route.getTargetId());
                meta.put("whenToUse", route.getWhenToUse());
                meta.put("examples", RouteConfigUtils.parseExamples(route));
                meta.put("tools", scope.getTools());
                meta.put("mcpPluginIds", scope.getMcpPluginIds());
                meta.put("actionToolMap", scope.getActionToolMap());
                meta.put("directNoToolActions", scope.getDirectNoToolActions());
                meta.put("executionPrompt", route.getExecutionPrompt());
                item.put("meta", meta);
                snapshot.getItems().add(item);
            }
            Set<String> actions = RouteConfigUtils.actionEnum(route);
            for (String action : actions) {
                String mappedTool = scope.getActionToolMap().get(action);
                boolean direct = scope.getDirectNoToolActions().contains(action) || StringUtils.isBlank(mappedTool);
                String description = StringUtils.isBlank(mappedTool)
                        ? (direct ? "直接回复/无工具执行" : "由执行器处理") : "映射工具：" + mappedTool;
                Map<String, Object> item = baseItem("action:" + route.getCode() + ":" + action, TYPE_ACTION,
                        action, description, StringUtils.defaultIfBlank(route.getName(), route.getCode()),
                        StringUtils.defaultIfBlank(route.getStatus(), "unknown"), route.getRequiredPermission());
                List<String> refs = new ArrayList<>();
                refs.add(route.getCode());
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("routeCode", route.getCode());
                meta.put("action", action);
                meta.put("mappedTool", mappedTool);
                meta.put("directNoTool", direct);
                meta.put("trigger", "规则 / LLM 抽取 / 回执");
                item.put("meta", meta);
                snapshot.getItems().add(item);
            }
            if (RouteConstants.TARGET_LLM_CHAT.equalsIgnoreCase(route.getTargetType())) {
                Map<String, Object> item = baseItem("llm:" + route.getCode(), TYPE_LLM_CHAT,
                        route.getName(), route.getDescription(), "对话模型（通用智能体应用）",
                        StringUtils.defaultIfBlank(route.getStatus(), "unknown"), route.getRequiredPermission());
                List<String> refs = new ArrayList<>();
                refs.add(route.getCode());
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("routeCode", route.getCode());
                meta.put("whenToUse", route.getWhenToUse());
                item.put("meta", meta);
                snapshot.getItems().add(item);
            }
        }
    }

    private void buildWorkflows(InventorySnapshot snapshot, List<AgentRoute> routes) {
        if (flowService == null) {
            snapshot.getWarnings().add("工作流服务不可用，工作流台账可能不完整");
            return;
        }
        snapshot.setWorkflowsAvailable(true);
        try {
            List<AiragFlow> flows = flowService.list();
            if (flows == null) {
                return;
            }
            for (AiragFlow flow : flows) {
                if (flow == null || StringUtils.isBlank(flow.getId())) {
                    continue;
                }
                snapshot.getWorkflowIds().add(flow.getId());
                List<String> refs = new ArrayList<>();
                for (AgentRoute route : routes) {
                    if (route != null && RouteConstants.TARGET_WORKFLOW.equalsIgnoreCase(route.getTargetType())
                            && flow.getId().equals(route.getTargetId())) {
                        refs.add(route.getCode());
                    }
                }
                Map<String, Object> item = baseItem("workflow:" + flow.getId(), TYPE_WORKFLOW,
                        flow.getName(), flow.getDescr(), StringUtils.defaultIfBlank(flow.getApplicationName(), "流程编排"),
                        StringUtils.defaultIfBlank(flow.getStatus(), "unknown"), null);
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("flowId", flow.getId());
                meta.put("applicationName", flow.getApplicationName());
                meta.put("status", flow.getStatus());
                meta.put("updateTime", flow.getUpdateTime());
                meta.put("triggerCron", flow.getTriggerCron());
                item.put("meta", meta);
                snapshot.getItems().add(item);
            }
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取工作流台账失败: {}", e.getMessage());
            snapshot.getWarnings().add("工作流台账读取失败：" + e.getMessage());
        }
    }

    private void buildPagesAndProtocols(InventorySnapshot snapshot, List<AgentRoute> routes, List<AgentRouteRule> rules) {
        if (supportProvider != null) {
            snapshot.setPagesAvailable(true);
            try {
                List<MenuPageDescriptor> pages = supportProvider.allPageMenus();
                if (pages == null) {
                    pages = new ArrayList<>();
                }
                snapshot.setPages(pages);
                List<String> refs = new ArrayList<>();
                for (AgentRoute route : routes) {
                    if (RouteConfigUtils.routeReferencesTool(route, "open_page")) {
                        refs.add(route.getCode());
                    }
                }
                Map<String, Object> item = baseItem("pages", TYPE_PAGE_HANDOFF, "页面导航（open_page）",
                        "共 " + pages.size() + " 个可跳转页面菜单；open_page 运行时按当前登录用户菜单权限动态匹配",
                        "系统菜单 sys_permission", "available", "按当前登录用户有权限的菜单动态过滤");
                item.put("referencedRoutes", refs);
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("pageCount", pages.size());
                meta.put("pages", pages);
                item.put("meta", meta);
                snapshot.getItems().add(item);
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]读取页面菜单失败: {}", e.getMessage());
                snapshot.getWarnings().add("页面菜单能力读取失败：" + e.getMessage());
            }
        } else {
            snapshot.getWarnings().add("菜单/权限目录提供者不可用，页面能力台账不完整");
        }
        for (AgentRouteRule rule : rules) {
            if (rule == null || !RouteConstants.MATCH_EVENT.equalsIgnoreCase(rule.getMatchType())) {
                continue;
            }
            Map<String, Object> item = baseItem("event:" + rule.getId(), TYPE_PAGE_HANDOFF, "回执协议",
                    rule.getPattern(), "规则层规则（event）", StringUtils.defaultIfBlank(rule.getStatus(), "unknown"), null);
            List<String> refs = new ArrayList<>();
            if (StringUtils.isNotBlank(rule.getRouteCode())) {
                refs.add(rule.getRouteCode());
            }
            item.put("referencedRoutes", refs);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("ruleId", rule.getId());
            meta.put("routeCode", rule.getRouteCode());
            meta.put("matchType", rule.getMatchType());
            meta.put("pattern", rule.getPattern());
            meta.put("priority", rule.getPriority());
            item.put("meta", meta);
            snapshot.getItems().add(item);
        }
    }

    private static Map<String, Object> baseItem(String key, String type, String name, String description,
                                                String source, String status, String auth) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("type", type);
        item.put("typeLabel", TYPE_LABELS.getOrDefault(type, type));
        item.put("name", StringUtils.defaultIfBlank(name, key));
        item.put("description", StringUtils.defaultString(description));
        item.put("source", StringUtils.defaultString(source));
        item.put("status", StringUtils.defaultIfBlank(status, "available"));
        item.put("auth", StringUtils.defaultString(auth));
        item.put("referencedRoutes", new ArrayList<String>());
        return item;
    }

    private List<AgentRoute> loadRoutes() {
        if (routeMapper == null) {
            return new ArrayList<>();
        }
        try {
            List<AgentRoute> routes = routeMapper.selectList(new LambdaQueryWrapper<AgentRoute>()
                    .orderByAsc(AgentRoute::getSortNo).orderByAsc(AgentRoute::getCode));
            return routes == null ? new ArrayList<>() : routes;
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取路由目录失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<AgentRouteRule> loadRules() {
        if (ruleMapper == null) {
            return new ArrayList<>();
        }
        try {
            List<AgentRouteRule> rules = ruleMapper.selectList(null);
            return rules == null ? new ArrayList<>() : rules;
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取路由规则失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
