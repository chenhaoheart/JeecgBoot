/**
 * 对话融合前端桥接：报告事件总线与 agentAction 跳转（沿用统一会话，不再 handoff）。
 */
jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => {
  const state = require('vue').reactive({
    conversationId: '',
    title: '',
    batchNo: '',
    lybm: '',
    lymc: '',
    thoughtLevel: 'off',
    modelId: '',
    modelLabel: '',
    generating: false,
  });
  return {
    unifiedChatState: state,
    focusConversationSignal: { value: null },
    applyReportContext: jest.fn((ctx: any) => {
      if (ctx?.batchNo != null) state.batchNo = String(ctx.batchNo || '');
      if (ctx?.lybm != null) state.lybm = String(ctx.lybm || '');
      if (ctx?.lymc != null) state.lymc = String(ctx.lymc || '');
    }),
    applySessionMeta: jest.fn(),
    ensureUnifiedConversation: jest.fn().mockResolvedValue('c-1'),
    requestFocusConversation: jest.fn(),
    sendUnifiedRouteAction: jest.fn().mockResolvedValue(undefined),
  };
});

import { onReportEvent, emitReportEvent } from '/@/views/super/airag/shreport/reportEventBus';
import { runAgentAction, REPORT_ASSISTANT_PATH } from '/@/views/dashboard/ai/agentAction';
import { unifiedChatState } from '/@/views/super/airag/shreport/unifiedChatBridge';

describe('对话融合 - 报告事件总线与 agentAction', () => {
  test('事件总线支持订阅/退订与类型透传', () => {
    const received: any[] = [];
    const off = onReportEvent((e) => received.push(e));
    emitReportEvent({ type: 'progress', payload: { chapterNo: 3, status: '生成中' } });
    emitReportEvent({ type: 'refresh', payload: { batchNo: 'B1' } });
    off();
    emitReportEvent({ type: 'graph', payload: {} });
    expect(received).toHaveLength(2);
    expect(received[0].type).toBe('progress');
    expect(received[1].payload.batchNo).toBe('B1');
  });

  test('报告动作沿用 conversationId 跳转工作台并写入全局报告上下文', () => {
    const pushed: any[] = [];
    const router: any = {
      currentRoute: { value: { path: '/dashboard/ai' } },
      getRoutes: () => [{ path: REPORT_ASSISTANT_PATH }, { path: '/dashboard/ai' }],
      resolve: (p: string) => ({ matched: [{ path: p }] }),
      push: (p: any) => pushed.push(p),
    };
    const handled = runAgentAction(router, {
      type: 'report',
      action: 'generate',
      path: REPORT_ASSISTANT_PATH,
      conversationId: 'conv-9',
      batchNo: 'B-9',
      lybm: 'W1',
      lymc: '大崖沟流域',
    });
    expect(handled).toBe(true);
    expect(pushed).toEqual([REPORT_ASSISTANT_PATH]);
    expect(unifiedChatState.conversationId).toBe('conv-9');
    expect(unifiedChatState.batchNo).toBe('B-9');
    expect(unifiedChatState.lybm).toBe('W1');
    expect(unifiedChatState.lymc).toBe('大崖沟流域');
  });

  test('已在工作台时不再重复跳转', () => {
    const pushed: any[] = [];
    const router: any = {
      currentRoute: { value: { path: REPORT_ASSISTANT_PATH } },
      getRoutes: () => [{ path: REPORT_ASSISTANT_PATH }],
      resolve: (p: string) => ({ matched: [{ path: p }] }),
      push: (p: any) => pushed.push(p),
    };
    const handled = runAgentAction(router, { type: 'report', path: REPORT_ASSISTANT_PATH, conversationId: 'conv-10' });
    expect(handled).toBe(true);
    expect(pushed.length).toBe(0);
    expect(unifiedChatState.conversationId).toBe('conv-10');
  });
});