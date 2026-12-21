package org.jeecg.modules.airag.voice.asr;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 语音音频格式校验、WAV 解析与 FFmpeg 转码工具
 */
@Slf4j
public class AudioConverter {

    public static final List<String> SUPPORTED_FORMATS = Arrays.asList("wav", "webm", "ogg", "mp4");

    /** 最短有效音频时长（毫秒），低于该值视为无效音频 */
    public static final long MIN_AUDIO_MS = 200L;

    private AudioConverter() {
    }

    /**
     * WAV 关键信息
     */
    @Data
    public static class WavInfo {
        private int audioFormat;
        private int channels;
        private int sampleRate;
        private int bitsPerSample;
        private long dataSize;
        private long durationMs;
    }

    /**
     * 通过魔数识别音频格式，无法识别返回 null
     */
    public static String detectFormat(byte[] data) {
        if (data == null || data.length < 4) {
            return null;
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E') {
            return "wav";
        }
        if (data.length >= 4 && (data[0] & 0xFF) == 0x1A && (data[1] & 0xFF) == 0x45
                && (data[2] & 0xFF) == 0xDF && (data[3] & 0xFF) == 0xA3) {
            return "webm";
        }
        if (data.length >= 4 && data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S') {
            return "ogg";
        }
        if (data.length >= 12 && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            return "mp4";
        }
        return null;
    }

    /**
     * 解析 WAV 头信息，解析失败返回 null
     */
    public static WavInfo parseWav(byte[] data) {
        if (data == null || data.length < 44) {
            return null;
        }
        if (!(data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E')) {
            return null;
        }
        WavInfo info = new WavInfo();
        boolean hasFmt = false;
        boolean hasData = false;
        int pos = 12;
        while (pos + 8 <= data.length) {
            String chunkId = new String(data, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
            long chunkSize = readUInt32LE(data, pos + 4);
            int contentPos = pos + 8;
            if ("fmt ".equals(chunkId)) {
                if (contentPos + 16 > data.length) {
                    return null;
                }
                info.setAudioFormat(readUInt16LE(data, contentPos));
                info.setChannels(readUInt16LE(data, contentPos + 2));
                info.setSampleRate((int) readUInt32LE(data, contentPos + 4));
                info.setBitsPerSample(readUInt16LE(data, contentPos + 14));
                hasFmt = true;
            } else if ("data".equals(chunkId)) {
                long available = data.length - contentPos;
                info.setDataSize(Math.min(chunkSize <= 0 ? available : chunkSize, available));
                hasData = true;
                break;
            }
            long next = contentPos + chunkSize + (chunkSize % 2);
            if (next <= pos || next > data.length) {
                break;
            }
            pos = (int) next;
        }
        if (!hasFmt || !hasData || info.getSampleRate() <= 0 || info.getChannels() <= 0 || info.getBitsPerSample() <= 0) {
            return null;
        }
        int bytesPerFrame = info.getChannels() * (info.getBitsPerSample() / 8);
        if (bytesPerFrame <= 0) {
            return null;
        }
        info.setDurationMs(info.getDataSize() * 1000L / ((long) info.getSampleRate() * bytesPerFrame));
        return info;
    }

    /**
     * 是否为标准的 16kHz / 16bit / 单声道 PCM WAV
     */
    public static boolean isStd16kWav(WavInfo info) {
        return info != null && info.getAudioFormat() == 1 && info.getChannels() == 1
                && info.getSampleRate() == 16000 && info.getBitsPerSample() == 16;
    }

    /**
     * 使用 FFmpeg 将任意音频转为 16kHz / 单声道 / 16bit WAV。
     * 临时文件仅在系统临时目录生成，并在 finally 中删除。
     */
    public static byte[] convertToStdWav(byte[] audio, String format) {
        String ext = (format == null || format.isBlank()) ? "bin" : format.toLowerCase();
        Path dir = null;
        Path input = null;
        Path output = null;
        try {
            dir = Files.createTempDirectory("airag-voice-");
            input = dir.resolve("input." + ext);
            output = dir.resolve("output.wav");
            Files.write(input, audio);
            Process process = startFfmpeg(input, output);
            boolean finished = process.waitFor(20, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入");
            }
            if (process.exitValue() != 0 || !Files.exists(output)) {
                byte[] err = process.getInputStream().readAllBytes();
                log.warn("FFmpeg 音频转码失败, format={}, exit={}, msg={}", format, process.exitValue(),
                        new String(err, java.nio.charset.StandardCharsets.UTF_8));
                throw new VoiceAsrException(40001, "录音格式不支持，请重新录制");
            }
            return Files.readAllBytes(output);
        } catch (VoiceAsrException e) {
            throw e;
        } catch (IOException e) {
            log.warn("FFmpeg 不可用或音频转码失败, format={}, msg={}", format, e.getMessage());
            throw new VoiceAsrException(40001, "录音格式不支持，请重新录制", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VoiceAsrException(50201, "语音识别服务暂不可用，请重试或文字输入", e);
        } finally {
            deleteQuietly(input);
            deleteQuietly(output);
            deleteQuietly(dir);
        }
    }

    /**
     * 启动 FFmpeg：依次尝试 FFMPEG_PATH、ffmpeg、ffmpeg.exe，兼容 Windows / Linux
     */
    private static Process startFfmpeg(Path input, Path output) throws IOException {
        List<String> candidates = new java.util.ArrayList<>();
        String envPath = System.getenv("FFMPEG_PATH");
        if (envPath != null && !envPath.isBlank()) {
            candidates.add(envPath.trim());
        }
        candidates.add("ffmpeg");
        candidates.add("ffmpeg.exe");
        IOException lastError = null;
        for (String executable : candidates) {
            try {
                List<String> cmd = Arrays.asList(
                        executable, "-v", "error", "-y", "-i", input.toString(),
                        "-acodec", "pcm_s16le", "-ac", "1", "-ar", "16000", "-f", "wav", output.toString()
                );
                return new ProcessBuilder(cmd).redirectErrorStream(true).start();
            } catch (IOException e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError : new IOException("ffmpeg not found");
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
        }
    }

    private static int readUInt16LE(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static long readUInt32LE(byte[] data, int offset) {
        return ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
    }
}
