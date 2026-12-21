package org.jeecg.modules.airag.voice.asr;

import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 火山方舟（豆包）语音识别适配器。
 * <p>
 * 协议：WebSocket 二进制协议（v3 bigmodel_nostream），流程为：
 * 建连 -> 发送 full client request（JSON + gzip）-> 分帧发送音频（gzip）-> 最后一帧负序号 -> 读取响应帧并解析 result.text。
 */
@Slf4j
@Component
public class VolcengineAsrAdapter implements SpeechRecognizer {

    private static final byte PROTOCOL_VERSION = 0x01;
    private static final int MSG_CLIENT_FULL_REQUEST = 0b0001;
    private static final int MSG_CLIENT_AUDIO_ONLY_REQUEST = 0b0010;
    private static final int MSG_SERVER_FULL_RESPONSE = 0b1001;
    private static final int MSG_SERVER_ERROR_RESPONSE = 0b1111;
    private static final int FLAG_POS_SEQUENCE = 0b0001;
    private static final int FLAG_NEG_WITH_SEQUENCE = 0b0011;
    private static final int FLAG_LAST_PACKAGE = 0b0010;
    private static final int FLAG_EVENT = 0b0100;
    private static final int SERIALIZATION_JSON = 0b0001;
    private static final int COMPRESSION_GZIP = 0b0001;

    private static final int CHUNK_SIZE = 16 * 1024;
    private static final int CONNECT_TIMEOUT_SECONDS = 10;
    private static final int TOTAL_TIMEOUT_SECONDS = 45;

    @Autowired
    private AsrModelSelector modelSelector;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
            .build();

    @Override
    public RecognizeResult recognize(byte[] audio, String format, String language, String context) {
        AiragModel model = modelSelector.selectAsrModel();
        if (model == null) {
            throw new VoiceAsrException(40401, "语音识别暂未配置，请使用文字输入");
        }
        String apiKey = modelSelector.resolveApiKey(model);
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("ASR模型[{}]未配置 apiKey", model.getId());
            throw new VoiceAsrException(40401, "语音识别暂未配置，请使用文字输入");
        }
        String resourceId = modelSelector.resolveResourceId(model);
        String wsUrl = modelSelector.resolveWsUrl(model);
        String audioFormat = (format == null || format.isBlank()) ? "wav" : format.toLowerCase();

        NetworkAsrException lastNetworkError = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return doRecognize(wsUrl, apiKey, resourceId, audio, audioFormat, context, model.getModelName());
            } catch (VoiceAsrException e) {
                throw e;
            } catch (NetworkAsrException e) {
                lastNetworkError = e;
                log.warn("火山ASR网络异常, attempt={}, url={}, msg={}", attempt, wsUrl, e.getMessage());
            } catch (Exception e) {
                log.error("火山ASR识别异常", e);
                throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入", e);
            }
        }
        throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入", lastNetworkError);
    }

    private RecognizeResult doRecognize(String wsUrl, String apiKey, String resourceId, byte[] audio,
                                        String audioFormat, String context, String modelName) throws Exception {
        String requestId = UUID.randomUUID().toString();
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(TOTAL_TIMEOUT_SECONDS);
        CompletableFuture<RecognizeResult> resultFuture = new CompletableFuture<>();
        AtomicReference<String> latestText = new AtomicReference<>("");

        WebSocket.Listener listener = new WebSocket.Listener() {
            private final ByteArrayOutputStream partial = new ByteArrayOutputStream();

            @Override
            public void onOpen(WebSocket webSocket) {
                webSocket.request(1);
            }

            @Override
            public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                byte[] chunk = new byte[data.remaining()];
                data.get(chunk);
                partial.write(chunk, 0, chunk.length);
                if (last) {
                    byte[] frame = partial.toByteArray();
                    partial.reset();
                    try {
                        handleFrame(frame, latestText, resultFuture, requestId);
                    } catch (VoiceAsrException e) {
                        resultFuture.completeExceptionally(e);
                    } catch (Exception e) {
                        resultFuture.completeExceptionally(new NetworkAsrException("解析响应帧失败: " + e.getMessage(), e));
                    }
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                log.warn("火山ASR收到文本消息, requestId={}, data={}", requestId, data);
                webSocket.request(1);
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                resultFuture.completeExceptionally(new NetworkAsrException("WebSocket错误: " + error.getMessage(), error));
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                if (!resultFuture.isDone()) {
                    String text = latestText.get();
                    if (statusCode == WebSocket.NORMAL_CLOSURE && text != null && !text.isEmpty()) {
                        resultFuture.complete(new RecognizeResult(text, 0L, requestId, modelName));
                    } else {
                        resultFuture.completeExceptionally(new NetworkAsrException(
                                "WebSocket关闭: status=" + statusCode + ", reason=" + reason, null));
                    }
                }
                return null;
            }
        };

        WebSocket webSocket;
        try {
            webSocket = httpClient.newWebSocketBuilder()
                    // 火山方舟 Agent Plan 语音接口使用 X-Api-Key 鉴权（Bearer 方式握手会被拒绝 400）
                    .header("X-Api-Key", apiKey)
                    .header("X-Api-Resource-Id", resourceId)
                    .header("X-Api-Request-Id", requestId)
                    .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
                    .buildAsync(URI.create(wsUrl), listener)
                    .get(CONNECT_TIMEOUT_SECONDS + 2L, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof WebSocketHandshakeException) {
                WebSocketHandshakeException handshake = (WebSocketHandshakeException) cause;
                int status = handshake.getResponse() == null ? -1 : handshake.getResponse().statusCode();
                log.error("火山ASR建连失败, requestId={}, url={}, httpStatus={}", requestId, wsUrl, status);
                if (status == 401 || status == 403) {
                    throw new VoiceAsrException(50201, "语音识别服务鉴权失败，请检查模型配置");
                }
                throw new NetworkAsrException("WebSocket握手失败, status=" + status, handshake);
            }
            if (cause instanceof HttpTimeoutException || cause instanceof TimeoutException) {
                throw new VoiceAsrException(50401, "语音识别服务暂不可用，请重试或文字输入");
            }
            throw new NetworkAsrException("WebSocket建连失败: " + e.getMessage(), cause);
        } catch (TimeoutException e) {
            throw new VoiceAsrException(50401, "语音识别服务暂不可用，请重试或文字输入");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入");
        }

        try {
            byte[] fullRequest = buildFullClientRequest(audioFormat, context);
            webSocket.sendBinary(ByteBuffer.wrap(fullRequest), true).get(10, TimeUnit.SECONDS);

            // full client request 已占用序号 1，音频帧从 2 开始递增
            int seq = 2;
            for (int offset = 0; offset < audio.length; offset += CHUNK_SIZE) {
                int len = Math.min(CHUNK_SIZE, audio.length - offset);
                boolean isLast = offset + len >= audio.length;
                byte[] segment = new byte[len];
                System.arraycopy(audio, offset, segment, 0, len);
                byte[] frame = buildAudioFrame(seq, segment, isLast);
                webSocket.sendBinary(ByteBuffer.wrap(frame), true).get(10, TimeUnit.SECONDS);
                if (!isLast) {
                    seq++;
                }
            }

            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                throw new TimeoutException("ASR request timeout");
            }
            RecognizeResult result = resultFuture.get(remainingNanos, TimeUnit.NANOSECONDS);
            try {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
            } catch (Exception ignored) {
            }
            if (result.getRequestId() == null) {
                result.setRequestId(requestId);
            }
            if (result.getRawModel() == null) {
                result.setRawModel(modelName);
            }
            return result;
        } catch (VoiceAsrException e) {
            abortQuietly(webSocket);
            throw e;
        } catch (TimeoutException e) {
            abortQuietly(webSocket);
            throw new VoiceAsrException(50401, "语音识别服务暂不可用，请重试或文字输入", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abortQuietly(webSocket);
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入", e);
        } catch (ExecutionException e) {
            abortQuietly(webSocket);
            Throwable cause = e.getCause();
            if (cause instanceof VoiceAsrException) {
                throw (VoiceAsrException) cause;
            }
            if (cause instanceof NetworkAsrException) {
                throw (NetworkAsrException) cause;
            }
            throw new NetworkAsrException("火山ASR请求异常: " + (cause == null ? e.getMessage() : cause.getMessage()), cause);
        } catch (Exception e) {
            abortQuietly(webSocket);
            throw new NetworkAsrException("火山ASR请求异常: " + e.getMessage(), e);
        }
    }

    /**
     * 解析服务端响应帧
     */
    private void handleFrame(byte[] msg, AtomicReference<String> latestText,
                             CompletableFuture<RecognizeResult> resultFuture, String requestId) {
        if (msg.length < 4) {
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入");
        }
        int headerSize = (msg[0] & 0x0F) * 4;
        int messageType = (msg[1] >> 4) & 0x0F;
        int flags = msg[1] & 0x0F;
        int serialization = (msg[2] >> 4) & 0x0F;
        int compression = msg[2] & 0x0F;
        int pos = headerSize;
        if (pos > msg.length) {
            return;
        }
        if ((flags & 0x01) != 0) {
            pos += 4;
        }
        if ((flags & FLAG_EVENT) != 0) {
            pos += 4;
        }
        boolean isLast = (flags & FLAG_LAST_PACKAGE) != 0;

        if (messageType == MSG_SERVER_ERROR_RESPONSE) {
            if (pos + 8 > msg.length) {
                log.error("火山ASR错误帧长度异常, requestId={}", requestId);
                throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入");
            }
            int code = readIntBE(msg, pos);
            pos += 4;
            long payloadSize = readUInt32BE(msg, pos);
            pos += 4;
            byte[] payload = slicePayload(msg, pos, payloadSize);
            String payloadText = decodePayload(payload, serialization, compression);
            log.error("火山ASR返回错误帧, requestId={}, code={}, payload={}", requestId, code, payloadText);
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入");
        }
        if (messageType != MSG_SERVER_FULL_RESPONSE) {
            return;
        }
        if (pos + 4 > msg.length) {
            return;
        }
        long payloadSize = readUInt32BE(msg, pos);
        pos += 4;
        byte[] payload = slicePayload(msg, pos, payloadSize);
        if (payload.length == 0) {
            if (isLast) {
                resultFuture.complete(new RecognizeResult(latestText.get(), 0L, requestId, null));
            }
            return;
        }
        String jsonText = decodePayload(payload, serialization, compression);
        if (jsonText.isEmpty()) {
            return;
        }
        JSONObject json;
        try {
            json = JSONObject.parseObject(jsonText);
        } catch (Exception e) {
            log.warn("火山ASR响应JSON解析失败, requestId={}, msg={}", requestId, e.getMessage());
            return;
        }
        if (json == null) {
            return;
        }
        JSONObject resultObj = json.getJSONObject("result");
        if (resultObj != null) {
            String text = resultObj.getString("text");
            if (text != null && !text.isEmpty()) {
                latestText.set(text);
            }
        }
        if (isLast) {
            resultFuture.complete(new RecognizeResult(latestText.get(), 0L, requestId, null));
        }
    }

    private byte[] slicePayload(byte[] msg, int pos, long payloadSize) {
        if (pos >= msg.length) {
            return new byte[0];
        }
        int size = (int) Math.min(payloadSize, msg.length - pos);
        byte[] payload = new byte[size];
        System.arraycopy(msg, pos, payload, 0, size);
        return payload;
    }

    private String decodePayload(byte[] payload, int serialization, int compression) {
        try {
            byte[] data = payload;
            if (compression == COMPRESSION_GZIP) {
                data = gunzip(payload);
            }
            if (serialization == SERIALIZATION_JSON) {
                return new String(data, StandardCharsets.UTF_8);
            }
            return new String(data, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("火山ASR响应解压失败: {}", e.getMessage());
            return "";
        }
    }

    /**
     * 构造 full client request 帧
     */
    private byte[] buildFullClientRequest(String audioFormat, String context) throws IOException {
        JSONObject payload = new JSONObject();
        JSONObject user = new JSONObject();
        user.put("uid", "jeecg");
        payload.put("user", user);

        JSONObject audio = new JSONObject();
        audio.put("format", audioFormat);
        audio.put("codec", "raw");
        audio.put("rate", 16000);
        audio.put("bits", 16);
        audio.put("channel", 1);
        payload.put("audio", audio);

        JSONObject request = new JSONObject();
        request.put("model_name", "bigmodel");
        request.put("enable_itn", true);
        request.put("enable_punc", true);
        request.put("enable_ddc", true);
        request.put("show_utterances", false);
        request.put("result_type", "full");
        request.put("enable_nonstream", false);
        if (context != null && !context.isBlank()) {
            request.put("context", context);
        }
        payload.put("request", request);

        byte[] compressed = gzip(payload.toJSONString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(buildHeader(MSG_CLIENT_FULL_REQUEST, FLAG_POS_SEQUENCE));
        writeIntBE(out, 1);
        writeIntBE(out, compressed.length);
        out.write(compressed);
        return out.toByteArray();
    }

    /**
     * 构造音频帧：最后一帧使用负序号 + last 标记
     */
    private byte[] buildAudioFrame(int seq, byte[] segment, boolean isLast) throws IOException {
        byte[] compressed = gzip(segment);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (isLast) {
            out.write(buildHeader(MSG_CLIENT_AUDIO_ONLY_REQUEST, FLAG_NEG_WITH_SEQUENCE));
            writeIntBE(out, -seq);
        } else {
            out.write(buildHeader(MSG_CLIENT_AUDIO_ONLY_REQUEST, FLAG_POS_SEQUENCE));
            writeIntBE(out, seq);
        }
        writeIntBE(out, compressed.length);
        out.write(compressed);
        return out.toByteArray();
    }

    private byte[] buildHeader(int messageType, int flags) {
        return new byte[]{
                (byte) ((PROTOCOL_VERSION << 4) | 1),
                (byte) ((messageType << 4) | flags),
                (byte) ((SERIALIZATION_JSON << 4) | COMPRESSION_GZIP),
                0x00
        };
    }

    private static void writeIntBE(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static long readUInt32BE(byte[] data, int offset) {
        return readIntBE(data, offset) & 0xFFFFFFFFL;
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bos)) {
            gzip.write(data);
        }
        return bos.toByteArray();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return gzip.readAllBytes();
        }
    }

    private void abortQuietly(WebSocket webSocket) {
        try {
            webSocket.abort();
        } catch (Exception ignored) {
        }
    }

    /**
     * 网络类异常：允许重试一次
     */
    private static class NetworkAsrException extends Exception {
        NetworkAsrException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
