package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.entity.AgentRouteConfig;
import org.jeecg.modules.airag.router.mapper.AgentRouteConfigMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 路由全局配置元数据与校验：分组、控件类型、范围、联动校验。
 * 配置值来自 ai_agent_route_config；展示元数据在服务端维护，前端按元数据动态渲染，不写死键名。
 */
@Slf4j
@Service
public class RouteConfigSchemaService {

    private static final int CONFIG_VALUE_MAX_LENGTH = 2000;

    @Data
    public static class FieldDef {
        private String key;
        private String group;
        private String groupTitle;
        private String label;
        private String type;
        private Double min;
        private Double max;
        private List<String> options;
        private String description;
    }

    @Data
    public static class ValidationResult {
        private List<String> errors = new ArrayList<>();
        private List<String> warnings = new ArrayList<>();

        public boolean hasErrors() {
            return errors != null && !errors.isEmpty();
        }
    }

    private static final List<String> GROUP_ORDER = Arrays.asList(
            "semantic", "decision", "llm", "clarify", "context", "guide", "other");

    private static final Map<String, String> GROUP_TITLES = new LinkedHashMap<>();

    private static final Map<String, FieldDef> FIELDS = new LinkedHashMap<>();

    static {
        GROUP_TITLES.put("semantic", "语义层");
        GROUP_TITLES.put("decision", "决策层");
        GROUP_TITLES.put("llm", "LLM 路由层");
        GROUP_TITLES.put("clarify", "澄清与挂起");
        GROUP_TITLES.put("context", "上下文与兜底");
        GROUP_TITLES.put("guide", "新建对话导航");
        GROUP_TITLES.put("other", "其他配置");

        field("semantic", "semantic_high_threshold", "语义高分阈值", "number", 0d, 1d, null, "top1 ≥ 该值且分差达标时语义层直接命中");
        field("semantic", "semantic_mid_threshold", "语义中分阈值", "number", 0d, 1d, null, "top1 ≥ 该值进入决策层候选");
        field("semantic", "semantic_margin_threshold", "语义最小分差", "number", 0d, 1d, null, "top1 与 top2 的最小差值");
        field("semantic", "semantic_min_candidates", "决策层最少候选数", "int", 0d, 20d, null, "进入决策层的最少候选数");
        field("semantic", "semantic_max_candidates", "决策层最多候选数", "int", 1d, 20d, null, "进入决策层的最大候选数");
        field("semantic", "semantic_aggregate", "相似度聚合方式", "enum", null, null, Arrays.asList("max", "top2_mean"), "路由内多条示例的得分聚合方式");
        field("semantic", "semantic_direct_enabled", "语义高分直接命中", "boolean", null, null, null, "关闭时语义层只产出候选，不直接路由");
        field("semantic", "semantic_shadow_only", "语义影子模式", "boolean", null, null, null, "开启时只记录候选不直接命中，用于观察准确率");

        field("decision", "decision_threshold", "决策层置信阈值", "number", 0d, 1d, null, "决策模型选项置信度低于该值时降级 LLM 路由层");
        field("decision", "decision_max_options", "决策层最多选项数", "int", 1d, 20d, null, "决策层最多给模型的候选数量");

        field("llm", "llm_threshold", "LLM 路由置信阈值", "number", 0d, 1d, null, "LLM 路由输出置信度低于该值时进入澄清");
        field("llm", "llm_max_retries", "LLM 输出非法重试次数", "int", 0d, 3d, null, "LLM 路由 JSON 非法时的最大重试次数");

        field("clarify", "pending_ttl_seconds", "pendingRoute 过期时间（秒）", "int", 1d, 86400d, null, "澄清挂起路由在会话中的存活时间");
        field("clarify", "max_clarify_options", "澄清最多选项数", "int", 1d, 10d, null, "澄清消息最多给出的可点选项数");
        field("clarify", "clarify_fill_max_chars", "缺参补参最大长度", "int", 1d, 500d, null, "缺参澄清后用户直接输入补参的最大字符数");
        field("clarify", "clarify_receipt_prefix", "澄清回执前缀", "string", null, null, null, "前端点击澄清选项后发送的回执前缀");
        field("clarify", "clarify_default_question", "默认澄清问题", "string", null, null, null, "未提供澄清问题时的默认文案");
        field("clarify", "clarify_missing_arg_template", "缺参澄清模板", "text", null, null, null, "支持 {param}、{description} 占位符");
        field("clarify", "clarify_no_permission_template", "无权限提示模板", "text", null, null, null, "支持 {route} 占位符");
        field("clarify", "route_tool_unavailable_template", "工具不可用提示模板", "text", null, null, null, "支持 {route} 占位符");
        field("clarify", "semantic_reason_template", "语义命中原因模板", "text", null, null, null, "支持 {name}、{score} 占位符");
        field("clarify", "llm_retry_template", "LLM 重试提示模板", "text", null, null, null, "支持 {error} 占位符");

        field("context", "fallback_all_tools", "兜底暴露全部工具", "boolean", null, null, null, "路由未命中/LLM_CHAT 时是否仍向模型暴露全部工具");
        field("context", "recent_turns_limit", "上下文最近对话条数", "int", 0d, 50d, null, "路由上下文携带的最近对话条数");
        field("context", "route_log_message_max_chars", "路由日志消息最大长度", "int", 1d, 10000d, null, "路由日志中保留的用户消息最大字符数");
        field("context", "route_args_system_template", "路由参数上下文模板", "text", null, null, null, "执行目标时携带已解析参数的上下文模板");

        field("guide", "agent_guide_enabled", "新建对话导航开关", "boolean", null, null, null, "关闭后通用智能体新建对话不展示导航");
        field("guide", "agent_guide_title", "导航标题", "string", null, null, null, "新建对话空状态标题");
        field("guide", "agent_guide_subtitle", "导航副标题", "string", null, null, null, "新建对话空状态副标题");
        field("guide", "agent_guide_tips", "新手提示列表", "jsonArray", null, null, null, "JSON 字符串数组，前端逐条展示");
    }

    @Autowired(required = false)
    private AgentRouteConfigMapper configMapper;

    private static void field(String group, String key, String label, String type, Double min, Double max,
                              List<String> options, String description) {
        FieldDef def = new FieldDef();
        def.setKey(key);
        def.setGroup(group);
        def.setGroupTitle(GROUP_TITLES.get(group));
        def.setLabel(label);
        def.setType(type);
        def.setMin(min);
        def.setMax(max);
        def.setOptions(options);
        def.setDescription(description);
        FIELDS.put(key, def);
    }

    /**
     * 返回按分组组织的全局配置（当前值 + 展示元数据）。
     */
    public List<Map<String, Object>> configGroups() {
        Map<String, AgentRouteConfig> dbValues = loadConfigs();
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (FieldDef def : FIELDS.values()) {
            AgentRouteConfig row = dbValues.get(def.getKey());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("configKey", def.getKey());
            item.put("label", def.getLabel());
            item.put("configValue", row == null || row.getConfigValue() == null ? "" : row.getConfigValue());
            item.put("description", row != null && StringUtils.isNotBlank(row.getDescription())
                    ? row.getDescription() : def.getDescription());
            item.put("type", def.getType());
            item.put("min", def.getMin());
            item.put("max", def.getMax());
            item.put("options", def.getOptions());
            item.put("updateTime", row == null ? null : row.getUpdateTime());
            item.put("updateBy", row == null ? null : row.getUpdateBy());
            grouped.computeIfAbsent(def.getGroup(), k -> new ArrayList<>()).add(item);
        }
        // 数据库中存在但元数据未定义的键，归入「其他配置」，避免丢失
        for (AgentRouteConfig row : dbValues.values()) {
            if (row == null || StringUtils.isBlank(row.getConfigKey()) || FIELDS.containsKey(row.getConfigKey())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("configKey", row.getConfigKey());
            item.put("label", row.getConfigKey());
            item.put("configValue", row.getConfigValue());
            item.put("description", row.getDescription());
            item.put("type", "string");
            item.put("min", null);
            item.put("max", null);
            item.put("options", null);
            item.put("updateTime", row.getUpdateTime());
            item.put("updateBy", row.getUpdateBy());
            grouped.computeIfAbsent("other", k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        for (String groupKey : GROUP_ORDER) {
            List<Map<String, Object>> items = grouped.get(groupKey);
            if (items == null || items.isEmpty()) {
                continue;
            }
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("key", groupKey);
            group.put("title", GROUP_TITLES.getOrDefault(groupKey, groupKey));
            group.put("items", items);
            groups.add(group);
        }
        return groups;
    }

    public ValidationResult validateAll(Map<String, String> values) {
        return validateUpdates(values, null);
    }

    /**
     * 校验一批配置更新：单个字段类型/范围校验 + 合并现有值后的联动校验。
     *
     * @param currentValues 当前数据库中的全部配置
     * @param updates       本次要保存的配置（key → value）
     */
    public ValidationResult validateUpdates(Map<String, String> currentValues, Map<String, String> updates) {
        ValidationResult result = new ValidationResult();
        Map<String, String> merged = new LinkedHashMap<>();
        if (currentValues != null) {
            merged.putAll(currentValues);
        }
        if (updates != null) {
            for (Map.Entry<String, String> entry : updates.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                FieldDef def = FIELDS.get(key);
                if (def == null) {
                    // 允许已有未知配置项被编辑，但禁止新增未知键
                    if (!merged.containsKey(key)) {
                        result.getErrors().add("未知配置项：" + key);
                        continue;
                    }
                }
                if (value != null && value.length() > CONFIG_VALUE_MAX_LENGTH) {
                    result.getErrors().add("配置项「" + (def == null ? key : def.getLabel()) + "」长度不能超过 "
                            + CONFIG_VALUE_MAX_LENGTH + " 字符");
                    continue;
                }
                if (def != null) {
                    validateField(def, value, result);
                }
                merged.put(key, value);
            }
        }
        validateCrossFields(merged, result);
        return result;
    }

    private void validateField(FieldDef def, String value, ValidationResult result) {
        if (value == null) {
            return;
        }
        String trimmed = value.trim();
        switch (def.getType()) {
            case "boolean": {
                if (!"true".equalsIgnoreCase(trimmed) && !"false".equalsIgnoreCase(trimmed)) {
                    result.getErrors().add("「" + def.getLabel() + "」必须为 true 或 false");
                }
                break;
            }
            case "number": {
                double number;
                try {
                    number = Double.parseDouble(trimmed);
                } catch (Exception e) {
                    result.getErrors().add("「" + def.getLabel() + "」必须为数字");
                    break;
                }
                if ((def.getMin() != null && number < def.getMin()) || (def.getMax() != null && number > def.getMax())) {
                    result.getErrors().add("「" + def.getLabel() + "」超出范围 " + formatRange(def));
                }
                break;
            }
            case "int": {
                int number;
                try {
                    number = Integer.parseInt(trimmed);
                } catch (Exception e) {
                    result.getErrors().add("「" + def.getLabel() + "」必须为整数");
                    break;
                }
                if ((def.getMin() != null && number < def.getMin()) || (def.getMax() != null && number > def.getMax())) {
                    result.getErrors().add("「" + def.getLabel() + "」超出范围 " + formatRange(def));
                }
                break;
            }
            case "enum": {
                if (def.getOptions() != null && !def.getOptions().contains(trimmed)) {
                    result.getErrors().add("「" + def.getLabel() + "」只能取 " + def.getOptions());
                }
                break;
            }
            case "jsonArray": {
                try {
                    JSONArray arr = JSON.parseArray(trimmed);
                    if (arr == null) {
                        result.getErrors().add("「" + def.getLabel() + "」必须为 JSON 数组");
                    } else {
                        for (Object item : arr) {
                            if (item == null || StringUtils.isBlank(item.toString())) {
                                result.getErrors().add("「" + def.getLabel() + "」不能包含空元素");
                                break;
                            }
                        }
                    }
                } catch (Exception e) {
                    result.getErrors().add("「" + def.getLabel() + "」必须为合法的 JSON 字符串数组");
                }
                break;
            }
            default:
                break;
        }
    }

    private void validateCrossFields(Map<String, String> merged, ValidationResult result) {
        Double high = parseDouble(merged.get("semantic_high_threshold"));
        Double mid = parseDouble(merged.get("semantic_mid_threshold"));
        Double margin = parseDouble(merged.get("semantic_margin_threshold"));
        if (high != null && mid != null && high <= mid) {
            result.getErrors().add("语义高分阈值（semantic_high_threshold）必须大于语义中分阈值（semantic_mid_threshold）");
        }
        if (high != null && margin != null && high + margin > 1.0 + 1e-9) {
            result.getWarnings().add("语义高分阈值 + 最小分差大于 1，语义层可能无法满足直接命中条件");
        }
        Integer minCandidates = parseInt(merged.get("semantic_min_candidates"));
        Integer maxCandidates = parseInt(merged.get("semantic_max_candidates"));
        if (minCandidates != null && maxCandidates != null && minCandidates > maxCandidates) {
            result.getErrors().add("决策层最少候选数（semantic_min_candidates）不能大于最多候选数（semantic_max_candidates）");
        }
        boolean direct = "true".equalsIgnoreCase(StringUtils.trimToEmpty(merged.get("semantic_direct_enabled")));
        boolean shadow = "true".equalsIgnoreCase(StringUtils.trimToEmpty(merged.get("semantic_shadow_only")));
        if (direct && shadow) {
            result.getWarnings().add("语义影子模式已开启，semantic_direct_enabled 实际不会生效（只记录候选不直接命中）");
        }
    }

    private static Double parseDouble(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer parseInt(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatRange(FieldDef def) {
        if (def.getMin() != null && def.getMax() != null) {
            return "[" + formatNumber(def.getMin()) + ", " + formatNumber(def.getMax()) + "]";
        }
        if (def.getMin() != null) {
            return "≥ " + formatNumber(def.getMin());
        }
        return "≤ " + formatNumber(def.getMax());
    }

    private static String formatNumber(Double value) {
        if (value == null) {
            return "";
        }
        if (Math.floor(value) == value) {
            return String.valueOf(value.longValue());
        }
        return String.valueOf(value);
    }

    public String labelOf(String key) {
        FieldDef def = FIELDS.get(key);
        return def == null ? key : def.getLabel();
    }

    public boolean isKnown(String key) {
        return FIELDS.containsKey(key);
    }

    public Map<String, String> loadConfigValues() {
        Map<String, AgentRouteConfig> rows = loadConfigs();
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, AgentRouteConfig> entry : rows.entrySet()) {
            out.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().getConfigValue());
        }
        return out;
    }

    private Map<String, AgentRouteConfig> loadConfigs() {
        Map<String, AgentRouteConfig> out = new LinkedHashMap<>();
        if (configMapper == null) {
            return out;
        }
        try {
            List<AgentRouteConfig> rows = configMapper.selectList(null);
            if (rows != null) {
                for (AgentRouteConfig row : rows) {
                    if (row != null && StringUtils.isNotBlank(row.getConfigKey())) {
                        out.put(row.getConfigKey(), row);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取全局配置失败: {}", e.getMessage());
        }
        return out;
    }
}
