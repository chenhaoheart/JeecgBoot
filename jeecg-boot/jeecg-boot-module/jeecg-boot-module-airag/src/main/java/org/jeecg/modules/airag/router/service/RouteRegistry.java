package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteConfig;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.mapper.AgentRouteConfigMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteMapper;
import org.jeecg.modules.airag.router.mapper.AgentRouteRuleMapper;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 路由目录/规则/全局配置加载器。
 * 每次路由实时查库（路由数量少），保证后台修改规则、示例、阈值后立即生效，无需重启。
 */
@Slf4j
@Service
public class RouteRegistry {

    @Autowired(required = false)
    private AgentRouteMapper routeMapper;
    @Autowired(required = false)
    private AgentRouteRuleMapper ruleMapper;
    @Autowired(required = false)
    private AgentRouteConfigMapper configMapper;

    public RouteSnapshot load() {
        RouteSnapshot snapshot = new RouteSnapshot();
        if (routeMapper == null || ruleMapper == null || configMapper == null) {
            return snapshot;
        }
        try {
            List<AgentRouteConfig> configs = configMapper.selectList(null);
            Map<String, String> settings = new LinkedHashMap<>();
            if (configs != null) {
                for (AgentRouteConfig config : configs) {
                    if (config != null && StringUtils.isNotBlank(config.getConfigKey())) {
                        settings.put(config.getConfigKey(), config.getConfigValue());
                    }
                }
            }
            snapshot.setSettings(new RouteSettings(settings));

            List<AgentRoute> routes = routeMapper.selectList(new LambdaQueryWrapper<AgentRoute>()
                    .orderByAsc(AgentRoute::getSortNo).orderByAsc(AgentRoute::getCode));
            if (routes != null) {
                for (AgentRoute route : routes) {
                    if (route == null || StringUtils.isBlank(route.getCode())) {
                        continue;
                    }
                    snapshot.getRoutes().add(route);
                    snapshot.getRouteByCode().put(route.getCode(), route);
                    snapshot.getToolScopes().put(route.getCode(), ToolScope.parse(route.getToolScope()));
                    snapshot.getParamSchemas().put(route.getCode(), parseParamSchema(route.getParamSchema()));
                    snapshot.getExamples().put(route.getCode(), parseExamples(route.getExamples()));
                    snapshot.getThresholds().put(route.getCode(), parseThresholds(route.getThresholds()));
                }
            }

            List<AgentRouteRule> rules = ruleMapper.selectList(null);
            if (rules != null) {
                List<AgentRouteRule> enabled = new ArrayList<>();
                for (AgentRouteRule rule : rules) {
                    if (rule != null && RouteConstants.STATUS_ENABLE.equalsIgnoreCase(rule.getStatus())) {
                        enabled.add(rule);
                    }
                }
                enabled.sort(Comparator.comparingInt((AgentRouteRule r) -> r.getPriority() == null ? 0 : r.getPriority()).reversed());
                snapshot.setRules(enabled);
            }
        } catch (Exception e) {
            log.error("[AgentRouter]加载路由配置失败，本次行走兜底链路: {}", e.getMessage());
        }
        return snapshot;
    }

    static List<String> parseExamples(String json) {
        List<String> out = new ArrayList<>();
        if (StringUtils.isBlank(json)) {
            return out;
        }
        try {
            JSONArray arr = JSON.parseArray(json);
            if (arr != null) {
                for (Object item : arr) {
                    if (item != null && StringUtils.isNotBlank(item.toString())) {
                        out.add(item.toString().trim());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]路由示例 JSON 非法: {}", e.getMessage());
        }
        return out;
    }

    static List<RouteParamSpec> parseParamSchema(String json) {
        List<RouteParamSpec> out = new ArrayList<>();
        if (StringUtils.isBlank(json)) {
            return out;
        }
        try {
            JSONObject root = JSON.parseObject(json);
            if (root == null || root.isEmpty()) {
                return out;
            }
            JSONObject props = root.getJSONObject("properties");
            JSONArray requiredArr = root.getJSONArray("required");
            if (props != null) {
                for (String name : props.keySet()) {
                    RouteParamSpec spec = parseParamSpec(name, props.getJSONObject(name));
                    if (requiredArr != null && requiredArr.contains(name)) {
                        spec.setRequired(true);
                    }
                    out.add(spec);
                }
            } else {
                for (String name : root.keySet()) {
                    Object value = root.get(name);
                    if (value instanceof JSONObject obj) {
                        out.add(parseParamSpec(name, obj));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]param_schema JSON 非法: {}", e.getMessage());
        }
        return out;
    }

    private static RouteParamSpec parseParamSpec(String name, JSONObject obj) {
        RouteParamSpec spec = new RouteParamSpec();
        spec.setName(name);
        if (obj == null) {
            return spec;
        }
        spec.setType(StringUtils.defaultIfBlank(obj.getString("type"), "string"));
        spec.setRequired(obj.getBooleanValue("required"));
        spec.setDescription(obj.getString("description"));
        spec.setFromContext(obj.getString("fromContext"));
        spec.setDefaultFrom(obj.getString("defaultFrom"));
        if (obj.containsKey("default")) {
            spec.setDefaultValue(obj.get("default"));
        }
        JSONArray enums = obj.getJSONArray("enum");
        if (enums != null) {
            for (Object item : enums) {
                if (item != null) {
                    spec.getEnumValues().add(item.toString());
                }
            }
        }
        // 兼容 json-schema 风格 enum 为空时从 enumValues 读取
        if (spec.getEnumValues().isEmpty()) {
            JSONArray alt = obj.getJSONArray("enumValues");
            if (alt != null) {
                for (Object item : alt) {
                    if (item != null) {
                        spec.getEnumValues().add(item.toString());
                    }
                }
            }
        }
        return spec;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseThresholds(String json) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (StringUtils.isBlank(json)) {
            return out;
        }
        try {
            JSONObject obj = JSON.parseObject(json);
            if (obj != null) {
                out.putAll(obj);
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]thresholds JSON 非法: {}", e.getMessage());
        }
        return out;
    }
}