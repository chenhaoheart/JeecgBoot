package org.jeecg.modules.airag.router.model;

import lombok.Data;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次路由使用的数据库配置快照：路由目录、规则、全局配置。
 */
@Data
public class RouteSnapshot {

    private List<AgentRoute> routes = new ArrayList<>();
    private List<AgentRouteRule> rules = new ArrayList<>();
    private RouteSettings settings = new RouteSettings();
    private Map<String, AgentRoute> routeByCode = new LinkedHashMap<>();
    /** 解析后的工具收窄配置，key=routeCode */
    private Map<String, ToolScope> toolScopes = new LinkedHashMap<>();
    /** 解析后的参数定义，key=routeCode */
    private Map<String, List<RouteParamSpec>> paramSchemas = new LinkedHashMap<>();
    /** 解析后的路由示例，key=routeCode */
    private Map<String, List<String>> examples = new LinkedHashMap<>();
    /** 解析后的路由级阈值覆盖，key=routeCode */
    private Map<String, Map<String, Object>> thresholds = new LinkedHashMap<>();

    public AgentRoute route(String code) {
        return code == null ? null : routeByCode.get(code);
    }
}