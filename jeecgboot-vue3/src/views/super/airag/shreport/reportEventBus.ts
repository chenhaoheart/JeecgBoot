/**
 * 报告事件总线：通用 AI 对话框收到统一 SSE 报告事件后广播给报告工作台面板，
 * 让章节面板 / 流水线 / 大纲确认 / 工具栏在对话框收起或页面切换后仍能同步刷新。
 */
export type ReportEventType =
  | 'progress'
  | 'refresh'
  | 'graph'
  | 'outline'
  | 'watershed'
  | 'download'
  | 'error'
  | 'generating'
  | 'materialAnalysis'
  | 'reportContext'
  | 'task';

export interface ReportEvent {
  type: ReportEventType;
  payload?: any;
}

type Listener = (event: ReportEvent) => void;

const listeners = new Set<Listener>();

export function onReportEvent(fn: Listener): () => void {
  listeners.add(fn);
  return () => {
    listeners.delete(fn);
  };
}

export function emitReportEvent(event: ReportEvent) {
  if (!event) {
    return;
  }
  listeners.forEach((fn) => {
    try {
      fn(event);
    } catch (e) {
      console.warn('[reportEventBus] listener error', e);
    }
  });
}