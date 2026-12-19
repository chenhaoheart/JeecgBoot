package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 路由输入上下文：用户输入 + 会话/页面/权限/历史。
 */
@Data
public class RouteContext {

    private String conversationId;
    private String userId;
    private String userMessage;
    /** 当前前端页面路由 */
    private String pagePath;
    /** 页面业务上下文：boundWatershed(lymc)、boundLybm 等 */
    private Map<String, Object> pageContext = new LinkedHashMap<>();
    /** 最近会话摘要（user: ... / assistant: ...） */
    private List<String> recentTurns;
    /** 报告会话上下文（来自统一会话 reportContext，供指代消解） */
    private Map<String, Object> reportContext = new LinkedHashMap<>();
    /** 待澄清路由（可空，服务端也会从会话存储读取） */
    private PendingRoute pendingRoute;
    /** 当前用户权限码/菜单 url 集合；为空时由服务端解析 */
    private Set<String> permissions;
    private String sessionType;
    /** 前端快捷指令/按钮直接携带的路由编码（可空） */
    private String directRouteCode;
    /** 前端快捷指令/按钮直接携带的路由参数（可空） */
    private Map<String, Object> directRouteArgs;
    /** 页面选择的模型 id（可空，LLM 路由层可参考） */
    private String modelId;
    /** 链路 traceId，未传时由路由服务生成 */
    private String traceId;
    /** 路由日志中用户消息保留的最大字符数（由全局配置填充） */
    private Integer logMessageMaxChars;

    public Map<String, Object> safePageContext() {
        return pageContext == null ? new LinkedHashMap<>() : pageContext;
    }

    public Map<String, Object> safeReportContext() {
        return reportContext == null ? new LinkedHashMap<>() : reportContext;
    }
}