package org.jeecg.modules.airag.voice.service.impl;

import com.alibaba.fastjson2.JSONObject;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.system.vo.LoginUser;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.config.JeecgBaseConfig;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.service.impl.AiragDefaultModelService;
import org.jeecg.modules.airag.voice.asr.AsrModelSelector;
import org.jeecg.modules.airag.voice.asr.AudioConverter;
import org.jeecg.modules.airag.voice.asr.SpeechRecognizer;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.jeecg.modules.airag.voice.util.VoiceApiHelper;
import org.jeecg.modules.airag.voice.service.IVoiceService;
import org.jeecg.modules.airag.voice.vo.AsrStatusVo;
import org.jeecg.modules.airag.voice.vo.VoiceGenerateVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeResultVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeVo;
import org.jeecg.modules.airag.voice.vo.VoiceResultVo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 文生语音服务实现（智谱AI TTS）
 */
@Slf4j
@Service
public class VoiceServiceImpl implements IVoiceService {

    private static final String REDIS_KEY_PREFIX = "airag:voice:";
    private static final String VOICE_TASK_PREFIX = "airag:voice:task:";
    private static final long VOICE_TASK_TTL = 3600L;

    /** 语音识别限制常量 */
    private static final int ASR_MAX_DURATION_SEC = 60;
    private static final int ASR_MAX_SESSION_SEC = 120;
    private static final int ASR_MAX_SIZE_MB = 10;
    private static final int ASR_MAX_TEXT_LENGTH = 4000;
    private static final int ASR_RATE_LIMIT_PER_MIN = 10;
    private static final long ASR_MAX_SIZE_BYTES = ASR_MAX_SIZE_MB * 1024L * 1024L;
    private static final String ASR_RATE_KEY_PREFIX = "airag:voice:asr:rate:";
    private static final int ASR_CONTEXT_MAX_LENGTH = 2000;

    @Autowired
    private AiragDefaultModelService airagDefaultModelService;

    @Autowired
    private AsrModelSelector asrModelSelector;

    @Autowired
    private SpeechRecognizer speechRecognizer;

    @Autowired
    private RedisTemplate redisTemplate;

    @Autowired
    private JeecgBaseConfig jeecgBaseConfig;

    @Autowired
    private VoiceApiHelper ttsApiHelper;

    @Resource
    private RedisUtil redisUtil;

    @Override
    public VoiceResultVo textToSpeech(VoiceGenerateVo vo) {
        LoginUser loginUser = null;
        try {
            loginUser = (LoginUser) SecurityUtils.getSubject().getPrincipal();
        } catch (Exception e) {
            log.warn("获取登录用户失败", e);
        }
        return textToSpeechWithUser(vo, loginUser);
    }

    /**
     * 核心 TTS 逻辑，接受显式传入的 loginUser（兼容同步调用和异步线程）
     */
    private VoiceResultVo textToSpeechWithUser(VoiceGenerateVo vo, LoginUser loginUser) {
        // 从数据库默认语音模型读取声色/语速等扩展参数
        AiragModel voiceModel = airagDefaultModelService.getRequiredDefaultByType(LLMConsts.MODEL_TYPE_VOICE, "语音");
        JSONObject voiceParams = AiragDefaultModelService.extractParams(voiceModel);

        // 合并参数：前端传值优先，未传则取数据库默认值
        String voice = vo.getVoice() != null ? vo.getVoice() : voiceParams.getString("voice");
        double speed = vo.getSpeed() != null ? vo.getSpeed() : voiceParams.getDoubleValue("speed");
        if (speed <= 0) {
            speed = 1.0;
        }

        try {
            // 准备输出目录
            String uploadPath = jeecgBaseConfig.getPath().getUpload();
            String bizPath = "voice";
            Path outputDir = Paths.get(uploadPath, bizPath);
            Files.createDirectories(outputDir);

            String fileName = "voice_" + System.currentTimeMillis() + ".wav";
            Path audioFile = outputDir.resolve(fileName);

            // 调用公共TTS API生成音频
            ttsApiHelper.generateAudio(vo.getContent(), audioFile, voice, speed);

            // 返回结果
            String voiceUrl = bizPath + "/" + fileName;
            VoiceResultVo result = new VoiceResultVo();
            result.setVoiceUrl(voiceUrl);
            result.setFileName(fileName);

            // 存入Redis
            saveToRedis(vo, fileName, voiceUrl, loginUser);

            return result;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("语音生成异常", e);
            throw new RuntimeException("语音生成异常: " + e.getMessage(), e);
        }
    }

    //update-begin---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------
    @Override
    public String generateAsync(VoiceGenerateVo vo) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        String taskKey = VOICE_TASK_PREFIX + taskId;

        JSONObject pending = new JSONObject();
        pending.put("status", "pending");
        redisUtil.set(taskKey, pending.toJSONString(), VOICE_TASK_TTL);

        // 在异步线程执行前先获取登录用户，避免子线程中 Shiro 上下文丢失
        LoginUser loginUser = null;
        try {
            loginUser = (LoginUser) SecurityUtils.getSubject().getPrincipal();
        } catch (Exception e) {
            log.warn("异步语音任务获取登录用户失败", e);
        }
        final LoginUser capturedUser = loginUser;

        CompletableFuture.runAsync(() -> {
            JSONObject result = new JSONObject();
            try {
                VoiceResultVo voiceResult = textToSpeechWithUser(vo, capturedUser);
                result.put("status", "success");
                result.put("voiceUrl", voiceResult.getVoiceUrl());
                result.put("fileName", voiceResult.getFileName());
            } catch (Exception e) {
                log.error("异步语音生成失败: taskId={}", taskId, e);
                result.put("status", "failed");
                result.put("message", e.getMessage());
            }
            redisUtil.set(taskKey, result.toJSONString(), VOICE_TASK_TTL);
        });

        return taskId;
    }

    @Override
    public Result<?> getVoiceTaskResult(String taskId) {
        Object val = redisUtil.get(VOICE_TASK_PREFIX + taskId);
        if (val == null) {
            return Result.error("任务不存在或已过期");
        }
        JSONObject task = JSONObject.parseObject(val.toString());
        String status = task.getString("status");
        if ("success".equals(status)) {
            JSONObject data = new JSONObject();
            data.put("voiceUrl", task.getString("voiceUrl"));
            data.put("fileName", task.getString("fileName"));
            return Result.OK(data);
        }
        if ("failed".equals(status)) {
            return Result.error(task.getString("message"));
        }
        return Result.OK("pending", null);
    }
    //update-end---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------

    @Override
    public List<JSONObject> getVoiceRecords(String userId) {
        String redisKey = REDIS_KEY_PREFIX + userId;
        List<Object> list = redisUtil.lGet(redisKey, 0, -1);
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        return list.stream()
                .map(item -> JSONObject.parseObject(item.toString()))
                .collect(java.util.stream.Collectors.toList());
    }

    @Override
    public boolean deleteVoiceRecord(String userId, String recordId) {
        String redisKey = REDIS_KEY_PREFIX + userId;
        List<Object> list = redisUtil.lGet(redisKey, 0, -1);
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (Object item : list) {
            String json = item.toString();
            JSONObject obj = JSONObject.parseObject(json);
            if (recordId.equals(obj.getString("id"))) {
                redisUtil.lRemove(redisKey, 1, item);
                return true;
            }
        }
        return false;
    }

    @Override
    public AsrStatusVo getAsrStatus() {
        AsrStatusVo vo = new AsrStatusVo();
        AiragModel asrModel = asrModelSelector.selectAsrModel();
        vo.setEnabled(asrModel != null);
        if (asrModel != null) {
            vo.setProvider(asrModel.getProvider());
            vo.setModel(asrModel.getModelName());
        }
        vo.setMaxDurationSec(ASR_MAX_DURATION_SEC);
        vo.setMaxSessionSec(ASR_MAX_SESSION_SEC);
        vo.setMaxSizeMB(ASR_MAX_SIZE_MB);
        vo.setMaxTextLength(ASR_MAX_TEXT_LENGTH);
        vo.setRateLimitPerMin(ASR_RATE_LIMIT_PER_MIN);
        return vo;
    }

    @Override
    public VoiceRecognizeResultVo recognizeSpeech(MultipartFile file, VoiceRecognizeVo params, String userId) {
        String sessionId = params != null ? params.getSessionId() : null;
        if (file == null || file.isEmpty()) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
        }
        if (file.getSize() > ASR_MAX_SIZE_BYTES) {
            throw new VoiceAsrException(41301, "录音过大，请缩短时长");
        }
        byte[] audio;
        try {
            audio = file.getBytes();
        } catch (IOException e) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制", e);
        }
        if (audio.length == 0) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
        }
        if (audio.length > ASR_MAX_SIZE_BYTES) {
            throw new VoiceAsrException(41301, "录音过大，请缩短时长");
        }

        // 1. 音频格式校验：声明格式 + 魔数 + 扩展名综合校验
        String declaredFormat = null;
        if (params != null && params.getFormat() != null && !params.getFormat().isBlank()) {
            declaredFormat = normalizeFormat(params.getFormat());
            if (declaredFormat == null) {
                throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
            }
        }
        String detectedFormat = AudioConverter.detectFormat(audio);
        if (detectedFormat == null) {
            throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
        }
        if (declaredFormat != null && !declaredFormat.equals(detectedFormat)) {
            throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
        }
        String filename = file.getOriginalFilename();
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot >= 0 && dot < filename.length() - 1) {
                String ext = normalizeFormat(filename.substring(dot + 1));
                if (ext != null && !ext.equals(detectedFormat)) {
                    throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
                }
            }
        }

        // 2. WAV 头解析与时长校验
        String format = detectedFormat;
        long durationMs = 0L;
        byte[] normalizedAudio = audio;
        if ("wav".equals(format)) {
            AudioConverter.WavInfo wavInfo = AudioConverter.parseWav(audio);
            if (wavInfo == null) {
                throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
            }
            if (wavInfo.getDataSize() <= 0) {
                throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
            }
            durationMs = wavInfo.getDurationMs();
            validateDuration(durationMs);
            if (!AudioConverter.isStd16kWav(wavInfo)) {
                // 非 16k/单声道/16bit 的 WAV，尝试使用 FFmpeg 规范化；不可用时按原始 WAV 交给上游
                try {
                    byte[] converted = AudioConverter.convertToStdWav(audio, "wav");
                    AudioConverter.WavInfo convertedInfo = AudioConverter.parseWav(converted);
                    if (convertedInfo != null && convertedInfo.getDataSize() > 0) {
                        normalizedAudio = converted;
                        durationMs = convertedInfo.getDurationMs();
                    }
                } catch (VoiceAsrException e) {
                    log.warn("WAV规范化失败，使用原始WAV: sessionId={}, msg={}", sessionId, e.getMessage());
                }
            }
        } else {
            // 非 WAV 降级格式（webm/ogg/mp4）：必须转为 16k/单声道/16bit WAV
            byte[] converted = AudioConverter.convertToStdWav(audio, format);
            AudioConverter.WavInfo convertedInfo = AudioConverter.parseWav(converted);
            if (convertedInfo == null || convertedInfo.getDataSize() <= 0) {
                throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
            }
            normalizedAudio = converted;
            format = "wav";
            durationMs = convertedInfo.getDurationMs();
            validateDuration(durationMs);
        }
        if (durationMs < AudioConverter.MIN_AUDIO_MS) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
        }

        // 3. 限流
        checkAsrRateLimit(userId);

        // 4. 模型选择
        AiragModel asrModel = asrModelSelector.selectAsrModel();
        if (asrModel == null) {
            throw new VoiceAsrException(40401, "语音识别暂未配置，请使用文字输入");
        }
        String apiKey = asrModelSelector.resolveApiKey(asrModel);
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("ASR模型[{}]未配置 apiKey", asrModel.getId());
            throw new VoiceAsrException(40401, "语音识别暂未配置，请使用文字输入");
        }

        // 5. 调用上游识别
        String language = params != null && params.getLanguage() != null && !params.getLanguage().isBlank()
                ? params.getLanguage().trim() : "zh";
        String context = params != null ? params.getContext() : null;
        if (context != null && context.length() > ASR_CONTEXT_MAX_LENGTH) {
            context = context.substring(context.length() - ASR_CONTEXT_MAX_LENGTH);
        }
        SpeechRecognizer.RecognizeResult result;
        try {
            result = speechRecognizer.recognize(normalizedAudio, format, language, context);
        } catch (VoiceAsrException e) {
            log.warn("语音识别失败: code={}, sessionId={}, msg={}", e.getCode(), sessionId, e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("语音识别调用异常: sessionId={}", sessionId, e);
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入", e);
        }

        // 6. 结果规范化
        String text = normalizeAsrText(result != null ? result.getText() : null);
        if (text.isEmpty()) {
            throw new VoiceAsrException(40003, "未识别到有效语音，请靠近麦克风重试");
        }
        boolean truncated = false;
        if (text.length() > ASR_MAX_TEXT_LENGTH) {
            text = text.substring(0, ASR_MAX_TEXT_LENGTH);
            truncated = true;
        }

        VoiceRecognizeResultVo vo = new VoiceRecognizeResultVo();
        vo.setText(text);
        vo.setDurationMs(durationMs);
        vo.setLanguage(language);
        String modelName = result != null && result.getRawModel() != null && !result.getRawModel().isBlank()
                ? result.getRawModel() : asrModel.getModelName();
        vo.setModel(modelName);
        String requestId = result != null ? result.getRequestId() : null;
        vo.setRequestId(requestId);
        vo.setTruncated(truncated);

        log.info("语音识别成功: requestId={}, clientRequestId={}, sessionId={}, segmentIndex={}, model={}, durationMs={}, textLength={}, truncated={}",
                requestId, params != null ? params.getClientRequestId() : null, sessionId,
                params != null ? params.getSegmentIndex() : null, modelName, durationMs, text.length(), truncated);
        return vo;
    }

    /**
     * 规范化前端传入的音频格式，无法识别返回 null
     */
    private String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            return null;
        }
        String value = format.trim().toLowerCase();
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        if ("wave".equals(value)) {
            return "wav";
        }
        if ("m4a".equals(value)) {
            return "mp4";
        }
        return AudioConverter.SUPPORTED_FORMATS.contains(value) ? value : null;
    }

    /**
     * 校验音频时长是否在允许区间内
     */
    private void validateDuration(long durationMs) {
        if (durationMs <= 0) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
        }
        if (durationMs > ASR_MAX_SESSION_SEC * 1000L) {
            throw new VoiceAsrException(40002, "录音无效或过长，请重新录制");
        }
    }

    /**
     * 每用户识别频控：10 次/分钟
     */
    private void checkAsrRateLimit(String userId) {
        String uid = (userId == null || userId.isBlank()) ? "anonymous" : userId;
        String key = ASR_RATE_KEY_PREFIX + uid;
        try {
            Long count = redisTemplate.opsForValue().increment(key, 1);
            if (count == null) {
                return;
            }
            if (count == 1L) {
                redisTemplate.expire(key, 60, TimeUnit.SECONDS);
            }
            if (count > ASR_RATE_LIMIT_PER_MIN) {
                throw new VoiceAsrException(42901, "操作过于频繁，请稍后再试");
            }
        } catch (VoiceAsrException e) {
            throw e;
        } catch (Exception e) {
            log.warn("语音识别限流检查失败，跳过限流: {}", e.getMessage());
        }
    }

    /**
     * 识别文本规范化：去控制字符、合并连续空白，保留标点
     */
    private String normalizeAsrText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\u0000", "");
        text = text.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", "");
        text = text.replaceAll("[ \\t\\u00A0\\u3000]+", " ");
        text = text.replaceAll("\\s*\\n\\s*", "\n");
        return text.trim();
    }

    /**
     * 将语音生成记录存入Redis
     */
    private void saveToRedis(VoiceGenerateVo vo, String fileName, String voiceUrl, LoginUser loginUser) {
        try {
            if (loginUser == null) {
                log.warn("未获取到登录用户，跳过Redis存储");
                return;
            }
            String redisKey = REDIS_KEY_PREFIX + loginUser.getId();

            JSONObject record = new JSONObject();
            record.put("id", UUID.randomUUID().toString().replace("-", ""));
            record.put("content", vo.getContent());
            record.put("voice", vo.getVoice());
            record.put("speed", vo.getSpeed());
            record.put("volume", vo.getVolume());
            record.put("createTime", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            record.put("fileName", fileName);
            record.put("voiceUrl", voiceUrl);

            redisUtil.lSet(redisKey, record.toJSONString());
            log.info("语音记录已存入Redis列表: key={}", redisKey);
        } catch (Exception e) {
            log.warn("语音记录存入Redis失败，不影响主流程", e);
        }
    }
}
