package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 智能体意图路由目录（ai_agent_route）。
 * 路由编码、目标映射、示例、参数定义、权限与阈值均存库配置，代码只负责解析与算法。
 */
@Data
@TableName("ai_agent_route")
public class AgentRoute implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String id;
    private String code;
    private String name;
    private String targetType;
    private String targetId;
    private String description;
    private String whenToUse;
    private String examples;
    private String paramSchema;
    private String requiredPermission;
    private String thresholds;
    private String toolScope;
    private String executionPrompt;
    private String decisionPrompt;
    private String llmPrompt;
    private String status;
    private Integer sortNo;
    private String createBy;
    private Date createTime;
    private String updateBy;
    private Date updateTime;
}