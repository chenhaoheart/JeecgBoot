package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次路由过程的追踪数据：各层候选、模型 token 消耗。最终写入 ai_agent_route_log。
 */
@Data
public class RouteTrace {
    private String traceId;
    private Map<String, Object> candidates = new LinkedHashMap<>();
    private Map<String, Object> tokenUsage = new LinkedHashMap<>();

    public RouteTrace(String traceId) {
        this.traceId = traceId;
    }

    public void putCandidate(String layer, Object detail) {
        candidates.put(layer, detail);
    }

    public void putTokenUsage(String scene, Object usage) {
        tokenUsage.put(scene, usage);
    }
}