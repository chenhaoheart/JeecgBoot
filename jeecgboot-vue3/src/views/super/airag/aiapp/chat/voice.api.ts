import { getHeaders } from '@/utils/common/compUtils';
import { useGlobSetting } from '@/hooks/setting';

export interface AsrStatus {
  enabled: boolean;
  provider?: string;
  model?: string;
  maxDurationSec: number;
  maxSessionSec: number;
  maxSizeMB: number;
  maxTextLength: number;
  rateLimitPerMin: number;
  formats?: string[];
}

export interface VoiceRecognizeResult {
  text: string;
  durationMs: number;
  language?: string;
  model?: string;
  requestId?: string;
  truncated?: boolean;
}

export interface VoiceRecognizeParams {
  format: string;
  language?: string;
  context?: string;
  sessionId?: string;
  segmentIndex?: number;
  appId?: string;
  conversationId?: string;
  clientRequestId?: string;
}

export class VoiceApiError extends Error {
  code: number;

  constructor(code: number, message: string) {
    super(message);
    this.name = 'VoiceApiError';
    this.code = code;
  }
}

interface ApiResult<T> {
  success?: boolean;
  code?: number;
  message?: string;
  result?: T;
}

const STATUS_CACHE_TTL = 5 * 60 * 1000;
const STATUS_TIMEOUT = 8000;
const RECOGNIZE_TIMEOUT = 45000;

let statusCache: { value: AsrStatus; at: number } | null = null;
let statusInflight: Promise<AsrStatus> | null = null;

function resolveApiUrl(path: string): string {
  const glob = useGlobSetting();
  const apiUrl = glob.apiUrl || '';
  const prefix = glob.urlPrefix || '';
  return `${apiUrl}${prefix}${path}`;
}

/** 获取语音识别能力与限制（带 5 分钟内存缓存） */
export async function getAsrStatusCached(force = false): Promise<AsrStatus> {
  if (!force && statusCache && Date.now() - statusCache.at < STATUS_CACHE_TTL) {
    return statusCache.value;
  }
  if (!force && statusInflight) {
    return statusInflight;
  }
  const request = fetchAsrStatus();
  statusInflight = request;
  try {
    const value = await request;
    statusCache = { value, at: Date.now() };
    return value;
  } finally {
    if (statusInflight === request) {
      statusInflight = null;
    }
  }
}

/** 获取语音识别能力与限制（对外别名，默认走 5 分钟缓存） */
export async function getAsrStatus(force = false): Promise<AsrStatus> {
  return getAsrStatusCached(force);
}

/** 清除状态缓存 */
export function clearAsrStatusCache() {
  statusCache = null;
}

async function fetchAsrStatus(): Promise<AsrStatus> {
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), STATUS_TIMEOUT);
  try {
    const res = await fetch(resolveApiUrl('/airag/voice/asr/status'), {
      method: 'GET',
      headers: { ...getHeaders() },
      signal: controller.signal,
    });
    let data: ApiResult<AsrStatus> | null = null;
    try {
      data = (await res.json()) as ApiResult<AsrStatus>;
    } catch (e) {
      data = null;
    }
    if (!data || !data.result || (data.code !== 200 && data.success !== true)) {
      const code = Number(data?.code) || (res.status === 401 || res.status === 403 ? 401 : 50201);
      throw new VoiceApiError(code, data?.message || '获取语音识别状态失败');
    }
    const result = data.result;
    return {
      enabled: !!result.enabled,
      provider: result.provider,
      model: result.model,
      maxDurationSec: Number(result.maxDurationSec) > 0 ? Number(result.maxDurationSec) : 60,
      maxSessionSec: Number(result.maxSessionSec) > 0 ? Number(result.maxSessionSec) : 120,
      maxSizeMB: Number(result.maxSizeMB) > 0 ? Number(result.maxSizeMB) : 10,
      maxTextLength: Number(result.maxTextLength) > 0 ? Number(result.maxTextLength) : 4000,
      rateLimitPerMin: Number(result.rateLimitPerMin) > 0 ? Number(result.rateLimitPerMin) : 10,
      formats: Array.isArray(result.formats) ? result.formats : ['wav', 'webm', 'ogg', 'mp4'],
    };
  } catch (e: any) {
    if (e instanceof VoiceApiError) {
      throw e;
    }
    throw new VoiceApiError(50201, '获取语音识别状态失败');
  } finally {
    window.clearTimeout(timer);
  }
}

/**
 * 整段语音识别：multipart/form-data，携带现有鉴权头，45s 超时，支持 AbortController 取消
 */
export async function recognizeSpeech(
  blob: Blob,
  params: VoiceRecognizeParams,
  signal?: AbortSignal
): Promise<VoiceRecognizeResult> {
  if (signal?.aborted) {
    throw new VoiceApiError(-1, '已取消');
  }
  const formData = new FormData();
  const format = params.format || 'wav';
  formData.append('file', blob, `voice.${format}`);
  formData.append('format', format);
  Object.entries(params).forEach(([key, value]) => {
    if (key === 'format' || value === undefined || value === null || value === '') {
      return;
    }
    formData.append(key, String(value));
  });

  const controller = new AbortController();
  let timedOut = false;
  const timer = window.setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, RECOGNIZE_TIMEOUT);
  const onExternalAbort = () => controller.abort();
  signal?.addEventListener('abort', onExternalAbort);

  try {
    const res = await fetch(resolveApiUrl('/airag/voice/recognize'), {
      method: 'POST',
      headers: { ...getHeaders() },
      body: formData,
      signal: controller.signal,
    });
    const rawText = await res.text();
    let data: ApiResult<VoiceRecognizeResult> | null = null;
    try {
      data = rawText ? (JSON.parse(rawText) as ApiResult<VoiceRecognizeResult>) : null;
    } catch (e) {
      data = null;
    }
    if (!data) {
      if (res.status === 401 || res.status === 403) {
        throw new VoiceApiError(401, '登录已失效，请重新登录');
      }
      if (res.status === 413) {
        throw new VoiceApiError(41301, '录音过大，请缩短时长');
      }
      if (res.status === 429) {
        throw new VoiceApiError(42901, '操作过于频繁，请稍后再试');
      }
      throw new VoiceApiError(50201, '语音识别服务暂不可用，请重试或文字输入');
    }
    if (data.code === 200 && data.success !== false && data.result) {
      return data.result;
    }
    const code = Number(data.code) || (res.status === 401 || res.status === 403 ? 401 : 50201);
    throw new VoiceApiError(code, data.message || '语音识别服务暂不可用，请重试或文字输入');
  } catch (e: any) {
    if (e instanceof VoiceApiError) {
      throw e;
    }
    if (e?.name === 'AbortError') {
      if (signal?.aborted) {
        throw new VoiceApiError(-1, '已取消');
      }
      if (timedOut) {
        throw new VoiceApiError(50401, '语音识别服务暂不可用，请重试或文字输入');
      }
      throw new VoiceApiError(-1, '已取消');
    }
    throw new VoiceApiError(50201, '语音识别服务暂不可用，请重试或文字输入');
  } finally {
    window.clearTimeout(timer);
    signal?.removeEventListener('abort', onExternalAbort);
  }
}
