package org.jeecg.modules.airag.voice.asr;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 语音整段识别适配器接口
 */
public interface SpeechRecognizer {

    /**
     * 对整段音频做语音识别
     *
     * @param audio    音频字节（wav 或可被供应商识别的格式）
     * @param format   音频格式：wav / webm / ogg / mp4
     * @param language 语言，默认 zh
     * @param context  会话已有文本/热词，用于纠错上下文，可为空
     * @return 识别结果
     */
    RecognizeResult recognize(byte[] audio, String format, String language, String context);

    /**
     * 识别结果
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    class RecognizeResult {
        /** 识别文本 */
        private String text;
        /** 音频时长（毫秒），适配器无法获取时为 0，由服务层补充 */
        private long durationMs;
        /** 上游请求 ID */
        private String requestId;
        /** 实际使用的模型名称 */
        private String rawModel;
    }
}
