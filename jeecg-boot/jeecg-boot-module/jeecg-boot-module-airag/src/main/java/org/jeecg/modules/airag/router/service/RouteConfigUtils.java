package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.ToolScope;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 路由配置 JSON 解析工具（路由/规则/能力台账/健康检查共用）。
 */
final class RouteConfigUtils {

    private RouteConfigUtils() {
    }

    static boolean isEnable(String status) {
        return RouteConstants.STATUS_ENABLE.equalsIgnoreCase(StringUtils.trimToEmpty(status));
    }

    static JSONObject tryParseObject(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return JSON.parseObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    static JSONArray tryParseArray(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return JSON.parseArray(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析路由 param_schema 中 action 字段的枚举值（兼容 enum / enumValues） */
    static Set<String> actionEnum(AgentRoute route) {
        Set<String> out = new LinkedHashSet<>();
        if (route == null) {
            return out;
        }
        JSONObject root = tryParseObject(route.getParamSchema());
        if (root == null) {
            return out;
        }
        JSONObject action = root.getJSONObject("action");
        if (action == null) {
            return out;
        }
        JSONArray values = action.getJSONArray("enum");
        if (values == null || values.isEmpty()) {
            values = action.getJSONArray("enumValues");
        }
        if (values != null) {
            for (Object item : values) {
                if (item != null && StringUtils.isNotBlank(item.toString())) {
                    out.add(item.toString().trim());
                }
            }
        }
        return out;
    }

    static ToolScope scopeOf(AgentRoute route) {
        return route == null ? new ToolScope() : ToolScope.parse(route.getToolScope());
    }

    /** 路由可引用的动作信息：动作名 → 映射工具（或空表示直接回复/无工具） */
    static Map<String, String> actionToolMapping(AgentRoute route) {
        ToolScope scope = scopeOf(route);
        Map<String, String> out = new LinkedHashMap<>();
        for (String action : actionEnum(route)) {
            String tool = scope.getActionToolMap().get(action);
            out.put(action, tool == null ? "" : tool);
        }
        return out;
    }

    /** 工具/流程被哪些路由引用（辅助函数：判断路由是否引用某 Java 工具名） */
    static boolean routeReferencesTool(AgentRoute route, String toolName) {
        if (route == null || StringUtils.isBlank(toolName)) {
            return false;
        }
        if (RouteConstants.TARGET_TOOL.equalsIgnoreCase(route.getTargetType())
                && toolName.equals(route.getTargetId())) {
            return true;
        }
        ToolScope scope = scopeOf(route);
        if (scope.getTools().contains(toolName)) {
            return true;
        }
        return scope.getActionToolMap().containsValue(toolName);
    }

    static List<String> parseExamples(AgentRoute route) {
        List<String> out = new ArrayList<>();
        if (route == null) {
            return out;
        }
        JSONArray arr = tryParseArray(route.getExamples());
        if (arr != null) {
            for (Object item : arr) {
                if (item != null && StringUtils.isNotBlank(item.toString())) {
                    out.add(item.toString().trim());
                }
            }
        }
        return out;
    }
}
