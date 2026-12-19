package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.mapper.AiragModelMapper;
import org.jeecg.modules.airag.llm.service.impl.AiragDefaultModelService;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.spi.DecisionClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 决策层 OpenAI 兼容 /chat/completions 调用：temperature=0、response_format=json_object（不支持时自动重试无 response_format），
 * 输入选项与用户上下文结构化，输出 JSON {choice, confidence, reason}。
 */
@Slf4j
@Component
public class OpenAiCompatDecisionClient implements DecisionClient {

    @Autowired(required = false)
    private AiragModelMapper airagModelMapper;

    @Autowired(required = false)
    private AiragDefaultModelService airagDefaultModelService;

    @Autowired
    private AgentRouterProperties properties;

    @Override
    public DecisionResponse decide(DecisionRequest request) throws Exception {
        if (request == null || StringUtils.isBlank(request.getSystemPrompt())) {
            throw new IllegalArgumentException("decision prompt is empty");
        }
        AiragModel model = resolveModel(request.getModelId());
        if (model == null) {
            throw new IllegalStateException("no available LLM model for route decision");
        }
        String apiKey = extractApiKey(model);
        if (StringUtils.isBlank(apiKey)) {
            throw new IllegalStateException("route decision model apiKey is empty");
        }
        String url = normalizeChatUrl(model.getBaseUrl());
        int timeoutMs = request.getTimeoutMs() != null && request.getTimeoutMs() > 0
                ? request.getTimeoutMs() : properties.getDecisionTimeoutMs();
        double temperature = request.getTemperature() != null ? request.getTemperature() : properties.getDecisionTemperature();
        String userContent = JSON.toJSONString(request.getUserPayload() == null ? new JSONObject() : request.getUserPayload());

        JSONObject body = buildBody(model.getModelName(), request.getSystemPrompt(), userContent, temperature, true);
        HttpResponse<String> response = post(url, apiKey, body, timeoutMs);
        if (response.statusCode() == 400 || response.statusCode() == 422) {
            // 部分 OpenAI 兼容实现不支持 response_format，降级重试一次
            JSONObject fallbackBody = buildBody(model.getModelName(), request.getSystemPrompt(), userContent, temperature, false);
            response = post(url, apiKey, fallbackBody, timeoutMs);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("decision api http " + response.statusCode() + ": " + abbreviate(response.body()));
        }
        return parseResponse(response.body());
    }

    private AiragModel resolveModel(String overrideId) {
        if (StringUtils.isNotBlank(overrideId) && airagModelMapper != null) {
            AiragModel candidate = airagModelMapper.getByIdIgnoreTenant(overrideId.trim());
            if (isUsable(candidate)) {
                return candidate;
            }
        }
        String configuredId = properties == null ? null : properties.getDecisionModelId();
        if (StringUtils.isNotBlank(configuredId) && airagModelMapper != null) {
            AiragModel candidate = airagModelMapper.getByIdIgnoreTenant(configuredId.trim());
            if (isUsable(candidate)) {
                return candidate;
            }
            if (candidate != null) {
                log.warn("[AgentRouter]配置的决策模型不可用 id={}，回退平台默认 LLM", configuredId);
            }
        }
        if (airagModelMapper != null) {
            try {
                AiragModel defaultChat = airagModelMapper.getDefaultChatModel();
                if (isUsable(defaultChat)) {
                    return defaultChat;
                }
            } catch (Exception e) {
                log.warn("[AgentRouter]查询默认对话模型失败: {}", e.getMessage());
            }
        }
        if (airagDefaultModelService != null) {
            try {
                return airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_LLM);
            } catch (Exception e) {
                log.warn("[AgentRouter]查询默认 LLM 模型失败: {}", e.getMessage());
            }
        }
        return null;
    }

    private static boolean isUsable(AiragModel model) {
        return model != null && (model.getActivateFlag() == null || model.getActivateFlag() != 0);
    }

    private static String extractApiKey(AiragModel model) {
        if (model == null || StringUtils.isBlank(model.getCredential())) {
            return null;
        }
        try {
            JSONObject credential = JSON.parseObject(model.getCredential());
            return credential == null ? null : credential.getString("apiKey");
        } catch (Exception e) {
            return null;
        }
    }

    static String normalizeChatUrl(String baseUrl) {
        if (StringUtils.isBlank(baseUrl)) {
            throw new IllegalArgumentException("decision model baseUrl is empty");
        }
        String base = baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        return base + "/chat/completions";
    }

    private JSONObject buildBody(String modelName, String systemPrompt, String userContent, double temperature, boolean jsonObject) {
        JSONObject body = new JSONObject(true);
        body.put("model", modelName);
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject(true);
        system.put("role", "system");
        system.put("content", systemPrompt);
        messages.add(system);
        JSONObject user = new JSONObject(true);
        user.put("role", "user");
        user.put("content", userContent);
        messages.add(user);
        body.put("messages", messages);
        body.put("temperature", temperature);
        if (jsonObject) {
            JSONObject format = new JSONObject(true);
            format.put("type", "json_object");
            body.put("response_format", format);
        }
        return body;
    }

    private HttpResponse<String> post(String url, String apiKey, JSONObject body, int timeoutMs) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
                .build();
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body.toJSONString(), StandardCharsets.UTF_8))
                .build();
        return client.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    static DecisionResponse parseResponse(String body) {
        JSONObject root = JSON.parseObject(body);
        if (root == null) {
            throw new IllegalStateException("decision api empty response");
        }
        JSONArray choices = root.getJSONArray("choices");
        if (choices == null || choices.isEmpty()) {
            throw new IllegalStateException("decision api no choices: " + abbreviate(body));
        }
        JSONObject first = choices.getJSONObject(0);
        JSONObject message = first == null ? null : first.getJSONObject("message");
        String content = message == null ? null : message.getString("content");
        if (StringUtils.isBlank(content)) {
            throw new IllegalStateException("decision api empty message content");
        }
        JSONObject parsed = parseJsonObject(content);
        DecisionResponse response = new DecisionResponse();
        response.setChoice(parsed.getString("choice"));
        Object confidence = parsed.get("confidence");
        response.setConfidence(parseConfidence(confidence));
        response.setReason(parsed.getString("reason"));
        response.setTokenUsage(root.getJSONObject("usage"));
        return response;
    }

    static JSONObject parseJsonObject(String content) {
        String text = content == null ? "" : content.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```[a-zA-Z]*\\s*", "");
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            text = text.substring(start, end + 1);
        }
        JSONObject obj = JSON.parseObject(text);
        if (obj == null) {
            throw new IllegalStateException("decision api output is not json object");
        }
        return obj;
    }

    private static double parseConfidence(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value != null) {
            try {
                return Double.parseDouble(value.toString().trim());
            } catch (Exception ignored) {
            }
        }
        return 0.0;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }
}