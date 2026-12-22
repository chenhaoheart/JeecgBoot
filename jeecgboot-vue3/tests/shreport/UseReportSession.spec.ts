/**
 * useReportSession：资料报告任务（reportId）加载章节与导出。
 */
jest.mock('/@/views/super/airag/shreport/ShReportAssistant.api', () => ({
  createConversation: jest.fn(),
  bindModel: jest.fn().mockResolvedValue({}),
  bindWatershed: jest.fn().mockResolvedValue({}),
  getAgentModels: jest.fn().mockResolvedValue([]),
  getContext: jest.fn().mockResolvedValue({}),
  getCurrentReportTask: jest.fn().mockResolvedValue(null),
  getWatersheds: jest.fn().mockResolvedValue([]),
  getQcIssues: jest.fn().mockResolvedValue([]),
  getChapterList: jest.fn().mockResolvedValue([]),
  downloadReport: jest.fn(),
  auditChapter: jest.fn(),
  regenerateChapter: jest.fn(),
  saveChapter: jest.fn(),
  listMaterials: jest.fn().mockResolvedValue([]),
  uploadMaterial: jest.fn(),
  updateMaterial: jest.fn(),
  deleteMaterial: jest.fn(),
  reparseMaterial: jest.fn(),
  previewMaterialBlob: jest.fn(),
  materialAccept: '.xlsx',
  getMaterialAnalysis: jest.fn().mockResolvedValue(null),
  analyzeMaterials: jest.fn(),
  ensureReportTask: jest.fn(),
  createReportTask: jest.fn(),
  switchReportTask: jest.fn(),
  updateReportTask: jest.fn(),
  linkReportTaskWatershed: jest.fn(),
  unlinkReportTaskWatershed: jest.fn(),
  listReportTasks: jest.fn().mockResolvedValue([]),
}));

jest.mock('/@/store/modules/user', () => ({
  useUserStore: () => ({ getUserInfo: { id: 'u1', username: 'admin' } }),
}));

jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => {
  const state = require('vue').reactive({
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
  return {
    unifiedChatState: state,
    focusConversationSignal: { value: null },
    applyReportContext: jest.fn((ctx: any) => {
      if (!ctx) return;
      if (ctx.batchNo != null) state.batchNo = String(ctx.batchNo || '');
      if (ctx.activeBatchNo != null) state.activeBatchNo = String(ctx.activeBatchNo || '');
      if (ctx.lybm != null) state.lybm = String(ctx.lybm || '');
      if (ctx.lymc != null) state.lymc = String(ctx.lymc || '');
      if (ctx.reportId != null) state.reportId = String(ctx.reportId || '');
      if (ctx.reportName != null) state.reportName = String(ctx.reportName || '');
      if (ctx.reportMode != null) state.reportMode = String(ctx.reportMode || '');
    }),
    applySessionMeta: jest.fn(),
    ensureUnifiedConversation: jest.fn().mockResolvedValue('c-1'),
    requestFocusConversation: jest.fn(),
    sendUnifiedRouteAction: jest.fn().mockResolvedValue(undefined),
  };
});

const apiMock = require('/@/views/super/airag/shreport/ShReportAssistant.api');
const { unifiedChatState } = require('/@/views/super/airag/shreport/unifiedChatBridge');
const { useReportSession } = require('/@/views/super/airag/shreport/useReportSession');

async function flush() {
  await new Promise((resolve) => setTimeout(resolve, 30));
}

describe('useReportSession - 资料报告任务', () => {
  beforeEach(async () => {
    unifiedChatState.conversationId = 'c-1';
    unifiedChatState.batchNo = '';
    unifiedChatState.activeBatchNo = '';
    unifiedChatState.lybm = '';
    unifiedChatState.lymc = '';
    unifiedChatState.reportId = '';
    unifiedChatState.reportName = '';
    unifiedChatState.reportMode = '';
    unifiedChatState.generating = false;
    Object.values(apiMock).forEach((fn: any) => {
      if (fn && typeof fn.mockReset === 'function') {
        fn.mockReset();
      }
    });
    apiMock.getAgentModels.mockResolvedValue([]);
    apiMock.getContext.mockResolvedValue({});
    apiMock.getCurrentReportTask.mockResolvedValue(null);
    apiMock.getWatersheds.mockResolvedValue([]);
    apiMock.getQcIssues.mockResolvedValue([]);
    apiMock.getChapterList.mockResolvedValue([]);
    apiMock.listReportTasks.mockResolvedValue([]);
    global.URL.createObjectURL = jest.fn(() => 'blob:mock');
    global.URL.revokeObjectURL = jest.fn();
    HTMLAnchorElement.prototype.click = jest.fn();
  });

  test('按 reportId 加载章节并恢复任务上下文', async () => {
    apiMock.getContext.mockResolvedValue({
      batchNo: 'BM1',
      reportId: 'RPT1',
      reportName: '北川河020小流域',
      reportMode: 'material',
      activeBatchNo: 'BM1',
    });
    apiMock.getChapterList.mockResolvedValue([
      {
        id: 'ch1',
        batchNo: 'BM1',
        reportId: 'RPT1',
        lymc: '北川河020小流域',
        chapterNo: 1,
        chapterName: '一、流域概况',
        content: '正文',
        status: '待审核',
      },
    ]);
    const session = useReportSession();
    await session.init();
    await flush();
    expect(session.reportId.value).toBe('RPT1');
    expect(session.reportName.value).toBe('北川河020小流域');
    expect(apiMock.getChapterList).toHaveBeenCalledWith('BM1', undefined, 'RPT1');
    expect(session.chapters.value.length).toBe(1);
    expect(session.canExport.value).toBe(true);
  });

  test('资料报告导出按 reportId 调用下载接口', async () => {
    unifiedChatState.batchNo = 'BM1';
    unifiedChatState.activeBatchNo = 'BM1';
    unifiedChatState.reportId = 'RPT1';
    unifiedChatState.reportName = '北川河020小流域';
    unifiedChatState.reportMode = 'material';
    apiMock.downloadReport.mockResolvedValue(new Blob(['docx']));
    const session = useReportSession();
    session.chapters.value = [
      {
        id: 'ch1',
        batchNo: 'BM1',
        reportId: 'RPT1',
        chapterNo: 1,
        chapterName: '一、流域概况',
        content: '正文',
        status: '待审核',
        auditNote: '',
        updateTime: '',
      },
    ] as any;
    apiMock.getContext.mockResolvedValue({
      batchNo: 'BM1',
      reportId: 'RPT1',
      reportName: '北川河020小流域',
      reportMode: 'material',
      activeBatchNo: 'BM1',
    });
    await session.exportReport([1]);
    expect(apiMock.downloadReport).toHaveBeenCalledWith('BM1', undefined, [1], 'RPT1');
  });
});