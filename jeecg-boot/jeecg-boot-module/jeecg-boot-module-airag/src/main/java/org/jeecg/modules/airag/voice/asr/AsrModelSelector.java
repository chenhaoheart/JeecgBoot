package org.jeecg.modules.airag.voice.asr;

import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.service.impl.AiragDefaultModelService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * ASR 模型选择器。
 * <p>
 * 选择优先级：
 * 1. 生效的默认语音模型中带 ASR 能力者；
 * 2. 若默认语音模型只有 TTS，则在已激活 VOICE 模型中找 ASR 能力模型；
 * 3. 找不到返回 null。
 */
@Slf4j
@Component
public class AsrModelSelector {

    public static final String PROVIDER_VOLCENGINE_VOICE = "VOLCENGINE_VOICE";
    public static final String DEFAULT_RESOURCE_ID = "volc.seedasr.sauc.duration";
    public static final String DEFAULT_WS_URL = "wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_nostream";

    @Autowired
    private AiragDefaultModelService airagDefaultModelService;

    /**
     * 选取当前生效的 ASR 模型，没有则返回 null
     */
    public AiragModel selectAsrModel() {
        AiragModel defaultVoice = airagDefaultModelService.getDefaultByType(LLMConsts.MODEL_TYPE_VOICE);
        if (isAsrCapable(defaultVoice)) {
            return defaultVoice;
        }
        List<AiragModel> activeVoices = airagDefaultModelService.listActiveByType(LLMConsts.MODEL_TYPE_VOICE);
        for (AiragModel model : activeVoices) {
            if (isAsrCapable(model)) {
                return model;
            }
        }
        return null;
    }

    /**
     * 判断模型是否具备 ASR 能力：模型名含 asr / 凭证 resourceId 含 seedasr 或 asr / 参数 type=asr
     */
    public boolean isAsrCapable(AiragModel model) {
        if (model == null) {
            return false;
        }
        String modelName = model.getModelName() == null ? "" : model.getModelName().toLowerCase();
        if (modelName.contains("asr")) {
            return true;
        }
        if (modelName.contains("tts")) {
            return false;
        }
        JSONObject credential = parseJson(model.getCredential());
        String resourceId = credential.getString("resourceId");
        if (resourceId != null) {
            String rid = resourceId.toLowerCase();
            if (rid.contains("seedasr") || rid.contains("asr")) {
                return true;
            }
        }
        JSONObject params = parseJson(model.getModelParams());
        String type = params.getString("type");
        return type != null && "asr".equalsIgnoreCase(type);
    }

    /** 解析模型 apiKey */
    public String resolveApiKey(AiragModel model) {
        JSONObject credential = parseJson(model.getCredential());
        String apiKey = credential.getString("apiKey");
        return apiKey == null ? null : apiKey.trim();
    }

    /** 解析 X-Api-Resource-Id */
    public String resolveResourceId(AiragModel model) {
        JSONObject credential = parseJson(model.getCredential());
        String resourceId = credential.getString("resourceId");
        if (resourceId == null || resourceId.isBlank()) {
            JSONObject params = parseJson(model.getModelParams());
            resourceId = params.getString("resourceId");
        }
        return resourceId == null || resourceId.isBlank() ? DEFAULT_RESOURCE_ID : resourceId.trim();
    }

    /**
     * 解析整段识别的 WebSocket 地址：若配置为 bigmodel_async / bigmodel，统一转换为 bigmodel_nostream
     */
    public String resolveWsUrl(AiragModel model) {
        String url = model == null ? null : model.getBaseUrl();
        if (url == null || url.isBlank() || !url.toLowerCase().contains("bigmodel")) {
            return DEFAULT_WS_URL;
        }
        url = url.trim();
        if (url.endsWith("/bigmodel_async")) {
            return url.substring(0, url.length() - "/bigmodel_async".length()) + "/bigmodel_nostream";
        }
        if (url.endsWith("/bigmodel")) {
            return url + "_nostream";
        }
        if (url.contains("/bigmodel_async")) {
            return url.replace("/bigmodel_async", "/bigmodel_nostream");
        }
        return url;
    }

    private JSONObject parseJson(String json) {
        if (json == null || json.isBlank()) {
            return new JSONObject();
        }
        try {
            JSONObject obj = JSONObject.parseObject(json);
            return obj == null ? new JSONObject() : obj;
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
