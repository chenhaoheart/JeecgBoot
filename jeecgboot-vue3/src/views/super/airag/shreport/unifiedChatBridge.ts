import { reactive, ref } from 'vue';
import { defHttp } from '/@/utils/http/axios';
import { getToken } from '/@/utils/auth';
import { useGlobSetting } from '/@/hooks/setting';
import { getGeneralAgentInfo } from '/@/views/super/airag/aiapp/chat/generalAgent.api';
import { downloadReport } from './ShReportAssistant.api';
import { emitReportEvent } from './reportEventBus';

/** 统一对话会话（通用对话框与报告工作台共用）当前上下文 */
export type ReportMode = 'material' | 'hybrid' | 'watershed' | '';

export interface UnifiedChatState {
  conversationId: string;
  title: string;
  batchNo: string;
  activeBatchNo: string;
  lybm: string;
  lymc: string;
  /** 资料独立报告任务 ID / 名称 / 模式（旧流域会话为空/兼容 watershed） */
  reportId: string;
  reportName: string;
  reportMode: ReportMode;
  thoughtLevel: string;
  modelId: string;
  modelLabel: string;
  generating: boolean;
}

export const unifiedChatState = reactive<UnifiedChatState>({
  conversationId: '',
  title: '',
  batchNo: '',
  activeBatchNo: '',
  lybm: '',
  lymc: '',
  reportId: '',
  reportName: '',
  reportMode: '',
  thoughtLevel: 'off',
  modelId: '',
  modelLabel: '',
  generating: false,
});

function normalizeReportMode(raw?: unknown): ReportMode {
  const m = String(raw ?? '').trim().toLowerCase();
  return m === 'material' || m === 'hybrid' || m === 'watershed' ? (m as ReportMode) : '';
}

/** 请求通用 AI 对话框聚焦到指定会话（工作台顶部「AI 对话」按钮使用） */
export const focusConversationSignal = ref<{ id: string; tick: number } | null>(null);

/** 思考强度取值统一：off 关闭 / low 低 / medium 中 / high 高（兼容旧值 standard→medium、deep→high） */
export function normalizeThoughtLevel(raw?: unknown): string {
  const t = String(raw ?? 'off').trim().toLowerCase();
  if (t === 'standard') {
    return 'medium';
  }
  if (t === 'deep') {
    return 'high';
  }
  return ['off', 'low', 'medium', 'high'].includes(t) ? t : 'off';
}

export function requestFocusConversation(id?: string) {
  if (id) {
    unifiedChatState.conversationId = id;
  }
  focusConversationSignal.value = {
    id: id || unifiedChatState.conversationId,
    tick: Date.now(),
  };
}

export function applyReportContext(ctx?: Record<string, any> | null) {
  if (!ctx) {
    return;
  }
  if (ctx.batchNo != null) {
    unifiedChatState.batchNo = String(ctx.batchNo || '');
  }
  if (ctx.lybm != null) {
    unifiedChatState.lybm = String(ctx.lybm || '');
  }
  if (ctx.lymc != null) {
    unifiedChatState.lymc = String(ctx.lymc || '');
  }
  if (ctx.wsmc != null && !ctx.lymc) {
    unifiedChatState.lymc = String(ctx.wsmc || '');
  }
  if (ctx.reportId != null) {
    unifiedChatState.reportId = String(ctx.reportId || '');
  }
  if (ctx.reportName != null) {
    unifiedChatState.reportName = String(ctx.reportName || '');
  }
  if (ctx.reportMode != null) {
    unifiedChatState.reportMode = normalizeReportMode(ctx.reportMode);
  }
  if (ctx.activeBatchNo != null) {
    unifiedChatState.activeBatchNo = String(ctx.activeBatchNo || '');
    if (!ctx.batchNo) {
      unifiedChatState.batchNo = unifiedChatState.activeBatchNo;
    }
  }
  if (ctx.thought != null) {
    unifiedChatState.thoughtLevel = normalizeThoughtLevel(ctx.thought);
  }
}

/** 打开/切换统一会话时，用 /airag/chat/messages 返回的元数据恢复会话级设置 */
export function applySessionMeta(meta: Record<string, any> | null | undefined, conversationId?: string) {
  if (conversationId) {
    unifiedChatState.conversationId = conversationId;
  }
  if (!meta) {
    return;
  }
  if (meta.title != null) {
    unifiedChatState.title = String(meta.title || '');
  }
  if (meta.thoughtLevel != null) {
    unifiedChatState.thoughtLevel = normalizeThoughtLevel(meta.thoughtLevel);
  }
  if (meta.modelId != null) {
    unifiedChatState.modelId = String(meta.modelId || '');
  }
  if (meta.modelLabel != null) {
    unifiedChatState.modelLabel = String(meta.modelLabel || '');
  }
  if (meta.reportContext) {
    applyReportContext(meta.reportContext);
  } else {
    unifiedChatState.batchNo = '';
    unifiedChatState.activeBatchNo = '';
    unifiedChatState.lybm = '';
    unifiedChatState.lymc = '';
    unifiedChatState.reportId = '';
    unifiedChatState.reportName = '';
    unifiedChatState.reportMode = '';
  }
}

/** 确保存在统一会话：优先使用当前会话，否则取最近一条统一会话，仍没有则新建 */
export async function ensureUnifiedConversation(): Promise<string> {
  if (unifiedChatState.conversationId) {
    return unifiedChatState.conversationId;
  }
  try {
    const agent = await getGeneralAgentInfo().catch(() => null);
    const res = await defHttp.get(
      { url: '/airag/chat/conversations', params: { appId: (agent as any)?.id || undefined } },
      { isTransformResponse: false }
    );
    const list = res?.success && Array.isArray(res.result) ? res.result : [];
    if (list.length) {
      const first = list.find((c: any) => c.hasReport) || list[0];
      if (first?.id) {
        unifiedChatState.conversationId = first.id;
        unifiedChatState.title = first.title || '';
        if (first.reportBatchNo) {
          unifiedChatState.batchNo = first.reportBatchNo;
        }
        if (first.lymc) {
          unifiedChatState.lymc = first.lymc;
        }
        if (first.thoughtLevel) {
          unifiedChatState.thoughtLevel = normalizeThoughtLevel(first.thoughtLevel);
        }
        if (first.modelId) {
          unifiedChatState.modelId = first.modelId;
        }
        return first.id;
      }
    }
  } catch (e) {
    console.warn('[unifiedChatBridge] load conversations failed', e);
  }
  const created = await defHttp.post<any>({ url: '/sh/report/agent/conversation' });
  if (created?.conversationId) {
    unifiedChatState.conversationId = created.conversationId;
    if (created.batchNo) {
      unifiedChatState.batchNo = created.batchNo;
    }
    return created.conversationId;
  }
  throw new Error('无法创建统一会话');
}

async function triggerDownload(data: any) {
  const batchNo = data?.batchNo;
  const lybm = data?.lybm;
  const reportId = data?.reportId;
  if (!batchNo && !reportId) {
    return;
  }
  if (!lybm && !reportId) {
    return;
  }
  const chapterNos = data?.chapterNos
    ? String(data.chapterNos)
        .split(',')
        .map((n: string) => Number(n.trim()))
        .filter((n: number) => n >= 1 && n <= 7)
    : undefined;
  try {
    const blob = await downloadReport(batchNo, lybm, chapterNos, reportId);
    const url = window.URL.createObjectURL(new Blob([blob as any]));
    const link = document.createElement('a');
    link.href = url;
    link.download = `山洪报告_${batchNo}.docx`;
    link.click();
    window.URL.revokeObjectURL(url);
  } catch (e) {
    console.error('[unifiedChatBridge] download report failed', e);
  }
}

function handleEventData(item: any, doneRef: { done: boolean }) {
  if (!item || typeof item !== 'object') {
    return;
  }
  const event = item.event;
  const data = item.data || {};
  switch (event) {
    case 'REPORT_PROGRESS':
      emitReportEvent({ type: 'progress', payload: data });
      break;
    case 'REPORT_GRAPH':
      emitReportEvent({ type: 'graph', payload: data });
      break;
    case 'REPORT_OUTLINE':
      emitReportEvent({ type: 'outline', payload: data });
      break;
    case 'REPORT_WATERSHED': {
      const reportChanged = !!data.reportId && data.reportId !== unifiedChatState.reportId;
      const changed = !!data.lybm && data.lybm !== unifiedChatState.lybm;
      if (changed || reportChanged) {
        // 切换流域/报告任务后旧批次不再适用，清空后由工作台按新上下文加载
        unifiedChatState.batchNo = '';
      }
      if (data.reportId) {
        unifiedChatState.reportId = data.reportId;
      }
      if (data.reportName) {
        unifiedChatState.reportName = data.reportName;
      }
      if (data.reportMode) {
        unifiedChatState.reportMode = normalizeReportMode(data.reportMode);
      }
      if (data.activeBatchNo) {
        unifiedChatState.activeBatchNo = data.activeBatchNo;
      }
      if (data.reportMode === 'material' && !data.lybm) {
        unifiedChatState.lybm = '';
        unifiedChatState.lymc = '';
      }
      if (data.lybm) {
        unifiedChatState.lybm = data.lybm;
      }
      if (data.lymc) {
        unifiedChatState.lymc = data.lymc;
      }
      if (data.batchNo) {
        unifiedChatState.batchNo = data.batchNo;
      }
      emitReportEvent({ type: 'watershed', payload: data });
      emitReportEvent({ type: 'reportContext', payload: data });
      break;
    }
    case 'REPORT_REFRESH':
      if (data.batchNo) {
        unifiedChatState.batchNo = data.batchNo;
      }
      if (data.reportId) {
        unifiedChatState.reportId = data.reportId;
      }
      if (data.reportName) {
        unifiedChatState.reportName = data.reportName;
      }
      if (data.reportMode) {
        unifiedChatState.reportMode = normalizeReportMode(data.reportMode);
      }
      emitReportEvent({ type: 'refresh', payload: data });
      break;
    case 'REPORT_DOWNLOAD':
      triggerDownload(data);
      break;
    case 'REPORT_MATERIAL_ANALYSIS':
      emitReportEvent({ type: 'materialAnalysis', payload: data });
      break;
    case 'AGENT_ACTION':
      if (data?.conversationId) {
        unifiedChatState.conversationId = data.conversationId;
      }
      if (data?.batchNo) {
        unifiedChatState.batchNo = data.batchNo;
      }
      if (data?.reportId) {
        unifiedChatState.reportId = data.reportId;
      }
      if (data?.reportName) {
        unifiedChatState.reportName = data.reportName;
      }
      if (data?.reportMode) {
        unifiedChatState.reportMode = normalizeReportMode(data.reportMode);
      }
      if (data?.activeBatchNo) {
        unifiedChatState.activeBatchNo = data.activeBatchNo;
      }
      if (data?.lybm) {
        unifiedChatState.lybm = data.lybm;
      }
      if (data?.lymc) {
        unifiedChatState.lymc = data.lymc;
      }
      emitReportEvent({ type: 'reportContext', payload: data });
      break;
    case 'ERROR':
    case 'FLOW_ERROR':
      emitReportEvent({ type: 'error', payload: data });
      break;
    case 'MESSAGE_END':
      doneRef.done = true;
      break;
    default:
      break;
  }
}

/**
 * 通过统一入口 /airag/chat/send 发送结构化路由动作（用于工作台地图点选生成、大纲确认等后台触发），
 * 消费统一 EventData SSE 并把报告事件广播给工作台面板。
 */
export async function sendUnifiedRouteAction(
  conversationId: string,
  routeCode: string,
  routeArgs: Record<string, any>,
  content: string
): Promise<void> {
  const convId = conversationId || (await ensureUnifiedConversation());
  const base = useGlobSetting().apiUrl || '';
  unifiedChatState.generating = true;
  emitReportEvent({ type: 'generating', payload: true });
  try {
    const resp = await fetch(`${base}/airag/chat/send`, {
      method: 'POST',
      cache: 'no-store',
      headers: {
        'Content-Type': 'application/json;charset=UTF-8',
        Accept: 'text/event-stream',
        'Cache-Control': 'no-cache',
        'X-Access-Token': getToken() || '',
      },
      body: JSON.stringify({
        content,
        conversationId: convId,
        routeCode,
        routeArgs,
        thoughtLevel: unifiedChatState.thoughtLevel || 'off',
        enableThink: (unifiedChatState.thoughtLevel || 'off') !== 'off',
        pagePath: window.location.pathname,
      }),
    });
    if (!resp.ok) {
      throw new Error('HTTP ' + resp.status);
    }
    const reader = resp.body?.getReader();
    if (!reader) {
      return;
    }
    const decoder = new TextDecoder('UTF-8');
    let buffer = '';
    const doneRef = { done: false };
    while (!doneRef.done) {
      const { done, value } = await reader.read();
      if (done) {
        break;
      }
      buffer += decoder.decode(value, { stream: true });
      const parts = buffer.split('\n\n');
      buffer = parts.pop() || '';
      for (const part of parts) {
        if (!part.trim()) {
          continue;
        }
        const dataLines: string[] = [];
        for (const line of part.split('\n')) {
          if (line.startsWith('data:')) {
            dataLines.push(line.slice(5));
          }
        }
        const contentStr = dataLines.join('\n').trim();
        if (!contentStr) {
          continue;
        }
        try {
          handleEventData(JSON.parse(contentStr), doneRef);
        } catch (e) {
          console.warn('[unifiedChatBridge] parse SSE event failed', e);
        }
      }
    }
    buffer += decoder.decode();
    if (buffer.trim() && !doneRef.done) {
      const contentStr = buffer
        .split('\n')
        .filter((l) => l.startsWith('data:'))
        .map((l) => l.slice(5))
        .join('\n')
        .trim();
      if (contentStr) {
        try {
          handleEventData(JSON.parse(contentStr), doneRef);
        } catch (e) {
          // ignore
        }
      }
    }
  } finally {
    unifiedChatState.generating = false;
    emitReportEvent({ type: 'generating', payload: false });
  }
}