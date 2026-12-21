package org.jeecg.modules.airag.voice.exception;

/**
 * 语音识别业务异常，携带对外错误码
 */
public class VoiceAsrException extends RuntimeException {

    private final int code;

    public VoiceAsrException(int code, String message) {
        super(message);
        this.code = code;
    }

    public VoiceAsrException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
