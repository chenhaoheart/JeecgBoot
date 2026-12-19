package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 智能体意图路由规则（ai_agent_route_rule）。
 * matchType：exact / prefix / regex / event；pattern 为表达式或固定回执格式；argExtract 为参数抽取 JSON。
 */
@Data
@TableName("ai_agent_route_rule")
public class AgentRouteRule implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String id;
    private String routeCode;
    private String matchType;
    private String pattern;
    private String argExtract;
    private String contextCondition;
    private Integer priority;
    private String status;
    private String createBy;
    private Date createTime;
    private String updateBy;
    private Date updateTime;
}