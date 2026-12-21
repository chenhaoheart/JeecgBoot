package org.jeecg.modules.airag.voice;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * 语音模块单元测试公共工具：构造标准/非标准 WAV 字节。
 */
public final class VoiceTestUtils {

    private VoiceTestUtils() {
    }

    /**
     * 构造 PCM WAV 字节（16bit）。
     *
     * @param sampleRate     采样率
     * @param channels       声道数
     * @param bitsPerSample  位深
     * @param durationMs     时长（毫秒）
     */
    public static byte[] buildPcmWav(int sampleRate, int channels, int bitsPerSample, int durationMs) {
        int bytesPerSample = bitsPerSample / 8;
        int blockAlign = channels * bytesPerSample;
        int dataSize = sampleRate * blockAlign * durationMs / 1000;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataSize);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) channels);
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * blockAlign);
        buf.putShort((short) blockAlign);
        buf.putShort((short) bitsPerSample);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataSize);
        for (int i = 0; i < dataSize; i++) {
            buf.put((byte) (i % 251));
        }
        return buf.array();
    }

    /** 标准 16kHz / 单声道 / 16bit WAV */
    public static byte[] buildStd16kWav(int durationMs) {
        return buildPcmWav(16000, 1, 16, durationMs);
    }
}
