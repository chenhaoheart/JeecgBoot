package org.jeecg.modules.airag.voice.asr;

import org.jeecg.modules.airag.voice.VoiceTestUtils;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AudioConverter 单元测试：格式识别、WAV 解析、标准性判断与 FFmpeg 降级路径。
 */
class AudioConverterTest {

    @Test
    void detectFormatByMagic() {
        byte[] wav = VoiceTestUtils.buildStd16kWav(300);
        assertEquals("wav", AudioConverter.detectFormat(wav));

        byte[] webm = new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 1, 2, 3};
        assertEquals("webm", AudioConverter.detectFormat(webm));

        byte[] ogg = "OggS".getBytes(StandardCharsets.US_ASCII);
        assertEquals("ogg", AudioConverter.detectFormat(ogg));

        byte[] mp4 = new byte[12];
        mp4[4] = 'f';
        mp4[5] = 't';
        mp4[6] = 'y';
        mp4[7] = 'p';
        assertEquals("mp4", AudioConverter.detectFormat(mp4));
    }

    @Test
    void detectFormatUnknownAndTooShort() {
        assertNull(AudioConverter.detectFormat(null));
        assertNull(AudioConverter.detectFormat(new byte[]{1, 2, 3}));
        assertNull(AudioConverter.detectFormat("hello world".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void parseStd16kWav() {
        byte[] wav = VoiceTestUtils.buildStd16kWav(1000);
        AudioConverter.WavInfo info = AudioConverter.parseWav(wav);
        assertNotNull(info);
        assertEquals(1, info.getAudioFormat());
        assertEquals(1, info.getChannels());
        assertEquals(16000, info.getSampleRate());
        assertEquals(16, info.getBitsPerSample());
        assertEquals(1000L, info.getDurationMs());
        assertTrue(AudioConverter.isStd16kWav(info));
    }

    @Test
    void parseNonStandardWavIsNotStd16k() {
        AudioConverter.WavInfo info = AudioConverter.parseWav(VoiceTestUtils.buildPcmWav(8000, 2, 16, 500));
        assertNotNull(info);
        assertFalse(AudioConverter.isStd16kWav(info));
    }

    @Test
    void parseWavRejectsBadInput() {
        assertNull(AudioConverter.parseWav(null));
        assertNull(AudioConverter.parseWav(new byte[10]));
        assertNull(AudioConverter.parseWav("not a wav file at all........".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void convertToStdWavEitherSucceedsOrFailsWith40001() {
        byte[] nonStd = VoiceTestUtils.buildPcmWav(8000, 1, 16, 500);
        try {
            byte[] converted = AudioConverter.convertToStdWav(nonStd, "wav");
            AudioConverter.WavInfo info = AudioConverter.parseWav(converted);
            assertTrue(AudioConverter.isStd16kWav(info), "FFmpeg 可用时应转为标准 16k 单声道 16bit WAV");
        } catch (VoiceAsrException e) {
            // 环境无 FFmpeg 时应明确返回“格式不支持”，而不是裸异常
            assertEquals(40001, e.getCode());
        }
    }
}
