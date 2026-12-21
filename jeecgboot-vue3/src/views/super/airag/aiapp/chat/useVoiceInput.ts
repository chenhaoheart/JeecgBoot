import { computed, h, nextTick, reactive, ref, watch, Ref } from 'vue';
import { message } from 'ant-design-vue';
import {
  clearAsrStatusCache,
  getAsrStatusCached,
  recognizeSpeech,
  VoiceApiError,
  VoiceRecognizeResult,
} from './voice.api';

export type VoiceState = 'idle' | 'requesting' | 'recording' | 'processing';

export interface VoiceSession {
  id: string;
  /** 会话文本在 prompt 中的起始下标 */
  start: number;
  /** 结束下标 */
  end: number;
  /** 最近一次整段识别结果（= prompt.slice(start, end)） */
  text: string;
  /** 已累计音频时长（毫秒） */
  durationMs: number;
  /** 已录制段数 */
  segmentCount: number;
}

export interface UseVoiceInputOptions {
  prompt: Ref<string>;
  loading: Ref<boolean>;
  getInputEl: () => HTMLTextAreaElement | null | undefined;
  getContext?: () => { appId?: string; conversationId?: string };
}

const DEFAULT_LIMITS = {
  maxDurationSec: 60,
  maxSessionSec: 120,
  maxSizeMB: 10,
  maxTextLength: 4000,
  rateLimitPerMin: 10,
};

const MIN_PRESS_MS = 300;
const RETRY_WINDOW_MS = 30000;
const UNDO_WINDOW_MS = 5000;
const RATE_LIMIT_COOLDOWN_MS = 30000;

const WORKLET_CODE = `
class VoicePcmCaptureProcessor extends AudioWorkletProcessor {
  process(inputs, outputs) {
    const input = inputs[0];
    if (input && input[0] && input[0].length) {
      this.port.postMessage(input[0].slice());
    }
    const output = outputs[0];
    if (output) {
      for (let c = 0; c < output.length; c++) {
        if (output[c]) output[c].fill(0);
      }
    }
    return true;
  }
}
registerProcessor('voice-pcm-capture', VoicePcmCaptureProcessor);
`;

interface UndoSnapshot {
  prompt: string;
  session: VoiceSession | null;
  chunks: Int16Array[];
}

interface RecognitionAttempt {
  blob: Blob;
  format: string;
  sessionId: string;
  segmentIndex: number;
  context: string;
  appId?: string;
  conversationId?: string;
  createdAt: number;
  /** 降级模式（MediaRecorder）：本次仅上传当前段音频，结果需追加到已有会话文本 */
  appendMode?: boolean;
  previousText?: string;
}

function generateId(): string {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function formatTime(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const mm = String(Math.floor(totalSec / 60)).padStart(2, '0');
  const ss = String(totalSec % 60).padStart(2, '0');
  return `${mm}:${ss}`;
}

function isAsciiAlnum(ch: string): boolean {
  return !!ch && /[A-Za-z0-9]/.test(ch);
}

function writeAscii(view: DataView, offset: number, text: string) {
  for (let i = 0; i < text.length; i++) {
    view.setUint8(offset + i, text.charCodeAt(i));
  }
}

/** 将 16kHz / 16bit / 单声道 PCM 片段编码为 WAV */
export function encodeWav(chunks: Int16Array[], sampleRate = 16000): Blob {
  let totalSamples = 0;
  for (const chunk of chunks) {
    totalSamples += chunk.length;
  }
  const dataSize = totalSamples * 2;
  const buffer = new ArrayBuffer(44 + dataSize);
  const view = new DataView(buffer);
  writeAscii(view, 0, 'RIFF');
  view.setUint32(4, 36 + dataSize, true);
  writeAscii(view, 8, 'WAVE');
  writeAscii(view, 12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeAscii(view, 36, 'data');
  view.setUint32(40, dataSize, true);
  let offset = 44;
  for (const chunk of chunks) {
    new Uint8Array(buffer, offset, chunk.byteLength).set(new Uint8Array(chunk.buffer, chunk.byteOffset, chunk.byteLength));
    offset += chunk.byteLength;
  }
  return new Blob([buffer], { type: 'audio/wav' });
}

/** 将浮点 PCM 转为 Int16 */
export function floatToInt16(input: Float32Array): Int16Array {
  const out = new Int16Array(input.length);
  for (let i = 0; i < input.length; i++) {
    const s = Math.max(-1, Math.min(1, input[i]));
    out[i] = s < 0 ? s * 0x8000 : s * 0x7fff;
  }
  return out;
}

export function useVoiceInput(options: UseVoiceInputOptions) {
  const { prompt, loading, getInputEl, getContext } = options;

  // ---------- 响应式状态 ----------
  const state = ref<VoiceState>('idle');
  const supported = ref(true);
  const supportReason = ref('');
  const pcmSupported = ref(true);
  const degradedMode = ref(false);
  const asrAvailable = ref(false);
  const statusLoaded = ref(false);
  const elapsedMs = ref(0);
  const volume = ref(0);
  const liveMessage = ref('');
  const retryable = ref(false);
  const undoAvailable = ref(false);
  const rateLimited = ref(false);
  const session = ref<VoiceSession | null>(null);
  const limits = reactive({ ...DEFAULT_LIMITS });

  // ---------- 非响应式运行时资源 ----------
  let mediaStream: MediaStream | null = null;
  let audioContext: AudioContext | null = null;
  let sourceNode: MediaStreamAudioSourceNode | null = null;
  let workletNode: AudioWorkletNode | null = null;
  let processorNode: ScriptProcessorNode | null = null;
  let zeroGain: GainNode | null = null;
  let mediaRecorder: MediaRecorder | null = null;
  let recorderChunks: Blob[] = [];
  let inputSampleRate = 16000;
  let resampleRatio = 1;
  let resamplePrev: number | null = null;
  let lastFrameAt = 0;

  let sessionChunks: Int16Array[] = [];
  let currentSegmentChunks: Int16Array[] = [];
  let recordStartedAt = 0;
  let singleLimitMs = DEFAULT_LIMITS.maxDurationSec * 1000;
  let tickTimer: number | null = null;
  let rateLimitTimer: number | null = null;
  let undoTimer: number | null = null;
  let retryExpireTimer: number | null = null;
  let opToken = 0;
  let abortController: AbortController | null = null;
  let ignorePromptWatch = false;
  let composing = false;
  let pendingFill: VoiceRecognizeResult | null = null;
  let undoSnapshot: UndoSnapshot | null = null;
  let lastAttempt: RecognitionAttempt | null = null;
  let retryUsed = false;
  let visibilityBound = false;

  // ---------- 计算属性 ----------
  const voiceDisabledReason = computed(() => {
    if (state.value === 'recording') {
      return '';
    }
    if (state.value === 'requesting') {
      return '正在请求麦克风权限…';
    }
    if (state.value === 'processing') {
      return '识别中…';
    }
    if (loading.value) {
      return 'AI 回复中';
    }
    if (!supported.value) {
      return supportReason.value || '当前环境不支持语音输入';
    }
    if (!statusLoaded.value) {
      return '语音识别状态检测中…';
    }
    if (!asrAvailable.value) {
      return '语音识别未配置';
    }
    if (rateLimited.value) {
      return '操作过于频繁，请稍后再试';
    }
    return '';
  });

  const voiceDisabled = computed(() => {
    if (state.value === 'recording') {
      return false;
    }
    if (state.value === 'requesting' || state.value === 'processing') {
      return true;
    }
    return loading.value || !supported.value || !asrAvailable.value || rateLimited.value;
  });

  const voiceTooltip = computed(() => {
    if (state.value === 'recording') {
      return '停止录音';
    }
    if (state.value === 'processing') {
      return '识别中…';
    }
    if (state.value === 'requesting') {
      return '请求麦克风权限…';
    }
    return voiceDisabledReason.value || '语音输入';
  });

  const hasSessionText = computed(() => {
    const s = session.value;
    if (!s || s.end <= s.start) {
      return false;
    }
    return !!s.text.trim() && prompt.value.slice(s.start, s.end) === s.text;
  });

  const canCorrectAll = computed(() => {
    return (
      !degradedMode.value &&
      hasSessionText.value &&
      state.value === 'idle' &&
      !loading.value &&
      supported.value &&
      asrAvailable.value &&
      sessionChunks.length > 0
    );
  });

  const showVoiceBar = computed(() => {
    return (
      state.value !== 'idle' ||
      retryable.value ||
      undoAvailable.value ||
      (hasSessionText.value && !!session.value && session.value.durationMs > 0)
    );
  });

  const sessionTotalMs = computed(() => {
    const base = session.value?.durationMs || 0;
    return state.value === 'recording' ? base + elapsedMs.value : base;
  });

  const sessionTotalSec = computed(() => Math.floor(sessionTotalMs.value / 1000));
  const elapsedText = computed(() => formatTime(elapsedMs.value));
  const maxDurationText = computed(() => formatTime(limits.maxDurationSec * 1000));
  const processingText = computed(() => {
    if (state.value === 'requesting') {
      return '等待麦克风授权…';
    }
    if (state.value === 'processing') {
      return '识别并纠错中…';
    }
    return '';
  });

  // ---------- 提示 ----------
  function emitLive(text: string) {
    // 先清空再写入，保证重复内容也能被 aria-live 感知
    liveMessage.value = '';
    nextTick(() => {
      liveMessage.value = text;
    });
  }

  function clearUndo() {
    undoSnapshot = null;
    undoAvailable.value = false;
    if (undoTimer) {
      window.clearTimeout(undoTimer);
      undoTimer = null;
    }
  }

  function clearRetry() {
    lastAttempt = null;
    retryable.value = false;
    retryUsed = false;
    if (retryExpireTimer) {
      window.clearTimeout(retryExpireTimer);
      retryExpireTimer = null;
    }
  }

  // ---------- prompt 内部写入与监听 ----------
  function setPromptInternal(value: string) {
    ignorePromptWatch = true;
    prompt.value = value;
    ignorePromptWatch = false;
  }

  watch(
    prompt,
    (val) => {
      if (ignorePromptWatch) {
        return;
      }
      // 用户手动修改或发送清空：撤销快照失效
      clearUndo();
      if (state.value === 'recording' || state.value === 'requesting') {
        cancelInternal();
        freezeSession();
        message.info('已修改文本，录音已结束');
        return;
      }
      const s = session.value;
      if (s && val.slice(s.start, s.end) !== s.text) {
        if (state.value === 'processing') {
          // 识别中发送或手改：保留会话对象，由回填逻辑判断追加/丢弃
          return;
        }
        freezeSession();
      }
    },
    { flush: 'sync' }
  );

  watch(loading, (val) => {
    if (val && (state.value === 'recording' || state.value === 'requesting')) {
      cancelInternal();
      message.info('AI 回复中，已取消录音');
    }
  });

  // ---------- 能力探测与状态 ----------
  function detectSupport() {
    if (typeof window === 'undefined') {
      return;
    }
    if (!window.isSecureContext) {
      supported.value = false;
      supportReason.value = '语音输入需要 HTTPS 环境';
      return;
    }
    const mediaDevices = navigator.mediaDevices;
    if (!mediaDevices || typeof mediaDevices.getUserMedia !== 'function') {
      supported.value = false;
      supportReason.value = '当前浏览器不支持语音输入';
      return;
    }
    const AC: any = (window as any).AudioContext || (window as any).webkitAudioContext;
    // audioWorklet 在原型上是需要实例 this 的 getter，直接读取属性会抛 Illegal invocation，这里用 in / try 检测
    let canPcm = false;
    if (AC) {
      try {
        canPcm = 'audioWorklet' in AC.prototype || typeof AC.prototype.createScriptProcessor === 'function';
      } catch (e) {
        canPcm = typeof AC.prototype.createScriptProcessor === 'function';
      }
    }
    const canRecorder = typeof (window as any).MediaRecorder !== 'undefined';
    if (!canPcm && !canRecorder) {
      supported.value = false;
      supportReason.value = '当前浏览器不支持语音输入';
      return;
    }
    supported.value = true;
    supportReason.value = '';
    pcmSupported.value = canPcm;
    degradedMode.value = !canPcm;
  }

  async function probeStatus(force = false) {
    try {
      const status = await getAsrStatusCached(force);
      asrAvailable.value = !!status.enabled;
      limits.maxDurationSec = status.maxDurationSec || DEFAULT_LIMITS.maxDurationSec;
      limits.maxSessionSec = status.maxSessionSec || DEFAULT_LIMITS.maxSessionSec;
      limits.maxSizeMB = status.maxSizeMB || DEFAULT_LIMITS.maxSizeMB;
      limits.maxTextLength = status.maxTextLength || DEFAULT_LIMITS.maxTextLength;
      limits.rateLimitPerMin = status.rateLimitPerMin || DEFAULT_LIMITS.rateLimitPerMin;
      if (!asrAvailable.value) {
        freezeSession();
      }
    } catch (e) {
      if (e instanceof VoiceApiError && (e.code === 401 || e.code === 403)) {
        asrAvailable.value = false;
      }
    } finally {
      statusLoaded.value = true;
    }
  }

  // ---------- 会话管理 ----------
  function freezeSession() {
    session.value = null;
    sessionChunks = [];
    currentSegmentChunks = [];
  }

  function pushUndoSnapshot() {
    const s = session.value;
    const valid = !!s && prompt.value.slice(s.start, s.end) === s.text;
    undoSnapshot = {
      prompt: prompt.value,
      session: valid && s ? { ...s } : null,
      chunks: valid ? sessionChunks.slice() : [],
    };
    undoAvailable.value = true;
    if (undoTimer) {
      window.clearTimeout(undoTimer);
    }
    undoTimer = window.setTimeout(() => {
      undoSnapshot = null;
      undoAvailable.value = false;
      undoTimer = null;
    }, UNDO_WINDOW_MS);
  }

  function showUndoToast() {
    const key = `voice-undo-${Date.now()}`;
    message.open({
      type: 'success',
      key,
      duration: 5,
      content: () =>
        h('span', { class: 'voice-undo-toast' }, [
          '已填入语音识别结果 ',
          h(
            'a',
            {
              style: 'margin-left:8px;font-weight:600;text-decoration:underline;cursor:pointer;',
              onClick: (e: Event) => {
                e.preventDefault();
                message.destroy(key);
                doUndo();
              },
            },
            '撤销'
          ),
        ]),
    });
  }

  function doUndo() {
    if (!undoSnapshot) {
      return;
    }
    const snap = undoSnapshot;
    clearUndo();
    setPromptInternal(snap.prompt);
    if (snap.session && (snap.session.text || snap.session.start !== snap.session.end)) {
      session.value = { ...snap.session };
      sessionChunks = snap.chunks.slice();
      currentSegmentChunks = [];
    } else {
      // 撤销的是一次全新语音会话：清空会话音频，避免下次续录带上已撤销的内容
      session.value = null;
      sessionChunks = [];
      currentSegmentChunks = [];
    }
    const caret = session.value?.end ?? prompt.value.length;
    nextTick(() => focusInputAt(caret));
  }

  function focusInputAt(pos?: number) {
    const el = getInputEl();
    if (!el) {
      return;
    }
    try {
      el.focus();
      const target = typeof pos === 'number' ? Math.max(0, Math.min(pos, prompt.value.length)) : prompt.value.length;
      el.setSelectionRange(target, target);
    } catch (e) {
      // ignore
    }
  }

  // ---------- 提示：错误与重试 ----------
  function showErrorWithRetry(msg: string) {
    retryable.value = true;
    if (retryExpireTimer) {
      window.clearTimeout(retryExpireTimer);
    }
    const expireAt = Date.now() + RETRY_WINDOW_MS;
    retryExpireTimer = window.setTimeout(() => {
      clearRetry();
    }, RETRY_WINDOW_MS);
    const key = `voice-retry-${Date.now()}`;
    message.open({
      type: 'error',
      key,
      duration: 5,
      content: () =>
        h('span', { class: 'voice-retry-toast' }, [
          `${msg} `,
          h(
            'a',
            {
              style: 'margin-left:8px;font-weight:600;text-decoration:underline;cursor:pointer;',
              onClick: (e: Event) => {
                e.preventDefault();
                message.destroy(key);
                if (Date.now() < expireAt) {
                  void retry();
                }
              },
            },
            '重试'
          ),
        ]),
    });
  }

  async function retry() {
    if (state.value !== 'idle' || loading.value) {
      return;
    }
    const attempt = lastAttempt;
    if (!attempt || retryUsed || Date.now() - attempt.createdAt > RETRY_WINDOW_MS) {
      clearRetry();
      message.info('重试已过期，请重新录音');
      return;
    }
    if (!session.value) {
      clearRetry();
      return;
    }
    retryUsed = true;
    await uploadRecognition(attempt, true);
  }

  // ---------- 录音采集 ----------
  async function acquireMic(): Promise<MediaStream> {
    const constraints: MediaStreamConstraints = {
      audio: {
        channelCount: 1,
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
    };
    try {
      return await navigator.mediaDevices.getUserMedia(constraints);
    } catch (e: any) {
      const name = e?.name || '';
      if (name === 'OverconstrainedError' || name === 'ConstraintNotSatisfiedError' || name === 'TypeError') {
        return await navigator.mediaDevices.getUserMedia({ audio: true });
      }
      throw e;
    }
  }

  function handleMicError(err: any) {
    const name = err?.name || '';
    let msg = '录音失败，请重试';
    if (name === 'NotAllowedError' || name === 'PermissionDeniedError') {
      msg = '请在地址栏允许麦克风权限后重试';
    } else if (name === 'NotFoundError' || name === 'DevicesNotFoundError') {
      msg = '未检测到可用麦克风';
    } else if (name === 'NotReadableError' || name === 'TrackStartError') {
      msg = '麦克风被其他程序占用或无法访问';
    } else if (name === 'SecurityError') {
      msg = '需要 HTTPS 或允许权限';
    } else if (name === 'AbortError') {
      msg = '录音被中断，请重试';
    }
    message.error(msg);
    emitLive('录音失败');
  }

  function handlePcmFrame(input: Float32Array) {
    if (state.value !== 'recording' || !input || !input.length) {
      return;
    }
    const frame = resampleTo16k(input);
    if (!frame.length) {
      return;
    }
    currentSegmentChunks.push(floatToInt16(frame));
    let sum = 0;
    for (let i = 0; i < frame.length; i++) {
      const s = frame[i];
      sum += s * s;
    }
    const rms = Math.sqrt(sum / frame.length);
    const level = Math.min(1, rms * 4);
    volume.value = volume.value * 0.6 + level * 0.4;
    lastFrameAt = Date.now();
  }

  function resampleTo16k(input: Float32Array): Float32Array {
    if (resampleRatio === 1) {
      resamplePrev = input[input.length - 1];
      return input;
    }
    const ratio = resampleRatio;
    const outLen = Math.max(1, Math.floor(input.length / ratio));
    const out = new Float32Array(outLen);
    const prev = resamplePrev ?? input[0];
    for (let i = 0; i < outLen; i++) {
      const srcPos = i * ratio;
      const idx0 = Math.floor(srcPos) - 1;
      const idx1 = idx0 + 1;
      const frac = srcPos - Math.floor(srcPos);
      const s0 = idx0 < 0 ? prev : input[Math.min(idx0, input.length - 1)];
      const s1 = idx1 < 0 ? prev : input[Math.min(idx1, input.length - 1)];
      out[i] = s0 + (s1 - s0) * frac;
    }
    resamplePrev = input[input.length - 1];
    return out;
  }

  async function setupPcmCapture(stream: MediaStream) {
    const AC: any = (window as any).AudioContext || (window as any).webkitAudioContext;
    let ctx: AudioContext;
    try {
      ctx = new AC({ sampleRate: 16000 });
    } catch (e) {
      ctx = new AC();
    }
    audioContext = ctx;
    if (ctx.state === 'suspended') {
      try {
        await ctx.resume();
      } catch (e) {
        // ignore
      }
    }
    inputSampleRate = ctx.sampleRate || 16000;
    resampleRatio = inputSampleRate === 16000 ? 1 : inputSampleRate / 16000;
    resamplePrev = null;
    sourceNode = ctx.createMediaStreamSource(stream);
    zeroGain = ctx.createGain();
    zeroGain.gain.value = 0;
    zeroGain.connect(ctx.destination);

    let workletOk = false;
    if (ctx.audioWorklet && typeof (window as any).AudioWorkletNode !== 'undefined') {
      try {
        const blob = new Blob([WORKLET_CODE], { type: 'application/javascript' });
        const url = URL.createObjectURL(blob);
        try {
          await ctx.audioWorklet.addModule(url);
        } finally {
          URL.revokeObjectURL(url);
        }
        const node = new AudioWorkletNode(ctx, 'voice-pcm-capture', {
          numberOfInputs: 1,
          numberOfOutputs: 1,
          outputChannelCount: [1],
        } as any);
        node.port.onmessage = (ev: MessageEvent) => handlePcmFrame(ev.data as Float32Array);
        sourceNode.connect(node);
        node.connect(zeroGain);
        workletNode = node;
        workletOk = true;
      } catch (e) {
        console.warn('AudioWorklet 初始化失败，回退 ScriptProcessor', e);
      }
    }
    if (!workletOk) {
      if (typeof (ctx as any).createScriptProcessor !== 'function') {
        throw new Error('NO_PCM_PROCESSOR');
      }
      const node = ctx.createScriptProcessor(4096, 1, 1);
      node.onaudioprocess = (ev: AudioProcessingEvent) => {
        const channel = ev.inputBuffer.getChannelData(0);
        handlePcmFrame(new Float32Array(channel));
      };
      sourceNode.connect(node);
      node.connect(zeroGain);
      processorNode = node;
    }
  }

  function setupMediaRecorder(stream: MediaStream) {
    const MR: any = (window as any).MediaRecorder;
    const candidates = ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/ogg', 'audio/mp4'];
    let mimeType = '';
    for (const candidate of candidates) {
      if (typeof MR.isTypeSupported === 'function' && MR.isTypeSupported(candidate)) {
        mimeType = candidate;
        break;
      }
    }
    recorderChunks = [];
    try {
      mediaRecorder = mimeType ? new MR(stream, { mimeType }) : new MR(stream);
    } catch (e) {
      mediaRecorder = new MR(stream);
    }
    mediaRecorder!.ondataavailable = (ev: BlobEvent) => {
      if (ev.data && ev.data.size > 0) {
        recorderChunks.push(ev.data);
      }
    };
    mediaRecorder!.start();
  }

  function stopMediaRecorder(): Promise<Blob> {
    return new Promise((resolve) => {
      const rec = mediaRecorder;
      if (!rec || rec.state === 'inactive') {
        resolve(new Blob(recorderChunks, { type: rec?.mimeType || 'audio/webm' }));
        mediaRecorder = null;
        return;
      }
      const finish = () => {
        resolve(new Blob(recorderChunks, { type: rec.mimeType || 'audio/webm' }));
        mediaRecorder = null;
      };
      rec.onstop = finish;
      try {
        rec.stop();
      } catch (e) {
        finish();
      }
    });
  }

  function detectBlobFormat(blob: Blob): string {
    const type = (blob.type || '').toLowerCase();
    if (type.includes('ogg')) {
      return 'ogg';
    }
    if (type.includes('mp4') || type.includes('m4a')) {
      return 'mp4';
    }
    return 'webm';
  }

  async function releaseCapture() {
    stopTicker();
    removeGlobalListeners();
    if (processorNode) {
      processorNode.onaudioprocess = null;
      try {
        processorNode.disconnect();
      } catch (e) {
        // ignore
      }
      processorNode = null;
    }
    if (workletNode) {
      try {
        if (workletNode.port) {
          workletNode.port.onmessage = null;
        }
        workletNode.disconnect();
      } catch (e) {
        // ignore
      }
      workletNode = null;
    }
    if (sourceNode) {
      try {
        sourceNode.disconnect();
      } catch (e) {
        // ignore
      }
      sourceNode = null;
    }
    if (zeroGain) {
      try {
        zeroGain.disconnect();
      } catch (e) {
        // ignore
      }
      zeroGain = null;
    }
    if (mediaStream) {
      mediaStream.getTracks().forEach((track) => {
        track.onended = null;
        track.onmute = null;
        try {
          track.stop();
        } catch (e) {
          // ignore
        }
      });
      mediaStream = null;
    }
    if (mediaRecorder) {
      try {
        mediaRecorder.onstop = null;
        mediaRecorder.ondataavailable = null;
        if (mediaRecorder.state !== 'inactive') {
          mediaRecorder.stop();
        }
      } catch (e) {
        // ignore
      }
      mediaRecorder = null;
    }
    if (audioContext) {
      try {
        if (audioContext.state !== 'closed') {
          await audioContext.close();
        }
      } catch (e) {
        // ignore
      }
      audioContext = null;
    }
    volume.value = 0;
  }

  function onTrackInterrupted() {
    if (state.value === 'recording' || state.value === 'requesting') {
      cancelInternal();
      emitLive('录音被中断');
      message.error('录音被中断，请重试');
    }
  }

  // ---------- 计时 ----------
  function stopTicker() {
    if (tickTimer) {
      window.clearInterval(tickTimer);
      tickTimer = null;
    }
  }

  function startTicker() {
    stopTicker();
    tickTimer = window.setInterval(() => {
      if (state.value !== 'recording') {
        return;
      }
      const now = Date.now();
      elapsedMs.value = now - recordStartedAt;
      if (now - lastFrameAt > 300) {
        volume.value *= 0.7;
        if (volume.value < 0.01) {
          volume.value = 0;
        }
      }
      if (elapsedMs.value >= singleLimitMs) {
        void stopAndRecognize();
      }
    }, 100);
  }

  // ---------- 全局监听 ----------
  function onGlobalKeydown(e: KeyboardEvent) {
    if (e.key === 'Escape' && (state.value === 'recording' || state.value === 'requesting')) {
      e.preventDefault();
      e.stopPropagation();
      cancelInternal();
      emitLive('已取消录音');
    }
  }

  function addGlobalListeners() {
    window.addEventListener('keydown', onGlobalKeydown, true);
  }

  function removeGlobalListeners() {
    window.removeEventListener('keydown', onGlobalKeydown, true);
  }

  function handleVisibilityChange() {
    if (typeof document === 'undefined' || !document.hidden) {
      return;
    }
    if (state.value === 'recording' || state.value === 'requesting') {
      cancelInternal();
    } else if (state.value === 'processing') {
      abortController?.abort();
      abortController = null;
      opToken++;
      state.value = 'idle';
    }
    freezeSession();
    clearUndo();
    clearRetry();
    pendingFill = null;
  }

  // ---------- 开始录音 ----------
  async function startRecording() {
    if (state.value !== 'idle' || voiceDisabled.value) {
      return;
    }
    if (!statusLoaded.value) {
      try {
        await probeStatus();
      } catch (e) {
        // ignore
      }
    }
    if (!asrAvailable.value || state.value !== 'idle') {
      return;
    }

    // 判断是否可延续现有语音会话
    const current = session.value;
    const curPrompt = prompt.value;
    const canContinue =
      !!current &&
      current.durationMs < limits.maxSessionSec * 1000 &&
      curPrompt.slice(current.start, current.end) === current.text;

    if (!canContinue) {
      if (current && current.durationMs >= limits.maxSessionSec * 1000 && curPrompt.slice(current.start, current.end) === current.text) {
        message.info(`单次语音输入累计已达 ${Math.round(limits.maxSessionSec / 60)} 分钟，请先发送或清空后重新开始`);
      }
      freezeSession();
      let start = curPrompt.length;
      let end = curPrompt.length;
      const el = getInputEl();
      if (el) {
        const ss = typeof el.selectionStart === 'number' ? el.selectionStart : curPrompt.length;
        const se = typeof el.selectionEnd === 'number' ? el.selectionEnd : ss;
        start = Math.max(0, Math.min(ss, curPrompt.length));
        end = Math.max(start, Math.min(se, curPrompt.length));
      }
      session.value = {
        id: generateId(),
        start,
        end,
        text: curPrompt.slice(start, end),
        durationMs: 0,
        segmentCount: 0,
      };
    }

    const token = ++opToken;
    abortController = null;
    clearUndo();
    clearRetry();
    currentSegmentChunks = [];
    recorderChunks = [];
    elapsedMs.value = 0;
    volume.value = 0;
    state.value = 'requesting';
    addGlobalListeners();

    let stream: MediaStream;
    try {
      stream = await acquireMic();
    } catch (e: any) {
      if (token !== opToken) {
        return;
      }
      state.value = 'idle';
      removeGlobalListeners();
      handleMicError(e);
      return;
    }
    if (token !== opToken || state.value !== 'requesting') {
      stream.getTracks().forEach((t) => t.stop());
      return;
    }
    mediaStream = stream;
    stream.getAudioTracks().forEach((track) => {
      track.onended = onTrackInterrupted;
      track.onmute = onTrackInterrupted;
    });

    try {
      if (pcmSupported.value) {
        await setupPcmCapture(stream);
      } else {
        setupMediaRecorder(stream);
      }
    } catch (e) {
      await releaseCapture();
      if (token !== opToken) {
        return;
      }
      state.value = 'idle';
      message.error('麦克风初始化失败，请重试');
      return;
    }
    if (token !== opToken || state.value !== 'requesting') {
      await releaseCapture();
      return;
    }

    const s = session.value!;
    const remainMs = Math.max(1000, limits.maxSessionSec * 1000 - s.durationMs);
    singleLimitMs = Math.min(limits.maxDurationSec * 1000, remainMs);
    recordStartedAt = Date.now();
    lastFrameAt = Date.now();
    state.value = 'recording';
    emitLive('开始录音');
    startTicker();
  }

  /** 按会话上限裁剪 PCM 后编码 WAV，避免边界处超出后端时长校验 */
  function buildSessionWavBlob(): Blob {
    const maxSamples = limits.maxSessionSec * 16000;
    let remaining = maxSamples;
    const trimmed: Int16Array[] = [];
    for (const chunk of sessionChunks) {
      if (remaining <= 0) {
        break;
      }
      if (chunk.length <= remaining) {
        trimmed.push(chunk);
        remaining -= chunk.length;
      } else {
        trimmed.push(chunk.subarray(0, remaining));
        remaining = 0;
      }
    }
    return encodeWav(trimmed, 16000);
  }

  // ---------- 停止并识别 ----------
  async function stopAndRecognize() {
    if (state.value !== 'recording') {
      return;
    }
    const recordedMs = Date.now() - recordStartedAt;
    const myToken = opToken;
    state.value = 'processing';
    stopTicker();
    removeGlobalListeners();

    let fallbackBlob: Blob | null = null;
    if (!pcmSupported.value && mediaRecorder) {
      fallbackBlob = await stopMediaRecorder();
    }
    await releaseCapture();
    volume.value = 0;
    if (myToken !== opToken) {
      // 停止过程中被取消/切会话
      return;
    }

    if (recordedMs < MIN_PRESS_MS) {
      currentSegmentChunks = [];
      elapsedMs.value = 0;
      state.value = 'idle';
      emitLive('说话时间太短');
      message.info('说话时间太短');
      return;
    }

    const s = session.value;
    if (!s) {
      currentSegmentChunks = [];
      elapsedMs.value = 0;
      state.value = 'idle';
      return;
    }

    if (pcmSupported.value) {
      for (const chunk of currentSegmentChunks) {
        sessionChunks.push(chunk);
      }
      currentSegmentChunks = [];
    }
    s.durationMs = Math.min(limits.maxSessionSec * 1000, s.durationMs + recordedMs);
    s.segmentCount += 1;
    elapsedMs.value = 0;

    let blob: Blob;
    let format: string;
    if (pcmSupported.value) {
      if (!sessionChunks.length) {
        state.value = 'idle';
        return;
      }
      blob = buildSessionWavBlob();
      format = 'wav';
    } else {
      blob = fallbackBlob || new Blob();
      format = detectBlobFormat(blob);
    }
    if (!blob || blob.size === 0) {
      state.value = 'idle';
      message.info('未识别到有效语音，请靠近麦克风重试');
      return;
    }
    if (blob.size > limits.maxSizeMB * 1024 * 1024) {
      state.value = 'idle';
      message.error('录音过大，请缩短时长');
      return;
    }

    const attempt: RecognitionAttempt = {
      blob,
      format,
      sessionId: s.id,
      segmentIndex: s.segmentCount,
      context: s.segmentCount > 1 && s.text ? s.text : '',
      appId: getContext?.().appId,
      conversationId: getContext?.().conversationId,
      createdAt: Date.now(),
      // 降级模式仅上传当前段，需在回填时把结果追加到已有会话文本
      appendMode: !pcmSupported.value && s.segmentCount > 1 && !!s.text,
      previousText: !pcmSupported.value && s.segmentCount > 1 ? s.text : '',
    };
    lastAttempt = attempt;
    retryUsed = false;
    retryable.value = false;
    await uploadRecognition(attempt, false);
  }

  // ---------- 上传识别 ----------
  async function uploadRecognition(attempt: RecognitionAttempt, isRetry: boolean) {
    if (state.value !== 'idle' && state.value !== 'processing') {
      return;
    }
    const token = ++opToken;
    state.value = 'processing';
    emitLive('识别中');
    abortController = new AbortController();

    try {
      const result = await recognizeSpeech(
        attempt.blob,
        {
          format: attempt.format,
          language: 'zh',
          context: attempt.context || undefined,
          sessionId: attempt.sessionId,
          segmentIndex: attempt.segmentIndex,
          appId: attempt.appId,
          conversationId: attempt.conversationId,
          clientRequestId: generateId(),
        },
        abortController.signal
      );
      if (token !== opToken) {
        return;
      }
      abortController = null;
      state.value = 'idle';
      clearRetry();
      applyRecognitionResult(withAppendText(result, attempt));
    } catch (e: any) {
      if (token !== opToken) {
        return;
      }
      abortController = null;
      state.value = 'idle';
      const code = e instanceof VoiceApiError ? e.code : 50201;
      const msg = e instanceof VoiceApiError ? e.message : '语音识别服务暂不可用，请重试或文字输入';
      if (code === -1) {
        return;
      }
      emitLive('识别失败');
      if (code === 42901) {
        startRateLimitCooldown();
        clearRetry();
        message.error(msg);
        return;
      }
      if (code === 401 || code === 403) {
        clearRetry();
        message.error('登录已失效，请重新登录');
        return;
      }
      if (code === 40401) {
        asrAvailable.value = false;
        clearRetry();
        message.error(msg);
        return;
      }
      const canRetry =
        !isRetry &&
        !retryUsed &&
        (code === 50201 || code === 50401) &&
        Date.now() - attempt.createdAt < RETRY_WINDOW_MS;
      if (canRetry) {
        showErrorWithRetry(msg);
      } else {
        clearRetry();
        message.error(msg);
      }
    }
  }

  function startRateLimitCooldown() {
    rateLimited.value = true;
    if (rateLimitTimer) {
      window.clearTimeout(rateLimitTimer);
    }
    rateLimitTimer = window.setTimeout(() => {
      rateLimited.value = false;
      rateLimitTimer = null;
    }, RATE_LIMIT_COOLDOWN_MS);
  }

  // ---------- 回填 ----------
  /** 降级模式：把当前段识别结果与已有会话文本拼接 */
  function withAppendText(result: VoiceRecognizeResult, attempt: RecognitionAttempt): VoiceRecognizeResult {
    if (!attempt.appendMode) {
      return result;
    }
    const prev = attempt.previousText || '';
    const next = (result.text || '').trim();
    if (!prev) {
      return result;
    }
    if (!next) {
      return { ...result, text: prev };
    }
    const joiner = isAsciiAlnum(prev.charAt(prev.length - 1)) && isAsciiAlnum(next.charAt(0)) ? ' ' : '';
    return { ...result, text: prev + joiner + next };
  }

  function applyRecognitionResult(result: VoiceRecognizeResult) {
    if (!result || !result.text) {
      return;
    }
    if (!session.value) {
      return;
    }
    if (loading.value) {
      // AI 回复中输入框只读：仅当识别期间因发送被清空时，结果追加到新输入框末尾；其余丢弃
      if (!prompt.value) {
        flushFill(result);
      }
      return;
    }
    if (composing) {
      pendingFill = result;
      return;
    }
    flushFill(result);
  }

  function flushFill(result: VoiceRecognizeResult) {
    const s = session.value;
    if (!s) {
      return;
    }
    const cur = prompt.value;
    const rawText = (result.text || '').trim();
    if (!rawText) {
      return;
    }
    const maxLen = limits.maxTextLength;
    const intervalValid = s.start <= s.end && s.end <= cur.length && cur.slice(s.start, s.end) === s.text;

    if (intervalValid) {
      pushUndoSnapshot();
      const before = cur.slice(0, s.start);
      const after = cur.slice(s.end);
      const allowed = Math.max(0, maxLen - before.length - after.length);
      let insertText = rawText;
      let cutByLimit = false;
      if (insertText.length > allowed) {
        insertText = insertText.slice(0, allowed);
        cutByLimit = true;
      }
      setPromptInternal(before + insertText + after);
      s.end = s.start + insertText.length;
      s.text = insertText;
      const caret = s.end;
      if (result.truncated || cutByLimit) {
        message.warning('已达到输入长度上限，部分内容未插入');
      }
      showUndoToast();
      emitLive('已插入文本');
      nextTick(() => focusInputAt(caret));
      return;
    }

    // 区间已被手改或输入框被清空（发送）：退化为末尾追加，新开会话区间
    pushUndoSnapshot();
    const wasCleared = cur.length === 0;
    const insertAt = cur.length;
    const prefixChar = insertAt > 0 ? cur.charAt(insertAt - 1) : '';
    const joiner = isAsciiAlnum(prefixChar) && isAsciiAlnum(rawText.charAt(0)) ? ' ' : '';
    let insertText = joiner + rawText;
    const allowed = Math.max(0, maxLen - cur.length);
    let cutByLimit = false;
    if (insertText.length > allowed) {
      insertText = insertText.slice(0, allowed);
      cutByLimit = true;
    }
    const next = cur + insertText;
    setPromptInternal(next);
    sessionChunks = [];
    currentSegmentChunks = [];
    session.value = {
      id: generateId(),
      start: insertAt,
      end: insertAt + insertText.length,
      text: insertText,
      durationMs: 0,
      segmentCount: 0,
    };
    const caret = session.value.end;
    message.info(wasCleared ? '识别结果已追加到输入框' : '原语音文本已被修改，识别结果已追加到末尾');
    if (result.truncated || cutByLimit) {
      message.warning('已达到输入长度上限，部分内容未插入');
    }
    showUndoToast();
    emitLive('已插入文本');
    nextTick(() => focusInputAt(caret));
  }

  // ---------- 整段纠错 ----------
  async function correctAll() {
    if (state.value !== 'idle' || degradedMode.value || loading.value) {
      return;
    }
    const s = session.value;
    if (!s || !sessionChunks.length) {
      return;
    }
    if (prompt.value.slice(s.start, s.end) !== s.text) {
      freezeSession();
      return;
    }
    if (!asrAvailable.value) {
      message.error('语音识别暂未配置，请使用文字输入');
      return;
    }
    const blob = buildSessionWavBlob();
    if (blob.size > limits.maxSizeMB * 1024 * 1024) {
      message.error('录音过大，请缩短时长');
      return;
    }
    const attempt: RecognitionAttempt = {
      blob,
      format: 'wav',
      sessionId: s.id,
      segmentIndex: s.segmentCount,
      context: s.text || '',
      appId: getContext?.().appId,
      conversationId: getContext?.().conversationId,
      createdAt: Date.now(),
    };
    lastAttempt = attempt;
    retryUsed = false;
    retryable.value = false;
    await uploadRecognition(attempt, false);
  }

  // ---------- 取消与清理 ----------
  function cancelInternal() {
    opToken++;
    stopTicker();
    removeGlobalListeners();
    currentSegmentChunks = [];
    elapsedMs.value = 0;
    volume.value = 0;
    if (state.value === 'processing' && abortController) {
      abortController.abort();
    }
    abortController = null;
    state.value = 'idle';
    void releaseCapture();
  }

  /** 取消当前录音/识别（Esc、取消按钮） */
  function cancel() {
    if (state.value === 'idle') {
      return;
    }
    cancelInternal();
    emitLive('已取消录音');
  }

  /** 切换会话 / 卸载时的完整重置 */
  function resetAll() {
    cancelInternal();
    freezeSession();
    clearUndo();
    clearRetry();
    pendingFill = null;
  }

  /** 组件卸载：释放设备与监听 */
  function dispose() {
    resetAll();
    if (rateLimitTimer) {
      window.clearTimeout(rateLimitTimer);
      rateLimitTimer = null;
    }
    rateLimited.value = false;
    if (visibilityBound && typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      visibilityBound = false;
    }
  }

  /** 初始化：能力检测、服务端状态探测、页面可见性监听 */
  function init() {
    detectSupport();
    void probeStatus();
    if (!visibilityBound && typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', handleVisibilityChange);
      visibilityBound = true;
    }
  }

  function toggle() {
    if (state.value === 'recording') {
      void stopAndRecognize();
      return;
    }
    if (state.value === 'idle' && !voiceDisabled.value) {
      void startRecording();
    }
  }

  function stop() {
    if (state.value === 'recording') {
      void stopAndRecognize();
    }
  }

  function setComposing(value: boolean) {
    composing = value;
    if (!value && pendingFill) {
      const result = pendingFill;
      pendingFill = null;
      // AI 回复中输入框只读且已有内容时丢弃，避免打断回复
      if (!loading.value || !prompt.value) {
        flushFill(result);
      }
    }
  }

  function handleCompositionStart() {
    setComposing(true);
  }

  function handleCompositionEnd() {
    setComposing(false);
  }

  return {
    // 状态
    state,
    supported,
    supportReason,
    pcmSupported,
    degradedMode,
    asrAvailable,
    statusLoaded,
    elapsedMs,
    volume,
    liveMessage,
    retryable,
    undoAvailable,
    rateLimited,
    session,
    limits,
    // 计算属性
    voiceDisabled,
    voiceDisabledReason,
    voiceTooltip,
    hasSessionText,
    canCorrectAll,
    showVoiceBar,
    sessionTotalMs,
    sessionTotalSec,
    elapsedText,
    maxDurationText,
    processingText,
    // 方法
    init,
    probeStatus,
    toggle,
    startRecording,
    stopAndRecognize,
    stop,
    cancel,
    retry,
    correctAll,
    clearAsrStatusCache,
    resetAll,
    dispose,
    setComposing,
    handleCompositionStart,
    handleCompositionEnd,
  };
}
