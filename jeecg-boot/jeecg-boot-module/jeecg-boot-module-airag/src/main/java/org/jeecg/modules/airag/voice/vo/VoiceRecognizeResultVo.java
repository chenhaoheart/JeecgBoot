package org.jeecg.modules.airag.voice.vo;

import lombok.Data;

/**
 * 语音整段识别结果
 */
@Data
public class VoiceRecognizeResultVo {

    /**
     * 识别文本
     */
    private String text;

    /**
     * 音频时长（毫秒）
     */
    private long durationMs;

    /**
     * 语言
     */
    private String language;

    /**
     * 实际使用的模型
     */
    private String model;

    /**
     * 请求追踪 ID
     */
    private String requestId;

    /**
     * 结果是否因超过输入上限被截断
     */
    private boolean truncated;
}
