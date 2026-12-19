package org.jeecg.modules.airag.router.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 路由示例向量缓存（ai_agent_route_embedding），按 route_code + example_hash + model_id 唯一。
 */
@Data
@TableName("ai_agent_route_embedding")
public class AgentRouteEmbedding implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private String id;
    private String routeCode;
    private String exampleHash;
    private String exampleText;
    private String modelId;
    private String embedding;
    private Date updateTime;
}