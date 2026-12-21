package org.jeecg.modules.airag.voice.service;

import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.voice.asr.AsrModelSelector;
import org.jeecg.modules.airag.voice.asr.SpeechRecognizer;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.jeecg.modules.airag.voice.service.impl.VoiceServiceImpl;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeResultVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeVo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * VoiceServiceImpl 语音识别编排单元测试：校验、错误码、限流、模型选择、结果规范化与截断。
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class VoiceServiceImplTest {

    @Mock
    private SpeechRecognizer speechRecognizer;

    @Mock
    private AsrModelSelector asrModelSelector;

    @Mock
    private RedisTemplate redisTemplate;

    @Mock
    private ValueOperations valueOps;

    @InjectMocks
    private VoiceServiceImpl voiceService;

    private static AiragModel asrModel() {
        AiragModel m = new AiragModel();
        m.setId("asr-1");
        m.setModelName("doubao-seed-asr-2.0");
        m.setCredential("{\"apiKey\":\"key-1\",\"resourceId\":\"volc.seedasr.sauc.duration\"}");
        return m;
    }

    private static MockMultipartFile multipart(byte[] bytes) {
        return new MockMultipartFile("file", "voice.wav", "audio/wav", bytes);
    }

    private static VoiceRecognizeVo params(String format) {
        VoiceRecognizeVo vo = new VoiceRecognizeVo();
        vo.setFormat(format);
        vo.setSessionId("s-1");
        return vo;
    }

    private void stubRateLimit(long count) {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString(), anyLong())).thenReturn(count);
    }

    @Test
    void nullFileReturns40002() {
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(null, params("wav"), "u1"));
        assertEquals(40002, e.getCode());
    }

    @Test
    void oversizeFileReturns41301() {
        byte[] big = new byte[11 * 1024 * 1024];
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(big), params("wav"), "u1"));
        assertEquals(41301, e.getCode());
    }

    @Test
    void invalidMagicReturns40001() {
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart("not-audio".getBytes()), params("wav"), "u1"));
        assertEquals(40001, e.getCode());
    }

    @Test
    void declaredFormatMismatchReturns40001() {
        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(wav), params("webm"), "u1"));
        assertEquals(40001, e.getCode());
    }

    @Test
    void tooShortWavReturns40002() {
        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(100);
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1"));
        assertEquals(40002, e.getCode());
    }

    @Test
    void nonWavWithoutFfmpegReturns40001() {
        // EBML 魔数但内容非法：无 FFmpeg 时明确报“格式不支持”；有 FFmpeg 也会因内容损坏转码失败返回 40001
        byte[] fakeWebm = new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x02, 0x03, 0x04};
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(fakeWebm), params("webm"), "u1"));
        assertEquals(40001, e.getCode());
    }

    @Test
    void rateLimitExceededReturns42901() {
        stubRateLimit(11L);
        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1"));
        assertEquals(42901, e.getCode());
    }

    @Test
    void noAsrModelReturns40401() {
        stubRateLimit(1L);
        when(asrModelSelector.selectAsrModel()).thenReturn(null);
        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1"));
        assertEquals(40401, e.getCode());
    }

    @Test
    void recognizeSuccess() {
        stubRateLimit(1L);
        AiragModel model = asrModel();
        when(asrModelSelector.selectAsrModel()).thenReturn(model);
        when(asrModelSelector.resolveApiKey(model)).thenReturn("key-1");
        when(speechRecognizer.recognize(any(byte[].class), eq("wav"), eq("zh"), any()))
                .thenReturn(new SpeechRecognizer.RecognizeResult("你好 世界", 1000L, "req-1", "doubao-seed-asr-2.0"));

        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceRecognizeResultVo result = voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1");

        assertEquals("你好 世界", result.getText());
        assertEquals(1000L, result.getDurationMs());
        assertEquals("zh", result.getLanguage());
        assertEquals("req-1", result.getRequestId());
        assertEquals("doubao-seed-asr-2.0", result.getModel());
    }

    @Test
    void blankTextReturns40003() {
        stubRateLimit(1L);
        AiragModel model = asrModel();
        when(asrModelSelector.selectAsrModel()).thenReturn(model);
        when(asrModelSelector.resolveApiKey(model)).thenReturn("key-1");
        when(speechRecognizer.recognize(any(byte[].class), anyString(), anyString(), any()))
                .thenReturn(new SpeechRecognizer.RecognizeResult("   ", 1000L, "req-2", "doubao-seed-asr-2.0"));

        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceAsrException e = org.junit.jupiter.api.Assertions.assertThrows(VoiceAsrException.class,
                () -> voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1"));
        assertEquals(40003, e.getCode());
    }

    @Test
    void overlongTextIsTruncatedTo4000() {
        stubRateLimit(1L);
        AiragModel model = asrModel();
        when(asrModelSelector.selectAsrModel()).thenReturn(model);
        when(asrModelSelector.resolveApiKey(model)).thenReturn("key-1");
        String raw = "字".repeat(4500);
        when(speechRecognizer.recognize(any(byte[].class), anyString(), anyString(), any()))
                .thenReturn(new SpeechRecognizer.RecognizeResult(raw, 1000L, "req-3", "doubao-seed-asr-2.0"));

        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        VoiceRecognizeResultVo result = voiceService.recognizeSpeech(multipart(wav), params("wav"), "u1");
        assertEquals(4000, result.getText().length());
        assertTrue(result.isTruncated());
    }

    @Test
    void contextIsTruncatedTo2000() {
        stubRateLimit(1L);
        AiragModel model = asrModel();
        when(asrModelSelector.selectAsrModel()).thenReturn(model);
        when(asrModelSelector.resolveApiKey(model)).thenReturn("key-1");
        when(speechRecognizer.recognize(any(byte[].class), anyString(), anyString(), any()))
                .thenReturn(new SpeechRecognizer.RecognizeResult("识别结果", 1000L, "req-4", "doubao-seed-asr-2.0"));

        VoiceRecognizeVo p = params("wav");
        p.setContext("a".repeat(3000));
        byte[] wav = org.jeecg.modules.airag.voice.VoiceTestUtils.buildStd16kWav(1000);
        voiceService.recognizeSpeech(multipart(wav), p, "u1");

        ArgumentCaptor<String> contextCaptor = ArgumentCaptor.forClass(String.class);
        verify(speechRecognizer).recognize(any(byte[].class), eq("wav"), eq("zh"), contextCaptor.capture());
        assertEquals(2000, contextCaptor.getValue().length());
    }
}
