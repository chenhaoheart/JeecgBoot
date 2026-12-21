package org.jeecg.modules.airag.voice.vo;

import lombok.Data;

import java.util.Arrays;
import java.util.List;

/**
 * 语音识别能力与限制探测结果
 */
@Data
public class AsrStatusVo {

    /**
     * 是否已配置可用的语音识别模型
     */
    private boolean enabled;

    /**
     * 模型供应者，如 VOLCENGINE_VOICE
     */
    private String provider;

    /**
     * ASR 模型名称
     */
    private String model;

    /**
     * 单次录音最长时长（秒）
     */
    private int maxDurationSec = 60;

    /**
     * 单语音会话累计最长时长（秒）
     */
    private int maxSessionSec = 120;

    /**
     * 单文件大小上限（MB）
     */
    private int maxSizeMB = 10;

    /**
     * 输入框文本上限（字）
     */
    private int maxTextLength = 4000;

    /**
     * 每用户每分钟识别次数上限
     */
    private int rateLimitPerMin = 10;

    /**
     * 支持的音频格式
     */
    private List<String> formats = Arrays.asList("wav", "webm", "ogg", "mp4");
}
