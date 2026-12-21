package org.jeecg.modules.airag.voice.asr;

import com.alibaba.fastjson2.JSONObject;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 火山方舟 ASR 适配器单元测试：
 * 1) 未配置模型 / apiKey 的错误码；2) bigmodel_nostream 二进制协议帧编码；3) 服务端响应帧解析。
 */
@ExtendWith(MockitoExtension.class)
class VolcengineAsrAdapterTest {

    @Mock
    private AsrModelSelector modelSelector;

    @InjectMocks
    private VolcengineAsrAdapter adapter;

    private static AiragModel asrModel(String apiKey) {
        AiragModel m = new AiragModel();
        m.setId("asr-1");
        m.setModelName("doubao-seed-asr-2.0");
        m.setCredential("{\"apiKey\":\"" + apiKey + "\",\"resourceId\":\"volc.seedasr.sauc.duration\"}");
        m.setBaseUrl("wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_nostream");
        return m;
    }

    @Test
    void recognizeWithoutModelReturns40401() {
        when(modelSelector.selectAsrModel()).thenReturn(null);
        VoiceAsrException e = assertThrows(VoiceAsrException.class,
                () -> adapter.recognize(new byte[10], "wav", "zh", null));
        assertEquals(40401, e.getCode());
    }

    @Test
    void recognizeWithoutApiKeyReturns40401() {
        when(modelSelector.selectAsrModel()).thenReturn(asrModel(""));
        when(modelSelector.resolveApiKey(org.mockito.ArgumentMatchers.any())).thenReturn("");
        VoiceAsrException e = assertThrows(VoiceAsrException.class,
                () -> adapter.recognize(new byte[10], "wav", "zh", null));
        assertEquals(40401, e.getCode());
    }

    @Test
    void fullClientRequestFrameProtocol() throws Exception {
        Method m = declaredMethod("buildFullClientRequest", String.class, String.class);
        byte[] frame = (byte[]) m.invoke(adapter, "wav", "前文内容");

        // header: version|1, (messageType=1)|flag=1, (serialization=1)|(compression=1), 0
        assertEquals(0x11, frame[0] & 0xFF);
        assertEquals((1 << 4) | 1, frame[1] & 0xFF);
        assertEquals((1 << 4) | 1, frame[2] & 0xFF);
        assertEquals(0x00, frame[3] & 0xFF);
        assertEquals(1, readIntBE(frame, 4));

        int payloadSize = (int) readUInt32BE(frame, 8);
        String json = new String(gunzip(slice(frame, 12, payloadSize)), StandardCharsets.UTF_8);
        JSONObject root = JSONObject.parseObject(json);
        assertEquals("jeecg", root.getJSONObject("user").getString("uid"));
        JSONObject audio = root.getJSONObject("audio");
        assertEquals("wav", audio.getString("format"));
        assertEquals(16000, audio.getIntValue("rate"));
        assertEquals(16, audio.getIntValue("bits"));
        assertEquals(1, audio.getIntValue("channel"));
        JSONObject request = root.getJSONObject("request");
        assertEquals("bigmodel", request.getString("model_name"));
        assertTrue(request.getBooleanValue("enable_itn"));
        assertTrue(request.getBooleanValue("enable_punc"));
        assertTrue(request.getBooleanValue("enable_ddc"));
        assertEquals("前文内容", request.getString("context"));
    }

    @Test
    void audioFramePositiveSequence() throws Exception {
        Method m = declaredMethod("buildAudioFrame", int.class, byte[].class, boolean.class);
        byte[] pcm = "hello-pcm".getBytes(StandardCharsets.US_ASCII);

        byte[] frame = (byte[]) m.invoke(adapter, 2, pcm, false);
        assertEquals((2 << 4) | 1, frame[1] & 0xFF);
        assertEquals(2, readIntBE(frame, 4));
        int payloadSize = (int) readUInt32BE(frame, 8);
        assertArrayEquals(pcm, gunzip(slice(frame, 12, payloadSize)));
    }

    @Test
    void audioFrameLastUsesNegativeSequence() throws Exception {
        Method m = declaredMethod("buildAudioFrame", int.class, byte[].class, boolean.class);
        byte[] pcm = "tail".getBytes(StandardCharsets.US_ASCII);

        byte[] frame = (byte[]) m.invoke(adapter, 5, pcm, true);
        // 末帧：负序号 + last flag（0b0011）
        assertEquals((2 << 4) | 0b0011, frame[1] & 0xFF);
        assertEquals(-5, readIntBE(frame, 4));
        int payloadSize = (int) readUInt32BE(frame, 8);
        assertArrayEquals(pcm, gunzip(slice(frame, 12, payloadSize)));
    }

    @Test
    void parsesServerTextResponseFrame() throws Exception {
        Method m = declaredMethod("handleFrame", byte[].class, AtomicReference.class,
                CompletableFuture.class, String.class);

        byte[] payload = gzip("{\"result\":{\"text\":\"你好，世界\"}}".getBytes(StandardCharsets.UTF_8));
        byte[] frame = serverFrame(0b1001, 0b0011, 10, payload);

        CompletableFuture<SpeechRecognizer.RecognizeResult> future = new CompletableFuture<>();
        AtomicReference<String> latest = new AtomicReference<>("");
        m.invoke(adapter, frame, latest, future, "req-1");

        SpeechRecognizer.RecognizeResult result = future.get(1, TimeUnit.SECONDS);
        assertEquals("你好，世界", result.getText());
        assertEquals("req-1", result.getRequestId());
        assertEquals("你好，世界", latest.get());
    }

    @Test
    void serverErrorFrameCompletesExceptionally() throws Exception {
        Method m = declaredMethod("handleFrame", byte[].class, AtomicReference.class,
                CompletableFuture.class, String.class);

        byte[] payload = gzip("{\"message\":\"invalid audio\"}".getBytes(StandardCharsets.UTF_8));
        byte[] frame = serverErrorFrame(45000001, payload);

        CompletableFuture<SpeechRecognizer.RecognizeResult> future = new CompletableFuture<>();
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> m.invoke(adapter, frame, new AtomicReference<>(""), future, "req-2"));
        Throwable cause = thrown.getCause();
        assertTrue(cause instanceof VoiceAsrException);
        assertEquals(50201, ((VoiceAsrException) cause).getCode());
    }

    // ---------- helpers ----------

    private static Method declaredMethod(String name, Class<?>... types) throws NoSuchMethodException {
        Method method = VolcengineAsrAdapter.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    /** 构造服务端响应帧：header + 可选序号 + payload 长度 + payload */
    private static byte[] serverFrame(int messageType, int flags, int seq, byte[] payload) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x11);
        out.write((messageType << 4) | flags);
        out.write(0x11);
        out.write(0x00);
        if ((flags & 0x01) != 0) {
            writeIntBE(out, seq);
        }
        writeIntBE(out, payload.length);
        out.write(payload);
        return out.toByteArray();
    }

    /** 构造服务端错误帧（type=15）：header + 序号 + code + payload 长度 + payload */
    private static byte[] serverErrorFrame(int code, byte[] payload) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x11);
        out.write((0b1111 << 4) | 0b0001);
        out.write(0x11);
        out.write(0x00);
        writeIntBE(out, 1);
        writeIntBE(out, code);
        writeIntBE(out, payload.length);
        out.write(payload);
        return out.toByteArray();
    }

    private static void writeIntBE(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private static long readUInt32BE(byte[] data, int offset) {
        return readIntBE(data, offset) & 0xFFFFFFFFL;
    }

    private static byte[] slice(byte[] data, int offset, int length) {
        byte[] out = new byte[length];
        System.arraycopy(data, offset, out, 0, length);
        return out;
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bos)) {
            gzip.write(data);
        }
        return bos.toByteArray();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return gzip.readAllBytes();
        }
    }
}
