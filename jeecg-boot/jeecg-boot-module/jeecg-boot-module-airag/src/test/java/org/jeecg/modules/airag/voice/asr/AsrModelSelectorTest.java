package org.jeecg.modules.airag.voice.asr;

import com.alibaba.fastjson2.JSONObject;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.service.impl.AiragDefaultModelService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ASR 模型选择器单元测试：默认语音模型优先、TTS 排除、已激活列表兜底、地址/凭证解析。
 */
@ExtendWith(MockitoExtension.class)
class AsrModelSelectorTest {

    @Mock
    private AiragDefaultModelService airagDefaultModelService;

    @InjectMocks
    private AsrModelSelector selector;

    private static AiragModel model(String modelName, String credential, String params, String baseUrl) {
        AiragModel m = new AiragModel();
        m.setId("m-" + modelName);
        m.setModelName(modelName);
        m.setProvider(AsrModelSelector.PROVIDER_VOLCENGINE_VOICE);
        m.setCredential(credential);
        m.setModelParams(params);
        m.setBaseUrl(baseUrl);
        return m;
    }

    private static String credential(String apiKey, String resourceId) {
        JSONObject o = new JSONObject();
        o.put("apiKey", apiKey);
        if (resourceId != null) {
            o.put("resourceId", resourceId);
        }
        return o.toJSONString();
    }

    @Test
    void selectDefaultVoiceWhenAsrCapable() {
        AiragModel asr = model("doubao-seed-asr-2.0", credential("key", "volc.seedasr.sauc.duration"), null, null);
        when(airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_VOICE)).thenReturn(asr);

        assertEquals(asr, selector.selectAsrModel());
        verify(airagDefaultModelService, never()).listActiveByType(anyString());
    }

    @Test
    void selectFromActiveListWhenDefaultIsTts() {
        AiragModel tts = model("doubao-seed-tts-2.0", credential("k1", "seed-tts-2.0"), null, null);
        AiragModel asr = model("doubao-seed-asr-2.0", credential("k2", "volc.seedasr.sauc.duration"), null, null);
        when(airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_VOICE)).thenReturn(tts);
        when(airagDefaultModelService.listActiveByType(LLMConsts.MODEL_TYPE_VOICE))
                .thenReturn(Arrays.asList(tts, asr));

        assertEquals(asr, selector.selectAsrModel());
    }

    @Test
    void selectNullWhenNoAsrModel() {
        AiragModel tts = model("doubao-seed-tts-2.0", credential("k1", "seed-tts-2.0"), null, null);
        when(airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_VOICE)).thenReturn(tts);
        when(airagDefaultModelService.listActiveByType(LLMConsts.MODEL_TYPE_VOICE))
                .thenReturn(Collections.singletonList(tts));

        assertNull(selector.selectAsrModel());
    }

    @Test
    void isAsrCapableMatrix() {
        assertTrue(selector.isAsrCapable(model("doubao-seed-asr-2.0", credential("k", null), null, null)));
        assertFalse(selector.isAsrCapable(model("doubao-seed-tts-2.0", credential("k", "seed-tts-2.0"), null, null)));
        assertTrue(selector.isAsrCapable(model("voice-x", credential("k", "volc.seedasr.sauc.duration"), null, null)));
        assertTrue(selector.isAsrCapable(model("voice-y", credential("k", null), "{\"type\":\"asr\"}", null)));
        assertFalse(selector.isAsrCapable(model("voice-z", credential("k", "seed-tts-2.0"), null, null)));
        assertFalse(selector.isAsrCapable(null));
    }

    @Test
    void resolveApiKeyTrims() {
        AiragModel m = model("asr", credential("  key-123  ", null), null, null);
        assertEquals("key-123", selector.resolveApiKey(m));
    }

    @Test
    void resolveResourceIdFallbacksToDefault() {
        AiragModel blank = model("asr", credential("k", "   "), null, null);
        assertEquals(AsrModelSelector.DEFAULT_RESOURCE_ID, selector.resolveResourceId(blank));

        AiragModel fromParams = model("asr", credential("k", null), "{\"resourceId\":\"custom.rid\"}", null);
        assertEquals("custom.rid", selector.resolveResourceId(fromParams));
    }

    @Test
    void resolveWsUrlConvertsAsyncToNostream() {
        AiragModel async = model("asr", credential("k", null), null,
                "wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_async");
        assertEquals("wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_nostream",
                selector.resolveWsUrl(async));

        AiragModel bigmodel = model("asr", credential("k", null), null,
                "wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel");
        assertEquals("wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_nostream",
                selector.resolveWsUrl(bigmodel));

        AiragModel empty = model("asr", credential("k", null), null, "  ");
        assertEquals(AsrModelSelector.DEFAULT_WS_URL, selector.resolveWsUrl(empty));
        assertEquals(AsrModelSelector.DEFAULT_WS_URL, selector.resolveWsUrl(null));
    }
}
