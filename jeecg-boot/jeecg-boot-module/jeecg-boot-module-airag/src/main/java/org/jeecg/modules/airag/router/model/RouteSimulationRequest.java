package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 试路由请求（管理端）：用户消息 + 可选上下文 + 权限模拟模式 + 层开关。
 */
@Data
public class RouteSimulationRequest {
    private String message;
    private String pagePath;
    private Map<String, Object> pageContext = new LinkedHashMap<>();
    private String sessionType;
    /** CURRENT_USER / USERNAME / ALL */
    private String permissionMode = "CURRENT_USER";
    /** permissionMode=USERNAME 时指定用户名 */
    private String username;
    /** 层开关，缺省 true */
    private Map<String, Boolean> layers = new LinkedHashMap<>();
}
