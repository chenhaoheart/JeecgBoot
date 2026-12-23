package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.llm.entity.AiragMcp;
import org.jeecg.modules.airag.llm.mapper.AiragMcpMapper;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteConfig;
import org.jeecg.modules.airag.router.entity.AgentRouteEmbedding;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteConfigMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteEmbeddingMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 路由运营台核心服务：路由目录 / 规则 / 全局配置 / 导航项维护、总览与表单元数据。
 * 所有校验在写入前完成；配置表修改即时生效（RouteRegistry 每次路由实时查库）。
 */
@Slf4j
@Service
public class AgentRouteAdminService {

    private static final Set<String> TARGET_TYPES = new LinkedHashSet<>(Arrays.asList(
            RouteConstants.TARGET_TOOL, RouteConstants.TARGET_MCP_TOOL, RouteConstants.TARGET_SUB_AGENT,
            RouteConstants.TARGET_WORKFLOW, RouteConstants.TARGET_LLM_CHAT));
    private static final Set<String> MATCH_TYPES = new LinkedHashSet<>(Arrays.asList(
            RouteConstants.MATCH_EXACT, RouteConstants.MATCH_PREFIX, RouteConstants.MATCH_REGEX, RouteConstants.MATCH_EVENT));
    private static final Set<String> PROMPT_APP_IDS = new LinkedHashSet<>(Arrays.asList(
            "2099990000000000103", "2099990000000000107", "2099990000000000108", "2099990000000000109"));
    private static final Pattern ROUTE_CODE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,63}$");

    @Autowired(required = false)
    private AgentRouteMapper routeMapper;
    @Autowired(required = false)
    private AgentRouteRuleMapper ruleMapper;
    @Autowired(required = false)
    private AgentRouteConfigMapper configMapper;
    @Autowired(required = false)
    private AgentRouteEmbeddingMapper embeddingMapper;
    @Autowired(required = false)
    private AgentGuideItemMapper guideItemMapper;
    @Autowired(required = false)
    private AiragAppMapper airagAppMapper;
    @Autowired(required = false)
    private AiragMcpMapper mcpMapper;
    @Autowired(required = false)
    private AgentRouterProperties properties;
    @Autowired(required = false)
    private RouteRegistry routeRegistry;
    @Autowired(required = false)
    private RuleRouteLayer ruleRouteLayer;
    @Autowired(required = false)
    private CapabilityInventoryService capabilityInventoryService;
    @Autowired(required = false)
    private RouteHealthCheckService healthCheckService;
    @Autowired(required = false)
    private RouteConfigSchemaService configSchemaService;
    @Autowired(required = false)
    private RouteAdminSupportProvider supportProvider;
    @Autowired(required = false)
    private RouterAdminAuthHelper authHelper;

    // ============================================================ 总览 ============================================================

    public Map<String, Object> overview() {
        List<AgentRoute> routes = loadRoutes();
        List<AgentRouteRule> rules = loadRules();
        List<AgentGuideItem> guideItems = loadGuideItems();
        List<Map<String, Object>> health = healthCheckService == null ? new ArrayList<>() : healthCheckService.check(null);

        int routeEnabled = 0;
        int exampleTotal = 0;
        for (AgentRoute route : routes) {
            if (RouteConfigUtils.isEnable(route.getStatus())) {
                routeEnabled++;
            }
            exampleTotal += RouteConfigUtils.parseExamples(route).size();
        }
        int ruleEnabled = 0;
        for (AgentRouteRule rule : rules) {
            if (RouteConfigUtils.isEnable(rule.getStatus())) {
                ruleEnabled++;
            }
        }
        int guideEnabled = 0;
        for (AgentGuideItem item : guideItems) {
            if (RouteConfigUtils.isEnable(item.getStatus())) {
                guideEnabled++;
            }
        }
        int healthError = 0;
        int healthWarn = 0;
        int healthInfo = 0;
        for (Map<String, Object> issue : health) {
            String severity = String.valueOf(issue.get("severity"));
            if (RouteHealthCheckService.SEVERITY_ERROR.equals(severity)) {
                healthError++;
            } else if (RouteHealthCheckService.SEVERITY_WARN.equals(severity)) {
                healthWarn++;
            } else {
                healthInfo++;
            }
        }
        Map<String, Object> capabilityData = capabilityInventoryService == null
                ? new LinkedHashMap<>() : capabilityInventoryService.inventory(null, null, null, false);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("routeTotal", routes.size());
        stats.put("routeEnabled", routeEnabled);
        stats.put("ruleTotal", rules.size());
        stats.put("ruleEnabled", ruleEnabled);
        stats.put("exampleTotal", exampleTotal);
        stats.put("guideTotal", guideItems.size());
        stats.put("guideEnabled", guideEnabled);
        stats.put("capabilityTotal", capabilityData.getOrDefault("total", 0));
        stats.put("capabilityUnreferenced", capabilityData.getOrDefault("totalUnreferenced", 0));
        stats.put("healthError", healthError);
        stats.put("healthWarn", healthWarn);
        stats.put("healthInfo", healthInfo);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stats", stats);
        out.put("capabilityTypes", capabilityData.get("types"));
        out.put("routeMapping", buildRouteList(routes, rules, guideItems, health, null, null, null));
        out.put("healthIssues", health);
        out.put("runtime", runtimeInfo());
        out.put("promptRecords", promptRecords());
        out.put("generalAgentAppId", "2099990000000000103");
        out.put("generalAgentRouterEnabled", isGeneralAgentRouterEnabled());
        return out;
    }

    private Map<String, Object> runtimeInfo() {
        Map<String, Object> runtime = new LinkedHashMap<>();
        if (properties == null) {
            return runtime;
        }
        runtime.put("enabled", properties.isEnabled());
        runtime.put("decisionPromptId", properties.getDecisionPromptId());
        runtime.put("llmPromptId", properties.getLlmPromptId());
        runtime.put("decisionModelId", properties.getDecisionModelId());
        runtime.put("llmModelId", properties.getLlmModelId());
        runtime.put("embeddingModelId", properties.getEmbeddingModelId());
        runtime.put("decisionTimeoutMs", properties.getDecisionTimeoutMs());
        runtime.put("llmTimeoutMs", properties.getLlmTimeoutMs());
        runtime.put("embeddingTimeoutMs", properties.getEmbeddingTimeoutMs());
        runtime.put("decisionTemperature", properties.getDecisionTemperature());
        runtime.put("llmTemperature", properties.getLlmTemperature());
        runtime.put("embeddingCacheTtlSeconds", properties.getEmbeddingCacheTtlSeconds());
        return runtime;
    }

    private List<Map<String, Object>> promptRecords() {
        List<Map<String, Object>> out = new ArrayList<>();
        if (airagAppMapper == null) {
            return out;
        }
        for (String id : PROMPT_APP_IDS) {
            try {
                AiragApp app = airagAppMapper.getByIdIgnoreTenant(id);
                if (app == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", app.getId());
                row.put("name", app.getName());
                row.put("descr", app.getDescr());
                row.put("updateTime", app.getUpdateTime());
                row.put("updateBy", app.getUpdateBy());
                out.add(row);
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]读取提示词记录失败 id={}: {}", id, e.getMessage());
            }
        }
        return out;
    }

    private boolean isGeneralAgentRouterEnabled() {
        if (airagAppMapper == null) {
            return false;
        }
        try {
            AiragApp app = airagAppMapper.getByIdIgnoreTenant("2099990000000000103");
            if (app == null || StringUtils.isBlank(app.getMetadata())) {
                return false;
            }
            JSONObject metadata = RouteConfigUtils.tryParseObject(app.getMetadata());
            return metadata != null && "1".equals(metadata.getString("agentRouter"));
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取通用智能体路由开关失败: {}", e.getMessage());
            return false;
        }
    }

    // ============================================================ 路由目录 ============================================================

    public List<Map<String, Object>> listRoutes(String keyword, String targetType, String status) {
        List<AgentRoute> routes = loadRoutes();
        List<AgentRouteRule> rules = loadRules();
        List<AgentGuideItem> guideItems = loadGuideItems();
        List<Map<String, Object>> health = healthCheckService == null ? new ArrayList<>() : healthCheckService.check(null);
        return buildRouteList(routes, rules, guideItems, health, keyword, targetType, status);
    }

    private List<Map<String, Object>> buildRouteList(List<AgentRoute> routes, List<AgentRouteRule> rules,
                                                     List<AgentGuideItem> guideItems, List<Map<String, Object>> health,
                                                     String keyword, String targetType, String status) {
        Map<String, Integer> ruleCounts = new LinkedHashMap<>();
        for (AgentRouteRule rule : rules) {
            if (rule != null && StringUtils.isNotBlank(rule.getRouteCode())) {
                ruleCounts.merge(rule.getRouteCode(), 1, Integer::sum);
            }
        }
        Map<String, Integer> guideCounts = new LinkedHashMap<>();
        for (AgentGuideItem item : guideItems) {
            if (item != null && StringUtils.isNotBlank(item.getRouteCode())) {
                guideCounts.merge(item.getRouteCode(), 1, Integer::sum);
            }
        }
        Map<String, String> healthLevels = new LinkedHashMap<>();
        Map<String, Integer> healthCounts = new LinkedHashMap<>();
        for (Map<String, Object> issue : health) {
            Object routeCode = issue.get("routeCode");
            if (routeCode == null) {
                continue;
            }
            String code = String.valueOf(routeCode);
            healthCounts.merge(code, 1, Integer::sum);
            String severity = String.valueOf(issue.get("severity"));
            String current = healthLevels.get(code);
            if (current == null || severityWeight(severity) < severityWeight(current)) {
                healthLevels.put(code, severity);
            }
        }
        String keywordLower = StringUtils.trimToEmpty(keyword).toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentRoute route : routes) {
            if (route == null || StringUtils.isBlank(route.getCode())) {
                continue;
            }
            if (StringUtils.isNotBlank(targetType) && !targetType.equalsIgnoreCase(route.getTargetType())) {
                continue;
            }
            if (StringUtils.isNotBlank(status) && !status.equalsIgnoreCase(route.getStatus())) {
                continue;
            }
            if (!keywordLower.isEmpty()) {
                String haystack = (StringUtils.defaultString(route.getCode()) + " "
                        + StringUtils.defaultString(route.getName()) + " "
                        + StringUtils.defaultString(route.getDescription()) + " "
                        + StringUtils.defaultString(route.getWhenToUse())).toLowerCase(Locale.ROOT);
                if (!haystack.contains(keywordLower)) {
                    continue;
                }
            }
            JSONObject obj = routeToJson(route);
            obj.put("exampleCount", RouteConfigUtils.parseExamples(route).size());
            obj.put("ruleCount", ruleCounts.getOrDefault(route.getCode(), 0));
            obj.put("guideCount", guideCounts.getOrDefault(route.getCode(), 0));
            obj.put("healthLevel", healthLevels.getOrDefault(route.getCode(), "OK"));
            obj.put("healthCount", healthCounts.getOrDefault(route.getCode(), 0));
            out.add(obj);
        }
        return out;
    }

    public Map<String, Object> routeDetail(String id) {
        AgentRoute route = requireRoute(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("route", routeToJson(route));
        out.put("examples", RouteConfigUtils.parseExamples(route));
        out.put("params", RouteRegistry.parseParamSchema(route.getParamSchema()));
        out.put("thresholds", RouteRegistry.parseThresholds(route.getThresholds()));
        out.put("toolScope", RouteConfigUtils.scopeOf(route));
        List<AgentRouteRule> rules = new ArrayList<>();
        for (AgentRouteRule rule : loadRules()) {
            if (rule != null && route.getCode().equals(rule.getRouteCode())) {
                rules.add(rule);
            }
        }
        out.put("rules", rules);
        List<AgentGuideItem> refs = new ArrayList<>();
        for (AgentGuideItem item : loadGuideItems()) {
            if (item != null && route.getCode().equals(StringUtils.trimToNull(item.getRouteCode()))) {
                refs.add(item);
            }
        }
        out.put("guideItems", refs);
        out.put("health", healthCheckService == null ? new ArrayList<>() : healthCheckService.check(route.getCode()));
        return out;
    }

    public Map<String, Object> saveRoute(AgentRoute input) {
        if (input == null) {
            throw new IllegalArgumentException("路由参数不能为空");
        }
        requireMapper(routeMapper, "路由配置");
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean isNew = StringUtils.isBlank(input.getId());
        AgentRoute existing = null;
        if (!isNew) {
            existing = routeMapper.selectById(input.getId());
            if (existing == null) {
                throw new IllegalArgumentException("路由不存在：" + input.getId());
            }
            if (StringUtils.isNotBlank(input.getCode()) && !existing.getCode().equals(input.getCode().trim())) {
                errors.add("路由编码创建后不可修改");
            }
            input.setCode(existing.getCode());
            if (StringUtils.isBlank(input.getStatus())) {
                input.setStatus(existing.getStatus());
            }
            if (input.getSortNo() == null) {
                input.setSortNo(existing.getSortNo());
            }
            input.setCreateBy(existing.getCreateBy());
            input.setCreateTime(existing.getCreateTime());
        }
        String code = StringUtils.trimToNull(input.getCode());
        if (code == null) {
            errors.add("路由编码不能为空");
        } else if (!ROUTE_CODE_PATTERN.matcher(code).matches()) {
            errors.add("路由编码需以小写字母开头，仅含小写字母/数字/下划线，长度 2-64");
        }
        input.setCode(code);
        input.setName(StringUtils.trimToNull(input.getName()));
        if (input.getName() == null) {
            errors.add("路由名称不能为空");
        }
        String targetType = StringUtils.trimToEmpty(input.getTargetType()).toUpperCase(Locale.ROOT);
        if (StringUtils.isBlank(targetType) || !TARGET_TYPES.contains(targetType)) {
            errors.add("目标类型只能是 " + TARGET_TYPES);
        }
        input.setTargetType(targetType);
        input.setTargetId(StringUtils.trimToNull(input.getTargetId()));
        if (input.getTargetId() == null) {
            errors.add("目标 id 不能为空");
        }
        String status = StringUtils.trimToEmpty(input.getStatus()).toLowerCase(Locale.ROOT);
        if (StringUtils.isBlank(status)) {
            status = RouteConstants.STATUS_ENABLE;
        }
        if (!RouteConstants.STATUS_ENABLE.equals(status) && !"disable".equals(status)) {
            errors.add("状态只能是 enable 或 disable");
        }
        input.setStatus(status);
        if (input.getSortNo() == null) {
            input.setSortNo(0);
        }
        input.setDescription(StringUtils.trimToNull(input.getDescription()));
        input.setWhenToUse(StringUtils.trimToNull(input.getWhenToUse()));
        input.setRequiredPermission(StringUtils.trimToNull(input.getRequiredPermission()));
        input.setExecutionPrompt(StringUtils.trimToNull(input.getExecutionPrompt()));
        input.setDecisionPrompt(StringUtils.trimToNull(input.getDecisionPrompt()));
        input.setLlmPrompt(StringUtils.trimToNull(input.getLlmPrompt()));

        normalizeExamples(input, errors);
        if (StringUtils.isBlank(input.getParamSchema())) {
            input.setParamSchema("{}");
        } else if (validateJsonObject(input.getParamSchema()) == null) {
            errors.add("参数定义 param_schema 必须是合法的 JSON 对象");
        }
        if (StringUtils.isNotBlank(input.getThresholds()) && validateJsonObject(input.getThresholds()) == null) {
            errors.add("路由级阈值 thresholds 必须是合法的 JSON 对象");
        }
        if (StringUtils.isNotBlank(input.getToolScope()) && validateJsonObject(input.getToolScope()) == null) {
            errors.add("工具收窄 tool_scope 必须是合法的 JSON 对象");
        }

        if (code != null && routeMapper != null) {
            LambdaQueryWrapper<AgentRoute> dupQuery = new LambdaQueryWrapper<AgentRoute>().eq(AgentRoute::getCode, code);
            if (!isNew) {
                dupQuery.ne(AgentRoute::getId, input.getId());
            }
            Long dup = routeMapper.selectCount(dupQuery);
            if (dup != null && dup > 0) {
                errors.add("路由编码已存在：" + code);
            }
        }

        ToolScope scope = StringUtils.isBlank(input.getToolScope()) ? new ToolScope() : ToolScope.parse(input.getToolScope());
        Set<String> actionEnum = RouteConfigUtils.actionEnum(input);
        for (String action : scope.getActionToolMap().keySet()) {
            if (!actionEnum.isEmpty() && !actionEnum.contains(action)) {
                warnings.add("actionToolMap 的动作「" + action + "」不在 param_schema.action 枚举中");
            }
        }
        if (RouteConfigUtils.isEnable(status) && RouteConfigUtils.parseExamples(input).isEmpty()) {
            warnings.add("路由未配置示例问法，语义层将无法命中");
        }
        if (StringUtils.isBlank(input.getDescription()) || StringUtils.isBlank(input.getWhenToUse())) {
            warnings.add("路由缺少 description 或 when_to_use，决策层/LLM 路由层依赖这些说明");
        }
        checkRouteTargets(input, scope, errors);
        checkRequiredPermission(input.getRequiredPermission(), warnings);

        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", errors));
        }
        Date now = new Date();
        String username = currentUsername();
        input.setUpdateBy(username);
        input.setUpdateTime(now);
        if (isNew) {
            if (StringUtils.isBlank(input.getId())) {
                input.setId(UUID.randomUUID().toString().replace("-", ""));
            }
            input.setCreateBy(username);
            input.setCreateTime(now);
            routeMapper.insert(input);
        } else {
            routeMapper.updateById(input);
        }
        refreshInventoryQuietly();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", input.getId());
        out.put("code", input.getCode());
        out.put("warnings", warnings);
        return out;
    }

    private void checkRouteTargets(AgentRoute input, ToolScope scope, List<String> errors) {
        if (capabilityInventoryService == null) {
            return;
        }
        CapabilityInventoryService.InventorySnapshot snapshot = capabilityInventoryService.snapshot(false);
        String targetType = input.getTargetType();
        String targetId = input.getTargetId();
        if (RouteConstants.TARGET_TOOL.equals(targetType) && snapshot.isJavaToolsAvailable()
                && targetId != null && !snapshot.getJavaToolNames().contains(targetId)) {
            errors.add("目标 Java 工具不存在：" + targetId);
        }
        if (RouteConstants.TARGET_MCP_TOOL.equals(targetType) && snapshot.isMcpAvailable()
                && targetId != null && !snapshot.getMcpToolNames().contains(targetId)) {
            errors.add("目标 MCP 工具不存在：" + targetId);
        }
        if (RouteConstants.TARGET_WORKFLOW.equals(targetType) && snapshot.isWorkflowsAvailable()
                && targetId != null && !snapshot.getWorkflowIds().contains(targetId)) {
            errors.add("目标工作流不存在：" + targetId);
        }
        if (snapshot.isJavaToolsAvailable()) {
            for (String tool : scope.getTools()) {
                if (StringUtils.isNotBlank(tool) && !snapshot.getJavaToolNames().contains(tool)) {
                    errors.add("tool_scope 中的 Java 工具不存在：" + tool);
                }
            }
        }
        if (snapshot.isMcpAvailable()) {
            for (String pluginId : scope.getMcpPluginIds()) {
                if (StringUtils.isBlank(pluginId)) {
                    continue;
                }
                if (!snapshot.getMcpPluginStatus().containsKey(pluginId)) {
                    errors.add("tool_scope 中的 MCP 插件不存在：" + pluginId);
                } else if (!"enable".equalsIgnoreCase(snapshot.getMcpPluginStatus().get(pluginId))) {
                    errors.add("tool_scope 中的 MCP 插件已禁用：" + pluginId);
                }
            }
        }
    }

    private void checkRequiredPermission(String requiredPermission, List<String> warnings) {
        if (StringUtils.isBlank(requiredPermission) || supportProvider == null) {
            return;
        }
        Set<String> permissions;
        try {
            permissions = supportProvider.allPermissions();
        } catch (Exception e) {
            return;
        }
        if (permissions == null || permissions.isEmpty()) {
            return;
        }
        for (String part : requiredPermission.split("[,|]")) {
            String permission = StringUtils.trimToNull(part);
            if (permission != null && permissions.contains(permission)) {
                return;
            }
        }
        warnings.add("required_permission 未在菜单/权限码目录中找到，请确认拼写");
    }

    private void normalizeExamples(AgentRoute input, List<String> errors) {
        String raw = input.getExamples();
        if (StringUtils.isBlank(raw)) {
            input.setExamples("[]");
            return;
        }
        JSONArray array;
        try {
            array = JSON.parseArray(raw);
        } catch (Exception e) {
            errors.add("示例问法 examples 必须是 JSON 字符串数组");
            return;
        }
        List<String> normalized = new ArrayList<>();
        if (array != null) {
            for (Object item : array) {
                if (item == null || StringUtils.isBlank(item.toString())) {
                    continue;
                }
                if (!(item instanceof String)) {
                    errors.add("示例问法 examples 必须是 JSON 字符串数组");
                    return;
                }
                String text = item.toString().trim();
                if (!normalized.contains(text)) {
                    normalized.add(text);
                }
            }
        }
        input.setExamples(JSON.toJSONString(normalized));
    }

    public void updateRouteStatus(String id, String status) {
        AgentRoute route = requireRoute(id);
        if (!RouteConstants.STATUS_ENABLE.equalsIgnoreCase(status) && !"disable".equalsIgnoreCase(status)) {
            throw new IllegalArgumentException("状态只能是 enable 或 disable");
        }
        route.setStatus(status.toLowerCase(Locale.ROOT));
        route.setUpdateBy(currentUsername());
        route.setUpdateTime(new Date());
        routeMapper.updateById(route);
        refreshInventoryQuietly();
    }

    public Map<String, Object> deleteRoute(String id) {
        AgentRoute route = requireRoute(id);
        int deletedRules = 0;
        int deletedEmbeddings = 0;
        int guideRefs = 0;
        if (ruleMapper != null) {
            deletedRules = ruleMapper.delete(new LambdaQueryWrapper<AgentRouteRule>()
                    .eq(AgentRouteRule::getRouteCode, route.getCode()));
        }
        if (embeddingMapper != null) {
            try {
                deletedEmbeddings = embeddingMapper.delete(new LambdaQueryWrapper<AgentRouteEmbedding>()
                        .eq(AgentRouteEmbedding::getRouteCode, route.getCode()));
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]清理路由示例向量失败: {}", e.getMessage());
            }
        }
        if (guideItemMapper != null) {
            Long count = guideItemMapper.selectCount(new LambdaQueryWrapper<AgentGuideItem>()
                    .eq(AgentGuideItem::getRouteCode, route.getCode()));
            guideRefs = count == null ? 0 : count.intValue();
        }
        routeMapper.deleteById(id);
        refreshInventoryQuietly();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("code", route.getCode());
        out.put("deletedRules", deletedRules);
        out.put("deletedEmbeddings", deletedEmbeddings);
        out.put("guideItemCount", guideRefs);
        return out;
    }

    // ============================================================ 规则管理 ============================================================

    public List<AgentRouteRule> listRules(String routeCode, String matchType, String status, String keyword) {
        List<AgentRouteRule> all = loadRules();
        List<AgentRouteRule> out = new ArrayList<>();
        String keywordLower = StringUtils.trimToEmpty(keyword).toLowerCase(Locale.ROOT);
        for (AgentRouteRule rule : all) {
            if (rule == null) {
                continue;
            }
            if (StringUtils.isNotBlank(routeCode) && !routeCode.equals(rule.getRouteCode())) {
                continue;
            }
            if (StringUtils.isNotBlank(matchType) && !matchType.equalsIgnoreCase(rule.getMatchType())) {
                continue;
            }
            if (StringUtils.isNotBlank(status) && !status.equalsIgnoreCase(rule.getStatus())) {
                continue;
            }
            if (!keywordLower.isEmpty()
                    && !StringUtils.defaultString(rule.getPattern()).toLowerCase(Locale.ROOT).contains(keywordLower)) {
                continue;
            }
            out.add(rule);
        }
        out.sort((a, b) -> {
            int pa = a.getPriority() == null ? 0 : a.getPriority();
            int pb = b.getPriority() == null ? 0 : b.getPriority();
            if (pa != pb) {
                return Integer.compare(pb, pa);
            }
            return StringUtils.defaultString(a.getRouteCode()).compareTo(StringUtils.defaultString(b.getRouteCode()));
        });
        return out;
    }

    public Map<String, Object> saveRule(AgentRouteRule input) {
        if (input == null) {
            throw new IllegalArgumentException("规则参数不能为空");
        }
        requireMapper(ruleMapper, "路由规则");
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean isNew = StringUtils.isBlank(input.getId());
        AgentRouteRule existing = null;
        if (!isNew) {
            existing = ruleMapper.selectById(input.getId());
            if (existing == null) {
                throw new IllegalArgumentException("规则不存在：" + input.getId());
            }
            input.setCreateBy(existing.getCreateBy());
            input.setCreateTime(existing.getCreateTime());
        }
        String routeCode = StringUtils.trimToNull(input.getRouteCode());
        if (routeCode == null) {
            errors.add("所属路由不能为空");
        } else if (routeMapper != null && routeMapper.selectCount(new LambdaQueryWrapper<AgentRoute>()
                .eq(AgentRoute::getCode, routeCode)) == 0) {
            errors.add("所属路由不存在：" + routeCode);
        }
        input.setRouteCode(routeCode);
        String matchType = StringUtils.trimToEmpty(input.getMatchType()).toLowerCase(Locale.ROOT);
        if (!MATCH_TYPES.contains(matchType)) {
            errors.add("匹配类型只能是 " + MATCH_TYPES);
        }
        input.setMatchType(matchType);
        String pattern = StringUtils.trimToNull(input.getPattern());
        if (pattern == null) {
            errors.add("匹配表达式不能为空");
        } else if (pattern.length() > 1000) {
            errors.add("匹配表达式长度不能超过 1000");
        } else if ((RouteConstants.MATCH_REGEX.equals(matchType) || RouteConstants.MATCH_EVENT.equals(matchType))
                && RuleRouteLayer.compileSafely(pattern) == null) {
            errors.add("正则表达式非法或存在嵌套量词风险");
        }
        input.setPattern(pattern);
        if (StringUtils.isNotBlank(input.getArgExtract()) && validateJsonObject(input.getArgExtract()) == null) {
            errors.add("参数抽取 arg_extract 必须是合法的 JSON 对象");
        }
        if (StringUtils.isNotBlank(input.getContextCondition()) && validateJsonObject(input.getContextCondition()) == null) {
            errors.add("上下文条件 context_condition 必须是合法的 JSON 对象");
        }
        if (input.getPriority() == null) {
            input.setPriority(100);
        }
        String status = StringUtils.trimToEmpty(input.getStatus()).toLowerCase(Locale.ROOT);
        if (StringUtils.isBlank(status)) {
            status = RouteConstants.STATUS_ENABLE;
        }
        if (!RouteConstants.STATUS_ENABLE.equals(status) && !"disable".equals(status)) {
            errors.add("状态只能是 enable 或 disable");
        }
        input.setStatus(status);
        input.setArgExtract(StringUtils.trimToNull(input.getArgExtract()));
        input.setContextCondition(StringUtils.trimToNull(input.getContextCondition()));
        if (routeCode != null && pattern != null) {
            for (AgentRouteRule other : loadRules()) {
                if (other == null || other.getId() == null || other.getId().equals(input.getId())) {
                    continue;
                }
                if (routeCode.equals(other.getRouteCode()) && pattern.equals(other.getPattern())
                        && StringUtils.equalsIgnoreCase(matchType, other.getMatchType())) {
                    warnings.add("同一路由下存在相同匹配类型与表达式的规则，请确认是否需要合并");
                    break;
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", errors));
        }
        Date now = new Date();
        String username = currentUsername();
        input.setUpdateBy(username);
        input.setUpdateTime(now);
        if (isNew) {
            if (StringUtils.isBlank(input.getId())) {
                input.setId(UUID.randomUUID().toString().replace("-", ""));
            }
            input.setCreateBy(username);
            input.setCreateTime(now);
            ruleMapper.insert(input);
        } else {
            ruleMapper.updateById(input);
        }
        refreshInventoryQuietly();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", input.getId());
        out.put("warnings", warnings);
        return out;
    }

    public void updateRuleStatus(String id, String status) {
        requireMapper(ruleMapper, "路由规则");
        AgentRouteRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw new IllegalArgumentException("规则不存在：" + id);
        }
        if (!RouteConstants.STATUS_ENABLE.equalsIgnoreCase(status) && !"disable".equalsIgnoreCase(status)) {
            throw new IllegalArgumentException("状态只能是 enable 或 disable");
        }
        rule.setStatus(status.toLowerCase(Locale.ROOT));
        rule.setUpdateBy(currentUsername());
        rule.setUpdateTime(new Date());
        ruleMapper.updateById(rule);
        refreshInventoryQuietly();
    }

    public void deleteRule(String id) {
        requireMapper(ruleMapper, "路由规则");
        AgentRouteRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw new IllegalArgumentException("规则不存在：" + id);
        }
        ruleMapper.deleteById(id);
        refreshInventoryQuietly();
    }

    public Map<String, Object> testRule(RouteContext ctx) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ruleRouteLayer == null || routeRegistry == null) {
            throw new IllegalStateException("规则层服务不可用");
        }
        if (ctx == null) {
            ctx = new RouteContext();
        }
        RouteSnapshot snapshot = routeRegistry.load();
        RuleRouteLayer.RuleMatch match = ruleRouteLayer.findMatch(snapshot, ctx);
        out.put("matched", match != null);
        out.put("enabledRuleCount", snapshot.getRules() == null ? 0 : snapshot.getRules().size());
        if (match == null) {
            out.put("message", "未命中任何启用的规则（规则层只做确定性匹配）");
            return out;
        }
        out.put("ruleId", match.getRule().getId());
        out.put("routeCode", match.getRoute().getCode());
        out.put("routeName", match.getRoute().getName());
        out.put("matchType", match.getRule().getMatchType());
        out.put("pattern", match.getRule().getPattern());
        out.put("priority", match.getRule().getPriority());
        out.put("args", match.getArgs());
        return out;
    }

    // ============================================================ 全局配置 ============================================================

    public Map<String, Object> configs() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groups", configSchemaService == null ? new ArrayList<>() : configSchemaService.configGroups());
        out.put("runtime", runtimeInfo());
        out.put("promptRecords", promptRecords());
        return out;
    }

    public Map<String, Object> saveConfigs(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("没有需要保存的配置");
        }
        requireMapper(configMapper, "路由全局配置");
        if (configSchemaService == null) {
            throw new IllegalStateException("配置校验服务不可用");
        }
        Map<String, String> current = configSchemaService.loadConfigValues();
        RouteConfigSchemaService.ValidationResult validation = configSchemaService.validateUpdates(current, values);
        if (validation.hasErrors()) {
            throw new IllegalArgumentException(String.join("；", validation.getErrors()));
        }
        String username = currentUsername();
        Date now = new Date();
        int saved = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (StringUtils.isBlank(key)) {
                continue;
            }
            String normalized = value == null ? "" : value.trim();
            AgentRouteConfig existing = configMapper.selectById(key);
            if (existing == null) {
                if (!configSchemaService.isKnown(key)) {
                    continue;
                }
                AgentRouteConfig row = new AgentRouteConfig();
                row.setConfigKey(key);
                row.setConfigValue(normalized);
                row.setDescription(configSchemaService.labelOf(key));
                row.setUpdateBy(username);
                row.setUpdateTime(now);
                configMapper.insert(row);
            } else {
                existing.setConfigValue(normalized);
                existing.setUpdateBy(username);
                existing.setUpdateTime(now);
                configMapper.updateById(existing);
            }
            saved++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", saved);
        out.put("warnings", validation.getWarnings());
        return out;
    }

    // ============================================================ 新建对话导航 ============================================================

    public List<AgentGuideItem> listGuideItems() {
        return loadGuideItems();
    }

    public Map<String, Object> saveGuideItem(AgentGuideItem input) {
        if (input == null) {
            throw new IllegalArgumentException("导航项参数不能为空");
        }
        requireMapper(guideItemMapper, "导航项");
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean isNew = StringUtils.isBlank(input.getId());
        AgentGuideItem existing = null;
        if (!isNew) {
            existing = guideItemMapper.selectById(input.getId());
            if (existing == null) {
                throw new IllegalArgumentException("导航项不存在：" + input.getId());
            }
            input.setCreateBy(existing.getCreateBy());
            input.setCreateTime(existing.getCreateTime());
        }
        input.setGroupCode(StringUtils.trimToNull(input.getGroupCode()));
        input.setGroupTitle(StringUtils.trimToNull(input.getGroupTitle()));
        if (input.getGroupCode() == null) {
            errors.add("分组编码不能为空");
        }
        if (input.getGroupTitle() == null) {
            errors.add("分组标题不能为空");
        }
        input.setTitle(StringUtils.trimToNull(input.getTitle()));
        if (input.getTitle() == null) {
            errors.add("命令标题不能为空");
        }
        input.setPrompt(StringUtils.trimToNull(input.getPrompt()));
        if (input.getPrompt() == null) {
            errors.add("发送文本 prompt 不能为空");
        }
        String routeCode = StringUtils.trimToNull(input.getRouteCode());
        input.setRouteCode(routeCode);
        AgentRoute route = null;
        if (routeCode != null && routeMapper != null) {
            List<AgentRoute> matched = routeMapper.selectList(new LambdaQueryWrapper<AgentRoute>()
                    .eq(AgentRoute::getCode, routeCode));
            route = matched == null || matched.isEmpty() ? null : matched.get(0);
            if (route == null) {
                errors.add("关联路由不存在：" + routeCode);
            } else if (!RouteConfigUtils.isEnable(route.getStatus())) {
                warnings.add("关联路由当前已停用，导航项会被前端过滤");
            }
        }
        String routeArgs = StringUtils.trimToNull(input.getRouteArgs());
        input.setRouteArgs(routeArgs);
        if (routeArgs != null) {
            JSONObject argsObj = validateJsonObject(routeArgs);
            if (argsObj == null) {
                errors.add("route_args 必须是合法的 JSON 对象");
            } else if (route != null) {
                List<org.jeecg.modules.airag.router.model.RouteParamSpec> specs =
                        RouteRegistry.parseParamSchema(route.getParamSchema());
                for (org.jeecg.modules.airag.router.model.RouteParamSpec spec : specs) {
                    if (spec == null || !spec.isRequired()) {
                        continue;
                    }
                    Object value = argsObj.get(spec.getName());
                    boolean provided = value != null && StringUtils.isNotBlank(value.toString());
                    boolean canAutoFill = StringUtils.isNotBlank(spec.getDefaultFrom())
                            || StringUtils.isNotBlank(spec.getFromContext()) || spec.getDefaultValue() != null;
                    if (!provided && !canAutoFill) {
                        warnings.add("route_args 未提供路由必填参数「" + spec.getName() + "」");
                    }
                }
            }
        }
        String status = StringUtils.trimToEmpty(input.getStatus()).toLowerCase(Locale.ROOT);
        if (StringUtils.isBlank(status)) {
            status = RouteConstants.STATUS_ENABLE;
        }
        if (!RouteConstants.STATUS_ENABLE.equals(status) && !"disable".equals(status)) {
            errors.add("状态只能是 enable 或 disable");
        }
        input.setStatus(status);
        if (input.getSortNo() == null) {
            input.setSortNo(0);
        }
        if (input.getGroupSort() == null) {
            input.setGroupSort(0);
        }
        input.setDescription(StringUtils.trimToNull(input.getDescription()));
        input.setGroupDesc(StringUtils.trimToNull(input.getGroupDesc()));
        input.setGroupIcon(StringUtils.trimToNull(input.getGroupIcon()));
        input.setIcon(StringUtils.trimToNull(input.getIcon()));
        input.setRequiredPermission(StringUtils.trimToNull(input.getRequiredPermission()));
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", errors));
        }
        Date now = new Date();
        String username = currentUsername();
        input.setUpdateBy(username);
        input.setUpdateTime(now);
        if (isNew) {
            if (StringUtils.isBlank(input.getId())) {
                input.setId(UUID.randomUUID().toString().replace("-", ""));
            }
            input.setCreateBy(username);
            input.setCreateTime(now);
            guideItemMapper.insert(input);
        } else {
            guideItemMapper.updateById(input);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", input.getId());
        out.put("warnings", warnings);
        return out;
    }

    public void updateGuideItemStatus(String id, String status) {
        requireMapper(guideItemMapper, "导航项");
        AgentGuideItem item = guideItemMapper.selectById(id);
        if (item == null) {
            throw new IllegalArgumentException("导航项不存在：" + id);
        }
        if (!RouteConstants.STATUS_ENABLE.equalsIgnoreCase(status) && !"disable".equalsIgnoreCase(status)) {
            throw new IllegalArgumentException("状态只能是 enable 或 disable");
        }
        item.setStatus(status.toLowerCase(Locale.ROOT));
        item.setUpdateBy(currentUsername());
        item.setUpdateTime(new Date());
        guideItemMapper.updateById(item);
    }

    public void deleteGuideItem(String id) {
        requireMapper(guideItemMapper, "导航项");
        AgentGuideItem item = guideItemMapper.selectById(id);
        if (item == null) {
            throw new IllegalArgumentException("导航项不存在：" + id);
        }
        guideItemMapper.deleteById(id);
    }

    // ============================================================ 表单元数据 ============================================================

    public Map<String, Object> meta() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("targetTypes", optionList(Arrays.asList(
                new String[]{RouteConstants.TARGET_TOOL, "Java 工具"},
                new String[]{RouteConstants.TARGET_MCP_TOOL, "MCP 工具"},
                new String[]{RouteConstants.TARGET_SUB_AGENT, "子智能体"},
                new String[]{RouteConstants.TARGET_WORKFLOW, "工作流"},
                new String[]{RouteConstants.TARGET_LLM_CHAT, "普通对话"})));
        out.put("matchTypes", optionList(Arrays.asList(
                new String[]{RouteConstants.MATCH_EXACT, "exact 精确"},
                new String[]{RouteConstants.MATCH_PREFIX, "prefix 前缀"},
                new String[]{RouteConstants.MATCH_REGEX, "regex 正则"},
                new String[]{RouteConstants.MATCH_EVENT, "event 事件/回执"})));

        List<Map<String, Object>> javaTools = new ArrayList<>();
        List<Map<String, Object>> mcpTools = new ArrayList<>();
        List<Map<String, Object>> workflows = new ArrayList<>();
        if (capabilityInventoryService != null) {
            CapabilityInventoryService.InventorySnapshot snapshot = capabilityInventoryService.snapshot(false);
            for (Map<String, Object> item : snapshot.getItems()) {
                String type = String.valueOf(item.get("type"));
                Map<String, Object> option = new LinkedHashMap<>();
                option.put("name", item.get("name"));
                option.put("description", item.get("description"));
                option.put("source", item.get("source"));
                if (CapabilityInventoryService.TYPE_JAVA_TOOL.equals(type)) {
                    option.put("value", item.get("name"));
                    javaTools.add(option);
                } else if (CapabilityInventoryService.TYPE_MCP_TOOL.equals(type)) {
                    option.put("value", item.get("name"));
                    mcpTools.add(option);
                } else if (CapabilityInventoryService.TYPE_WORKFLOW.equals(type)) {
                    Object metaObj = item.get("meta");
                    String flowId = metaObj instanceof Map<?, ?> map ? String.valueOf(map.get("flowId")) : String.valueOf(item.get("key"));
                    option.put("value", flowId);
                    workflows.add(option);
                }
            }
        }
        out.put("javaTools", javaTools);
        out.put("mcpTools", mcpTools);
        out.put("workflows", workflows);

        List<Map<String, Object>> mcpPlugins = new ArrayList<>();
        if (mcpMapper != null) {
            try {
                List<AiragMcp> mcps = mcpMapper.selectList(null);
                if (mcps != null) {
                    for (AiragMcp mcp : mcps) {
                        if (mcp == null) {
                            continue;
                        }
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", mcp.getId());
                        row.put("name", mcp.getName());
                        row.put("status", mcp.getStatus());
                        row.put("category", mcp.getCategory());
                        mcpPlugins.add(row);
                    }
                }
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]读取 MCP 插件选项失败: {}", e.getMessage());
            }
        }
        out.put("mcpPlugins", mcpPlugins);

        List<String> permissions = new ArrayList<>();
        if (supportProvider != null) {
            try {
                Set<String> all = supportProvider.allPermissions();
                if (all != null) {
                    permissions.addAll(all);
                }
            } catch (Exception e) {
                log.warn("[AgentRouterAdmin]读取权限码选项失败: {}", e.getMessage());
            }
        }
        Collections.sort(permissions);
        out.put("permissions", permissions);

        List<Map<String, Object>> routeOptions = new ArrayList<>();
        for (AgentRoute route : loadRoutes()) {
            if (route == null || StringUtils.isBlank(route.getCode())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", route.getCode());
            row.put("name", route.getName());
            row.put("status", route.getStatus());
            row.put("targetType", route.getTargetType());
            routeOptions.add(row);
        }
        out.put("routes", routeOptions);
        return out;
    }

    private static List<Map<String, Object>> optionList(List<String[]> pairs) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] pair : pairs) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("value", pair[0]);
            row.put("label", pair[1]);
            out.add(row);
        }
        return out;
    }

    // ============================================================ 公共辅助 ============================================================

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
            log.warn("[AgentRouterAdmin]读取导航项失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private AgentRoute requireRoute(String id) {
        requireMapper(routeMapper, "路由配置");
        AgentRoute route = StringUtils.isBlank(id) ? null : routeMapper.selectById(id);
        if (route == null) {
            throw new IllegalArgumentException("路由不存在：" + id);
        }
        return route;
    }

    private static void requireMapper(Object mapper, String label) {
        if (mapper == null) {
            throw new IllegalStateException(label + "数据访问不可用");
        }
    }

    private static JSONObject validateJsonObject(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return JSON.parseObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject routeToJson(AgentRoute route) {
        JSONObject obj = (JSONObject) JSON.toJSON(route);
        return obj == null ? new JSONObject(true) : obj;
    }

    private String currentUsername() {
        return authHelper == null ? null : authHelper.currentUsername();
    }

    private void refreshInventoryQuietly() {
        if (capabilityInventoryService == null) {
            return;
        }
        try {
            capabilityInventoryService.snapshot(true);
        } catch (Exception e) {
            log.debug("[AgentRouterAdmin]刷新能力台账缓存失败: {}", e.getMessage());
        }
    }

    private static int severityWeight(String severity) {
        if (RouteHealthCheckService.SEVERITY_ERROR.equals(severity)) {
            return 0;
        }
        if (RouteHealthCheckService.SEVERITY_WARN.equals(severity)) {
            return 1;
        }
        return 2;
    }
}
