package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 路由全局配置（ai_agent_route_config）：阈值、澄清协议、兜底开关、文案模板等。
 */
@Data
@TableName("ai_agent_route_config")
public class AgentRouteConfig implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String configKey;
    private String configValue;
    private String description;
    private String updateBy;
    private Date updateTime;
}