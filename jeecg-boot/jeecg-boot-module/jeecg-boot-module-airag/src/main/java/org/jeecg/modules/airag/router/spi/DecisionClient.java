package org.jeecg.modules.airag.router.spi;

import com.alibaba.fastjson.JSONObject;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 决策层模型调用抽象（OpenAI 兼容固定选项单选），便于单测替换。
 */
public interface DecisionClient {

    DecisionResponse decide(DecisionRequest request) throws Exception;

    @Data
    class DecisionRequest {
        private String systemPrompt;
        /** 结构化用户输入（userMessage/context/options），由实现序列化后作为 user 消息 */
        private JSONObject userPayload = new JSONObject(true);
        private List<String> allowedChoices = new ArrayList<>();
        private String modelId;
        private Double temperature;
        private Integer timeoutMs;
    }

    @Data
    class DecisionResponse {
        private String choice;
        private double confidence;
        private String reason;
        /** 本次调用的 token 用量（provider 返回的 usage 原样透传，便于路由日志） */
        private JSONObject tokenUsage;
    }
}