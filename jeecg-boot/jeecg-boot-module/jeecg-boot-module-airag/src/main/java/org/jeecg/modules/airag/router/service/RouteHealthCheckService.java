package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 路由健康检查：基于实时配置、能力台账与权限目录计算错误/警告/信息级别的问题。
 * 仅在运营台展示，不阻断真实路由。
 */
@Slf4j
@Service
public class RouteHealthCheckService {

    public static final String SEVERITY_ERROR = "ERROR";
    public static final String SEVERITY_WARN = "WARN";
    public static final String SEVERITY_INFO = "INFO";

    @Autowired(required = false)
    private AgentRouteMapper routeMapper;
    @Autowired(required = false)
    private AgentRouteRuleMapper ruleMapper;
    @Autowired(required = false)
    private AgentGuideItemMapper guideItemMapper;
    @Autowired(required = false)
    private CapabilityInventoryService capabilityInventoryService;
    @Autowired(required = false)
    private RouteConfigSchemaService configSchemaService;
    @Autowired(required = false)
    private RouteAdminSupportProvider supportProvider;

    /**
     * @param routeCodeFilter 为空检查全部；非空只返回该路由相关问题
     */
    public List<Map<String, Object>> check(String routeCodeFilter) {
        List<Map<String, Object>> issues = new ArrayList<>();
        List<AgentRoute> routes = loadRoutes();
        List<AgentRouteRule> rules = loadRules();
        List<AgentGuideItem> guideItems = loadGuideItems();
        CapabilityInventoryService.InventorySnapshot snapshot = capabilityInventoryService == null
                ? new CapabilityInventoryService.InventorySnapshot()
                : capabilityInventoryService.snapshot(false);

        Map<String, AgentRoute> routeByCode = new LinkedHashMap<>();
        for (AgentRoute route : routes) {
            if (route != null && StringUtils.isNotBlank(route.getCode())) {
                routeByCode.put(route.getCode(), route);
            }
        }

        checkGlobalConfig(issues);
        checkRoutes(issues, routes, snapshot);
        checkRules(issues, rules, routeByCode);
        checkGuideItems(issues, guideItems, routeByCode, snapshot);
        checkUnreferencedCapabilities(issues, snapshot);

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> issue : issues) {
            if (StringUtils.isNotBlank(routeCodeFilter)) {
                if (!routeCodeFilter.equals(issue.get("routeCode"))) {
                    continue;
                }
            }
            filtered.add(issue);
        }
        filtered.sort(Comparator.comparingInt(issue -> severityWeight(String.valueOf(issue.get("severity")))));
        return filtered;
    }

    private void checkGlobalConfig(List<Map<String, Object>> issues) {
        if (configSchemaService == null) {
            return;
        }
        try {
            RouteConfigSchemaService.ValidationResult result = configSchemaService.validateAll(configSchemaService.loadConfigValues());
            if (result != null) {
                for (String error : result.getErrors()) {
                    issues.add(issue(SEVERITY_ERROR, "CONFIG_INVALID", null, "全局配置异常", error,
                            "到「全局配置」修正该配置项", "config"));
                }
                for (String warning : result.getWarnings()) {
                    issues.add(issue(SEVERITY_WARN, "CONFIG_WARNING", null, "全局配置提醒", warning,
                            "到「全局配置」确认该配置项", "config"));
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]全局配置健康检查失败: {}", e.getMessage());
        }
    }

    private void checkRoutes(List<Map<String, Object>> issues, List<AgentRoute> routes,
                             CapabilityInventoryService.InventorySnapshot snapshot) {
        Set<String> allPermissions = null;
        if (supportProvider != null) {
            try {
                allPermissions = supportProvider.allPermissions();
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]读取权限目录失败: {}", e.getMessage());
            }
        }
        for (AgentRoute route : routes) {
            if (route == null || StringUtils.isBlank(route.getCode())) {
                continue;
            }
            String code = route.getCode();
            boolean enabled = RouteConfigUtils.isEnable(route.getStatus());
            ToolScope scope = RouteConfigUtils.scopeOf(route);
            Set<String> actionEnum = RouteConfigUtils.actionEnum(route);

            if (enabled && RouteConfigUtils.parseExamples(route).isEmpty()) {
                issues.add(issue(SEVERITY_WARN, "ROUTE_NO_EXAMPLES", code, "路由缺少示例问法",
                        "路由「" + code + "」没有任何示例问法，语义层将无法命中", "补充 3~10 条典型问法或依赖规则/LLM 路由", "route"));
            }
            if (enabled && (StringUtils.isBlank(route.getDescription()) || StringUtils.isBlank(route.getWhenToUse()))) {
                issues.add(issue(SEVERITY_WARN, "ROUTE_NO_DESC", code, "路由缺少使用说明",
                        "路由「" + code + "」缺少 description 或 when_to_use", "补全说明，决策层/LLM 路由层依赖这些字段", "route"));
            }

            String targetType = StringUtils.trimToEmpty(route.getTargetType());
            String targetId = StringUtils.trimToEmpty(route.getTargetId());
            if (RouteConstants.TARGET_TOOL.equalsIgnoreCase(targetType) && snapshot.isJavaToolsAvailable()
                    && !snapshot.getJavaToolNames().contains(targetId)) {
                issues.add(issue(SEVERITY_ERROR, "ROUTE_TARGET_MISSING", code, "路由目标工具不存在",
                        "路由「" + code + "」指向的 Java 工具「" + targetId + "」未在工具注册表中找到",
                        "检查 target_id 是否拼错或工具是否已下线", "route"));
            }
            if (RouteConstants.TARGET_MCP_TOOL.equalsIgnoreCase(targetType) && snapshot.isMcpAvailable()
                    && !snapshot.getMcpToolNames().contains(targetId)) {
                issues.add(issue(SEVERITY_ERROR, "ROUTE_TARGET_MISSING", code, "路由目标 MCP 工具不存在",
                        "路由「" + code + "」指向的 MCP 工具「" + targetId + "」未在已同步的 MCP 工具中找到",
                        "检查 target_id 或到「MCP配置」同步工具列表", "route"));
            }
            if (RouteConstants.TARGET_WORKFLOW.equalsIgnoreCase(targetType) && snapshot.isWorkflowsAvailable()
                    && !snapshot.getWorkflowIds().contains(targetId)) {
                issues.add(issue(SEVERITY_ERROR, "ROUTE_TARGET_MISSING", code, "路由目标工作流不存在",
                        "路由「" + code + "」指向的工作流「" + targetId + "」不存在",
                        "检查 target_id 是否拼错或流程是否已删除", "route"));
            }

            if (snapshot.isJavaToolsAvailable()) {
                for (String tool : scope.getTools()) {
                    if (StringUtils.isNotBlank(tool) && !snapshot.getJavaToolNames().contains(tool)) {
                        issues.add(issue(SEVERITY_ERROR, "ROUTE_SCOPE_TOOL_MISSING", code, "工具收窄引用失效",
                                "路由「" + code + "」tool_scope.tools 中的工具「" + tool + "」未注册",
                                "到路由编辑修正 tool_scope", "route"));
                    }
                }
            }
            if (snapshot.isMcpAvailable()) {
                for (String pluginId : scope.getMcpPluginIds()) {
                    if (StringUtils.isBlank(pluginId)) {
                        continue;
                    }
                    if (!snapshot.getMcpPluginStatus().containsKey(pluginId)) {
                        issues.add(issue(SEVERITY_ERROR, "ROUTE_SCOPE_MCP_MISSING", code, "工具收窄引用的 MCP 插件不存在",
                                "路由「" + code + "」tool_scope 引用的 MCP 插件「" + pluginId + "」不存在",
                                "到路由编辑修正或到「MCP配置」确认插件", "route"));
                    } else if (!"enable".equalsIgnoreCase(snapshot.getMcpPluginStatus().get(pluginId))) {
                        issues.add(issue(SEVERITY_ERROR, "ROUTE_SCOPE_MCP_DISABLED", code, "工具收窄引用的 MCP 插件已禁用",
                                "路由「" + code + "」引用的 MCP 插件「" + pluginId + "」当前状态为 "
                                        + snapshot.getMcpPluginStatus().get(pluginId),
                                "启用该 MCP 插件或调整路由 tool_scope", "route"));
                    }
                }
            }

            for (String action : scope.getActionToolMap().keySet()) {
                if (!actionEnum.isEmpty() && !actionEnum.contains(action)) {
                    issues.add(issue(SEVERITY_WARN, "ROUTE_ACTION_MAPPING_MISMATCH", code, "动作映射与参数枚举不一致",
                            "路由「" + code + "」actionToolMap 的键「" + action + "」不在 param_schema.action.enum 中",
                            "核对动作枚举与 actionToolMap", "route"));
                }
            }

            if (StringUtils.isNotBlank(route.getRequiredPermission()) && allPermissions != null && !allPermissions.isEmpty()) {
                boolean found = false;
                for (String part : route.getRequiredPermission().split("[,|]")) {
                    String permission = StringUtils.trimToNull(part);
                    if (permission != null && allPermissions.contains(permission)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    issues.add(issue(SEVERITY_WARN, "ROUTE_PERMISSION_NOT_FOUND", code, "路由权限码在权限目录中找不到",
                            "路由「" + code + "」的 required_permission「" + route.getRequiredPermission() + "」未匹配任何菜单或权限码",
                            "核对权限码/菜单 URL，否则所有用户都会被判无权限", "route"));
                }
            }

            Map<String, Object> thresholds = RouteRegistry.parseThresholds(route.getThresholds());
            if (!thresholds.isEmpty()) {
                issues.add(issue(SEVERITY_INFO, "ROUTE_THRESHOLD_OVERRIDE", code, "配置了路由级阈值覆盖",
                        "路由「" + code + "」使用了路由级 thresholds 覆盖全局阈值", "确认覆盖值符合预期", "route"));
            }
            if (StringUtils.isNotBlank(route.getDecisionPrompt()) || StringUtils.isNotBlank(route.getLlmPrompt())) {
                issues.add(issue(SEVERITY_INFO, "ROUTE_PROMPT_OVERRIDE", code, "配置了路由级提示词覆盖",
                        "路由「" + code + "」配置了 decision_prompt 或 llm_prompt 覆盖，全局提示词对该路由不生效",
                        "确认覆盖内容符合预期", "route"));
            }
        }
    }

    private void checkRules(List<Map<String, Object>> issues, List<AgentRouteRule> rules, Map<String, AgentRoute> routeByCode) {
        for (AgentRouteRule rule : rules) {
            if (rule == null) {
                continue;
            }
            String routeCode = rule.getRouteCode();
            if (StringUtils.isBlank(routeCode) || !routeByCode.containsKey(routeCode)) {
                issues.add(issue(SEVERITY_ERROR, "RULE_ROUTE_MISSING", routeCode, "规则引用的路由不存在",
                        "规则「" + rule.getId() + "」引用的路由「" + routeCode + "」不存在",
                        "修正该规则的 route_code 或删除规则", "rule"));
            }
            String matchType = StringUtils.defaultIfBlank(rule.getMatchType(), RouteConstants.MATCH_EXACT);
            if (RouteConstants.MATCH_REGEX.equalsIgnoreCase(matchType)
                    || RouteConstants.MATCH_EVENT.equalsIgnoreCase(matchType)) {
                if (RuleRouteLayer.compileSafely(rule.getPattern()) == null) {
                    issues.add(issue(SEVERITY_ERROR, "RULE_REGEX_INVALID", routeCode, "规则表达式非法",
                            "规则「" + rule.getId() + "」的 pattern 无法编译或存在嵌套量词风险",
                            "到规则管理修正正则表达式（长度不超过 1000，避免嵌套量词）", "rule"));
                }
            }
        }
    }

    private void checkGuideItems(List<Map<String, Object>> issues, List<AgentGuideItem> guideItems,
                                 Map<String, AgentRoute> routeByCode,
                                 CapabilityInventoryService.InventorySnapshot snapshot) {
        for (AgentGuideItem item : guideItems) {
            if (item == null) {
                continue;
            }
            String routeCode = StringUtils.trimToNull(item.getRouteCode());
            if (routeCode == null) {
                continue;
            }
            AgentRoute route = routeByCode.get(routeCode);
            if (route == null) {
                issues.add(issue(SEVERITY_WARN, "GUIDE_ROUTE_MISSING", routeCode, "导航项引用的路由不存在",
                        "导航项「" + item.getTitle() + "」(" + item.getId() + ") 引用的路由「" + routeCode + "」不存在",
                        "到「全局配置 → 导航配置」修正或停用该导航项", "guide"));
                continue;
            }
            if (!RouteConfigUtils.isEnable(route.getStatus())) {
                issues.add(issue(SEVERITY_WARN, "GUIDE_ROUTE_DISABLED", routeCode, "导航项引用的路由已停用",
                        "导航项「" + item.getTitle() + "」引用的路由「" + routeCode + "」当前已停用，前端导航会被过滤",
                        "启用路由或调整导航项", "guide"));
            }
            if (StringUtils.isBlank(item.getRouteArgs())) {
                continue;
            }
            JSONObject argsObj = RouteConfigUtils.tryParseObject(item.getRouteArgs());
            if (argsObj == null) {
                issues.add(issue(SEVERITY_WARN, "GUIDE_ARGS_INVALID", routeCode, "导航项结构化参数不是合法 JSON",
                        "导航项「" + item.getTitle() + "」的 route_args 不是合法 JSON 对象",
                        "到「全局配置 → 导航配置」修正，运行时非法会降级为仅发送 prompt", "guide"));
                continue;
            }
            List<RouteParamSpec> specs = RouteRegistry.parseParamSchema(route.getParamSchema());
            for (RouteParamSpec spec : specs) {
                if (spec == null || !spec.isRequired()) {
                    continue;
                }
                Object value = argsObj.get(spec.getName());
                boolean provided = value != null && StringUtils.isNotBlank(value.toString());
                boolean canAutoFill = StringUtils.isNotBlank(spec.getDefaultFrom())
                        || StringUtils.isNotBlank(spec.getFromContext()) || spec.getDefaultValue() != null;
                if (!provided && !canAutoFill) {
                    issues.add(issue(SEVERITY_WARN, "GUIDE_ARGS_MISSING_REQUIRED", routeCode, "导航项缺少路由必填参数",
                            "导航项「" + item.getTitle() + "」route_args 缺少路由「" + routeCode + "」的必填参数「" + spec.getName() + "」",
                            "补齐 route_args，或运行时将因缺参进入澄清/降级", "guide"));
                }
            }
        }
    }

    private void checkUnreferencedCapabilities(List<Map<String, Object>> issues,
                                               CapabilityInventoryService.InventorySnapshot snapshot) {
        for (Map<String, Object> item : snapshot.getItems()) {
            if (!Boolean.TRUE.equals(item.get("unreferenced"))) {
                continue;
            }
            String type = String.valueOf(item.get("type"));
            if (!CapabilityInventoryService.TYPE_JAVA_TOOL.equals(type)
                    && !CapabilityInventoryService.TYPE_MCP_TOOL.equals(type)
                    && !CapabilityInventoryService.TYPE_WORKFLOW.equals(type)) {
                continue;
            }
            issues.add(issue(SEVERITY_INFO, "CAPABILITY_UNREFERENCED", null, "能力未接入路由",
                    "能力「" + item.get("name") + "」（" + item.get("typeLabel") + "）未被任何路由引用",
                    "如需开放给智能体，可新建路由或配置到路由 tool_scope", "capability"));
        }
    }

    private static Map<String, Object> issue(String severity, String code, String routeCode, String title,
                                             String message, String suggestion, String target) {
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("severity", severity);
        issue.put("code", code);
        issue.put("routeCode", routeCode);
        issue.put("title", title);
        issue.put("message", message);
        issue.put("suggestion", suggestion);
        issue.put("target", target);
        return issue;
    }

    private static int severityWeight(String severity) {
        if (SEVERITY_ERROR.equals(severity)) {
            return 0;
        }
        if (SEVERITY_WARN.equals(severity)) {
            return 1;
        }
        return 2;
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
            log.warn("[AgentRouterAdmin]健康检查读取路由失败: {}", e.getMessage());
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
            log.warn("[AgentRouterAdmin]健康检查读取规则失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<AgentGuideItem> loadGuideItems() {
        if (guideItemMapper == null) {
            return new ArrayList<>();
        }
        try {
            List<AgentGuideItem> items = guideItemMapper.selectList(new LambdaQueryWrapper<AgentGuideItem>()
                    .orderByAsc(AgentGuideItem::getGroupSort).orderByAsc(AgentGuideItem::getGroupCode)
                    .orderByAsc(AgentGuideItem::getSortNo).orderByAsc(AgentGuideItem::getId));
            return items == null ? new ArrayList<>() : items;
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]健康检查读取导航项失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }
}
