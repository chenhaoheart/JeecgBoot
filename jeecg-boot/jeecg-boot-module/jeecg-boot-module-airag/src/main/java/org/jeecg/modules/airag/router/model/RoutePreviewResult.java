package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 试路由结果：最终决策 + 分层步骤 + 原始 trace。dryRun 恒为 true。
 */
@Data
public class RoutePreviewResult {
    private boolean dryRun = true;
    private String traceId;
    private long latencyMs;
    private RouteDecision decision;
    private List<RouteLayerStep> steps = new ArrayList<>();
    private Map<String, Object> candidates = new LinkedHashMap<>();
    private Map<String, Object> tokenUsage = new LinkedHashMap<>();
    private List<String> warnings = new ArrayList<>();
}
