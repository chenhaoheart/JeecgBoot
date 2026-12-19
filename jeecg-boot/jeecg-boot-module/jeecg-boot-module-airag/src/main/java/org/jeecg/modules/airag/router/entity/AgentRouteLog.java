package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 路由日志（ai_agent_route_log）：记录每层候选、最终决策、耗时与 token 消耗，便于观测与调优。
 */
@Data
@TableName("ai_agent_route_log")
public class AgentRouteLog implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String id;
    private String traceId;
    private String conversationId;
    private String userId;
    private String message;
    private String context;
    private String layer;
    private String candidates;
    private String decision;
    private Integer latencyMs;
    private String tokenUsage;
    private String finalResult;
    private String feedback;
    private Date createTime;
}