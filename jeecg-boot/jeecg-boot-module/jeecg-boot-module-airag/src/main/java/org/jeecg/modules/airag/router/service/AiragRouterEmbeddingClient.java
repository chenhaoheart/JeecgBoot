package org.jeecg.modules.airag.router.service;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.ai.factory.AiModelFactory;
import org.jeecg.ai.factory.AiModelOptions;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.handler.EmbeddingHandler;
import org.jeecg.modules.airag.llm.mapper.AiragModelMapper;
import org.jeecg.modules.airag.llm.service.impl.AiragDefaultModelService;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.spi.EmbeddingClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 路由语义层向量化实现：复用现有 airag_model / EMBED 模型能力。
 * 模型 id 取 airag.router.embedding-model-id，未配置/不可用时回退平台默认 EMBED 模型。
 */
@Slf4j
@Component
public class AiragRouterEmbeddingClient implements EmbeddingClient {

    @Autowired(required = false)
    private AiragModelMapper airagModelMapper;

    @Autowired(required = false)
    private AiragDefaultModelService airagDefaultModelService;

    @Autowired
    private AgentRouterProperties properties;

    private AiragModel resolveModel() {
        AiragModel model = null;
        String configuredId = properties == null ? null : properties.getEmbeddingModelId();
        if (StringUtils.isNotBlank(configuredId) && airagModelMapper != null) {
            try {
                AiragModel candidate = airagModelMapper.getByIdIgnoreTenant(configuredId.trim());
                if (isUsableEmbedModel(candidate)) {
                    model = candidate;
                } else if (candidate != null) {
                    log.warn("[AgentRouter]配置的 embedding 模型不可用 id={} type={} activate={}，回退平台默认 EMBED 模型",
                            configuredId, candidate.getModelType(), candidate.getActivateFlag());
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]查询 embedding 模型失败 id={}: {}", configuredId, e.getMessage());
            }
        }
        if (model == null && airagDefaultModelService != null) {
            try {
                AiragModel defaultModel = airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_EMBED);
                if (isUsableEmbedModel(defaultModel)) {
                    model = defaultModel;
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]查询默认 embedding 模型失败: {}", e.getMessage());
            }
        }
        return model;
    }

    private static boolean isUsableEmbedModel(AiragModel model) {
        if (model == null) {
            return false;
        }
        if (model.getActivateFlag() != null && model.getActivateFlag() == 0) {
            return false;
        }
        return StringUtils.isBlank(model.getModelType()) || LLMConsts.MODEL_TYPE_EMBED.equalsIgnoreCase(model.getModelType());
    }

    @Override
    public String modelId() {
        AiragModel model = resolveModel();
        return model == null ? null : model.getId();
    }

    @Override
    public float[] embed(String text) throws Exception {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        AiragModel model = resolveModel();
        if (model == null) {
            throw new IllegalStateException("未配置可用的向量模型（EMBED）");
        }
        AiModelOptions options = EmbeddingHandler.buildModelOptions(model);
        if (properties != null && properties.getEmbeddingTimeoutMs() > 0) {
            options.setTimeout(properties.getEmbeddingTimeoutMs());
        }
        EmbeddingModel embeddingModel = AiModelFactory.createEmbeddingModel(options);
        Response<Embedding> response = embeddingModel.embed(text);
        if (response == null || response.content() == null) {
            return null;
        }
        return response.content().vector();
    }
}