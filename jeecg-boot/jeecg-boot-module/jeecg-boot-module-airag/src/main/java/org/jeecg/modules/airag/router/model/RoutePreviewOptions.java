package org.jeecg.modules.airag.router.model;

import lombok.Data;

/**
 * 试路由选项：控制是否启用语义/决策/LLM 层以及是否忽略权限过滤。
 * 试路由只走漏斗解析，不执行任何工具/子智能体/工作流，不写 pendingRoute 与路由日志。
 */
@Data
public class RoutePreviewOptions {
    private boolean semantic = true;
    private boolean decision = true;
    private boolean llm = true;
    /** 忽略权限过滤（调试配置用），对应「全部路由可见」 */
    private boolean ignorePermissions = false;
}
