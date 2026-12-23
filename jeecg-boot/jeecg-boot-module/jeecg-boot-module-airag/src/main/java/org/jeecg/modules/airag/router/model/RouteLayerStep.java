package org.jeecg.modules.airag.router.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 试路由分层步骤记录：层、状态、耗时与明细。仅预览/调试使用。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RouteLayerStep {
    /** PERMISSION / RULE / SEMANTIC / DECISION / LLM / FINAL */
    private String layer;
    /** OK / HIT / MISS / CANDIDATES / SKIP / ERROR / CLARIFY / DENIED / FALLBACK */
    private String status;
    private long costMs;
    private Object detail;
}
