package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 通用智能体新建对话导航配置（ai_agent_guide_item）。
 * 分组、标题、说明、图标、命令、结构化路由参数与新手提示均存库配置，Java/Vue 不硬编码命令与文案。
 */
@Data
@TableName("ai_agent_guide_item")
public class AgentGuideItem implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String id;
    private String groupCode;
    private String groupTitle;
    private String groupDesc;
    private String groupIcon;
    private Integer groupSort;
    private String title;
    private String description;
    private String icon;
    private String prompt;
    private String routeCode;
    private String routeArgs;
    private String requiredPermission;
    private Integer sortNo;
    private String status;
    private String createBy;
    private Date createTime;
    private String updateBy;
    private Date updateTime;
}