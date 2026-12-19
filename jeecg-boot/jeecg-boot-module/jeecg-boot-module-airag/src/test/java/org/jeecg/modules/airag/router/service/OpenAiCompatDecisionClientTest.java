package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.spi.DecisionClient;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * OpenAI 兼容决策响应解析与 URL 规范化测试。
 */
class OpenAiCompatDecisionClientTest {

    @Test
    void normalizesChatCompletionsUrl() {
        assertEquals("https://api.example.com/v1/chat/completions",
                OpenAiCompatDecisionClient.normalizeChatUrl("https://api.example.com/v1"));
        assertEquals("https://api.example.com/v1/chat/completions",
                OpenAiCompatDecisionClient.normalizeChatUrl("https://api.example.com/v1/"));
        assertEquals("https://api.example.com/v1/chat/completions",
                OpenAiCompatDecisionClient.normalizeChatUrl("https://api.example.com/v1/chat/completions"));
        assertThrows(IllegalArgumentException.class, () -> OpenAiCompatDecisionClient.normalizeChatUrl(" "));
    }

    @Test
    void parsesFencedJsonResponseAndUsage() {
        String body = "{\"choices\":[{\"message\":{\"content\":\"```json\\n{\\\"choice\\\":\\\"survey_data_agent\\\",\\\"confidence\\\":0.87,\\\"reason\\\":\\\"数据查询\\\"}\\n```\"}}],\"usage\":{\"total_tokens\":42}}";
        DecisionClient.DecisionResponse response = OpenAiCompatDecisionClient.parseResponse(body);
        assertEquals("survey_data_agent", response.getChoice());
        assertEquals(0.87, response.getConfidence(), 0.0001);
        assertEquals("数据查询", response.getReason());
        assertEquals(42, response.getTokenUsage().getIntValue("total_tokens"));
    }

    @Test
    void invalidResponseThrows() {
        assertThrows(Exception.class, () -> OpenAiCompatDecisionClient.parseResponse("{}"));
        assertThrows(Exception.class, () -> OpenAiCompatDecisionClient.parseResponse("{\"choices\":[{\"message\":{\"content\":\"not json\"}}]}"));
    }
}