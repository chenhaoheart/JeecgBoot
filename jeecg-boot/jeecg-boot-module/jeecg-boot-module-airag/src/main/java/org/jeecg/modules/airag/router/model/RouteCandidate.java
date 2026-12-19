package org.jeecg.modules.airag.router.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 路由候选：语义/决策/LLM 层的候选路由与得分。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RouteCandidate {
    private String routeCode;
    private String name;
    private double score;
    /** 可选的单条最高分示例文本，便于日志排查 */
    private String matchedExample;
}