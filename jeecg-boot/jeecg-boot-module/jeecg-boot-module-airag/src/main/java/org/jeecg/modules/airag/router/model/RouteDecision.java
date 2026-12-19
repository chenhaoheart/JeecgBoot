package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分层路由统一输出协议。
 */
@Data
public class RouteDecision {

    private String routeCode;
    private String targetType;
    private String targetId;
    private Map<String, Object> args = new LinkedHashMap<>();
    private double confidence;
    /** RULE / SEMANTIC / DECISION / LLM / CLARIFY / FALLBACK */
    private String layer;
    private String reason;
    private List<String> missingArgs = new ArrayList<>();
    private RouteClarify clarify;
    private String traceId;

    /** 路由是否明确命中但无权限（此时 clarify 为无权限提示，不再降级猜其它路由） */
    private boolean denied;
    /** 整体兜底：走现有 LLM + 全量工具循环 */
    private boolean fallback;
    /** 工具收窄配置（来自路由目录） */
    private ToolScope toolScope;
    /** 路由执行补充提示词（来自路由目录） */
    private String executionPrompt;

    public boolean isClarify() {
        return clarify != null;
    }
}