package org.jeecg.modules.airag.router.model;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 路由对应的工具收窄配置（ai_agent_route.tool_scope），由数据库配置决定，不在代码里写死映射。
 * JSON 示例：
 * {"tools":["generate_flood_report","get_flood_report_status"],
 *  "actionToolMap":{"generate":"generate_flood_report"},
 *  "mcpPluginId":"2099990000000000106",
 *  "mcpPluginIds":["2099990000000000106"]}
 */
@Data
public class ToolScope {
    private List<String> tools = new ArrayList<>();
    private List<String> mcpPluginIds = new ArrayList<>();
    private String mcpPluginId;
    private Map<String, String> actionToolMap = new LinkedHashMap<>();
    /** 不需要工具、直接由对话模型基于 execution_prompt 回复的动作（如绑定流域回执） */
    private List<String> directNoToolActions = new ArrayList<>();
    /** 仅内部使用：本次调用是否关闭业务工具注入（工具已由路由执行器执行完毕） */
    private boolean suppressTools;

    public static ToolScope parse(String json) {
        ToolScope scope = new ToolScope();
        if (StringUtils.isBlank(json)) {
            return scope;
        }
        try {
            JSONObject obj = JSON.parseObject(json);
            if (obj == null) {
                return scope;
            }
            JSONArray arr = obj.getJSONArray("tools");
            if (arr != null) {
                for (Object item : arr) {
                    if (item != null && StringUtils.isNotBlank(item.toString())) {
                        scope.getTools().add(item.toString());
                    }
                }
            }
            JSONArray plugins = obj.getJSONArray("mcpPluginIds");
            if (plugins != null) {
                for (Object item : plugins) {
                    if (item != null && StringUtils.isNotBlank(item.toString())) {
                        scope.getMcpPluginIds().add(item.toString());
                    }
                }
            }
            String pluginId = obj.getString("mcpPluginId");
            if (StringUtils.isNotBlank(pluginId)) {
                scope.setMcpPluginId(pluginId);
                if (!scope.getMcpPluginIds().contains(pluginId)) {
                    scope.getMcpPluginIds().add(pluginId);
                }
            }
            JSONObject actionMap = obj.getJSONObject("actionToolMap");
            if (actionMap != null) {
                for (String key : actionMap.keySet()) {
                    Object value = actionMap.get(key);
                    if (value != null && StringUtils.isNotBlank(value.toString())) {
                        scope.getActionToolMap().put(key, value.toString());
                    }
                }
            }
            JSONArray noToolActions = obj.getJSONArray("directNoToolActions");
            if (noToolActions != null) {
                for (Object item : noToolActions) {
                    if (item != null && StringUtils.isNotBlank(item.toString())) {
                        scope.getDirectNoToolActions().add(item.toString());
                    }
                }
            }
        } catch (Exception ignored) {
            // 配置非法时收窄为空，安全默认不暴露业务工具
        }
        return scope;
    }

    public boolean allowTool(String toolName) {
        return tools.contains(toolName);
    }

    public boolean allowPlugin(String pluginId) {
        return mcpPluginIds.contains(pluginId);
    }
}