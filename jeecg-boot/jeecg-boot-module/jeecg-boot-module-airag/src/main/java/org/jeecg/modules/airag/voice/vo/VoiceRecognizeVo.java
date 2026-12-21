package org.jeecg.modules.airag.voice.vo;

import lombok.Data;

/**
 * 语音整段识别请求参数（不含音频文件本身）
 */
@Data
public class VoiceRecognizeVo {

    /**
     * 音频格式：wav / webm / ogg / mp4
     */
    private String format;

    /**
     * 语言，默认 zh
     */
    private String language;

    /**
     * 会话已有文本/热词，用于纠错上下文
     */
    private String context;

    /**
     * 语音会话 ID（日志追踪）
     */
    private String sessionId;

    /**
     * 第几次续录（日志追踪）
     */
    private Integer segmentIndex;

    /**
     * 业务上下文：应用 ID
     */
    private String appId;

    /**
     * 业务上下文：会话 ID
     */
    private String conversationId;

    /**
     * 链路追踪/幂等 ID
     */
    private String clientRequestId;
}
