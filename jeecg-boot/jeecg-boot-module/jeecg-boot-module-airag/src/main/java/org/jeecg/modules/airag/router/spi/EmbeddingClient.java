package org.jeecg.modules.airag.router.spi;

/**
 * 路由语义层向量化客户端（便于单测替换）。
 */
public interface EmbeddingClient {

    /**
     * 当前模型 id（用于向量缓存键）。
     */
    String modelId();

    /**
     * 文本向量化；失败时抛出异常或返回 null，由语义层降级跳过。
     */
    float[] embed(String text) throws Exception;
}