package org.jeecg.modules.airag.router.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 路由引擎外部依赖配置（application-dev.yml 的 airag.router）。
 * 提示词内容、路由目录、规则、示例、阈值均不在此处，分别存 airag_app / ai_agent_route* 表。
 */
@Data
@Component
@ConfigurationProperties(prefix = "airag.router")
public class AgentRouterProperties {

    /** 路由引擎总开关；不配置时默认关闭，需在 yml 显式开启 */
    private boolean enabled = false;
    /** 决策层提示词所在 airag_app 记录 id */
    private String decisionPromptId = "2099990000000000107";
    /** LLM 路由层提示词所在 airag_app 记录 id */
    private String llmPromptId = "2099990000000000108";
    /** 决策层使用的模型 id（为空时取平台默认 LLM） */
    private String decisionModelId = "";
    /** LLM 路由层使用的模型 id（为空时取平台默认 LLM） */
    private String llmModelId = "";
    /** 语义层 embedding 模型 id（为空时取平台默认 EMBED） */
    private String embeddingModelId = "";
    /** 决策层调用超时毫秒 */
    private int decisionTimeoutMs = 4000;
    /** LLM 路由层调用超时毫秒 */
    private int llmTimeoutMs = 15000;
    /** embedding 调用超时毫秒 */
    private int embeddingTimeoutMs = 5000;
    /** 决策层采样温度 */
    private double decisionTemperature = 0.0;
    /** LLM 路由层采样温度 */
    private double llmTemperature = 0.0;
    /** 示例向量内存缓存 TTL（秒） */
    private int embeddingCacheTtlSeconds = 60;
}