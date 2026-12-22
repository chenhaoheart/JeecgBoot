/**
 * 资料面板（资料独立报告模式）：无需绑定流域即可上传/分析/生成，首次上传自动创建报告任务。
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
  uploadMaterial: jest.fn().mockResolvedValue({ id: 1 }),
  updateMaterial: jest.fn().mockResolvedValue({}),
  deleteMaterial: jest.fn().mockResolvedValue({}),
  reparseMaterial: jest.fn().mockResolvedValue({}),
  previewMaterialBlob: jest.fn(),
  materialAccept: '.xlsx,.pdf,.jpg',
  getMaterialAnalysis: jest.fn().mockResolvedValue(null),
  analyzeMaterials: jest.fn().mockResolvedValue({}),
  ensureReportTask: jest.fn().mockResolvedValue({ reportId: 'RPT-NEW', reportName: '北川河020小流域', mode: 'material', activeBatchNo: 'BM1' }),
  createReportTask: jest.fn().mockResolvedValue({ reportId: 'RPT-NEW2', reportName: '新报告', mode: 'material', activeBatchNo: 'BM2' }),
  switchReportTask: jest.fn().mockResolvedValue({}),
  updateReportTask: jest.fn().mockResolvedValue({}),
  linkReportTaskWatershed: jest.fn().mockResolvedValue({}),
  unlinkReportTaskWatershed: jest.fn().mockResolvedValue({}),
  listReportTasks: jest.fn().mockResolvedValue([]),
}));

jest.mock('/@/store/modules/user', () => ({
  useUserStore: () => ({ getUserInfo: { id: 'u1', username: 'admin' } }),
}));

jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => {
  const state = require('vue').reactive({
    conversationId: 'c-1',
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

jest.mock('ant-design-vue', () => ({
  message: { warning: jest.fn(), error: jest.fn(), success: jest.fn(), info: jest.fn() },
  Modal: {
    confirm: jest.fn((opts: any) => {
      if (opts?.onOk) opts.onOk();
    }),
  },
}));

jest.mock('@ant-design/icons-vue', () => ({
  DeleteOutlined: { name: 'DeleteOutlined', template: '<i />' },
  ExperimentOutlined: { name: 'ExperimentOutlined', template: '<i />' },
  EyeOutlined: { name: 'EyeOutlined', template: '<i />' },
  RobotOutlined: { name: 'RobotOutlined', template: '<i />' },
  FileExcelOutlined: { name: 'FileExcelOutlined', template: '<i />' },
  FileImageOutlined: { name: 'FileImageOutlined', template: '<i />' },
  FilePdfOutlined: { name: 'FilePdfOutlined', template: '<i />' },
  FileTextOutlined: { name: 'FileTextOutlined', template: '<i />' },
  FileWordOutlined: { name: 'FileWordOutlined', template: '<i />' },
  InboxOutlined: { name: 'InboxOutlined', template: '<i />' },
  RedoOutlined: { name: 'RedoOutlined', template: '<i />' },
  ReloadOutlined: { name: 'ReloadOutlined', template: '<i />' },
  UploadOutlined: { name: 'UploadOutlined', template: '<i />' },
}));

import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';

const ShMaterialPanel = require('/@/views/super/airag/shreport/components/ShMaterialPanel.vue').default;
const apiMock = require('/@/views/super/airag/shreport/ShReportAssistant.api');
const { useReportSession } = require('/@/views/super/airag/shreport/useReportSession');
const { unifiedChatState, sendUnifiedRouteAction } = require('/@/views/super/airag/shreport/unifiedChatBridge');
const { message } = require('ant-design-vue');

async function flush() {
  await new Promise((resolve) => setTimeout(resolve, 30));
  await nextTick();
}

async function mountPanel() {
  const wrapper = mount(ShMaterialPanel, {
    global: {
      components: {
        'a-button': {
          name: 'AButtonStub',
          props: ['disabled', 'loading', 'type', 'size'],
          template: '<button class="btn-stub" :disabled="disabled"><slot name="icon" /><slot /></button>',
        },
        'a-input': {
          name: 'AInputStub',
          props: ['value', 'placeholder', 'size'],
          inheritAttrs: false,
          emits: ['update:value'],
          template: '<input class="input-stub" :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
        },
        'a-upload': {
          name: 'AUploadStub',
          props: ['accept', 'showUploadList', 'multiple', 'customRequest'],
          template: '<div class="upload-stub"><slot /></div>',
        },
        'a-select': { name: 'ASelectStub', props: ['value', 'options'], template: '<div class="select-stub"><slot /></div>' },
        'a-select-option': { name: 'ASelectOptionStub', template: '<option><slot /></option>' },
        'a-auto-complete': { name: 'AAutoCompleteStub', props: ['value'], template: '<div class="auto-stub"><slot /></div>' },
        'a-checkbox-group': { name: 'ACheckboxGroupStub', template: '<div><slot /></div>' },
        'a-checkbox': { name: 'ACheckboxStub', template: '<label><slot /></label>' },
        'a-tooltip': { name: 'ATooltipStub', template: '<span><slot /></span>' },
      },
    },
  });
  await flush();
  return wrapper;
}

describe('资料面板 - 资料独立生成报告模式', () => {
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
    apiMock.listMaterials.mockResolvedValue([]);
    apiMock.getMaterialAnalysis.mockResolvedValue(null);
    apiMock.listReportTasks.mockResolvedValue([]);
    apiMock.ensureReportTask.mockResolvedValue({
      reportId: 'RPT-NEW',
      reportName: '北川河020小流域',
      mode: 'material',
      activeBatchNo: 'BM1',
    });
    apiMock.uploadMaterial.mockResolvedValue({ id: 1, reportId: 'RPT-NEW', reportName: '北川河020小流域' });
    (sendUnifiedRouteAction as jest.Mock).mockResolvedValue(undefined);
    message.warning.mockReset();
    message.error.mockReset();
    message.success.mockReset();
    message.info.mockReset();
    await useReportSession().init();
  });

  test('未绑定流域不显示阻断，可直接上传资料并展示资料独立模式', async () => {
    unifiedChatState.reportId = 'RPT1';
    unifiedChatState.reportName = '北川河020小流域';
    unifiedChatState.reportMode = 'material';
    unifiedChatState.batchNo = 'BM1';
    const wrapper = await mountPanel();
    const text = wrapper.text();
    expect(text).toContain('资料独立模式');
    expect((wrapper.find('input[placeholder*="报告名称"]').element as HTMLInputElement).value).toBe('北川河020小流域');
    expect(text).toContain('上传资料');
    expect(text).toContain('根据资料生成报告');
    expect(text).not.toContain('未绑定流域');
    expect(text).not.toContain('还没有绑定流域');
    wrapper.unmount();
  });

  test('首次上传自动创建资料报告任务并带上 reportId', async () => {
    const wrapper = await mountPanel();
    const upload = wrapper.findComponent({ name: 'AUploadStub' });
    expect(upload.exists()).toBe(true);
    const file = new File(['hello'], '报告用表.xlsx');
    const req = { file, onSuccess: jest.fn(), onError: jest.fn() };
    (upload.props('customRequest') as any)(req);
    await flush();
    expect(apiMock.ensureReportTask).toHaveBeenCalledWith({ conversationId: 'c-1', reportName: undefined });
    expect(apiMock.uploadMaterial).toHaveBeenCalled();
    const callArgs = apiMock.uploadMaterial.mock.calls[0];
    expect(callArgs[1]).toBe('c-1');
    expect(callArgs[2]).toBe('RPT-NEW');
    expect(unifiedChatState.reportId).toBe('RPT-NEW');
    expect(message.success).toHaveBeenCalled();
    wrapper.unmount();
  });

  test('根据资料生成报告只传 reportId，不强制流域', async () => {
    unifiedChatState.reportId = 'RPT1';
    unifiedChatState.reportName = '北川河020小流域';
    unifiedChatState.reportMode = 'material';
    unifiedChatState.batchNo = 'BM1';
    apiMock.listMaterials.mockResolvedValue([
      { id: 1, reportId: 'RPT1', fileName: '报告用表.xlsx', parseStatus: 'ready' },
    ]);
    const wrapper = await mountPanel();
    const genBtn = wrapper.findAll('.btn-stub').find((b) => b.text().includes('根据资料生成报告'));
    expect(genBtn).toBeTruthy();
    expect(genBtn!.attributes('disabled')).toBeUndefined();
    await genBtn!.trigger('click');
    await flush();
    expect(sendUnifiedRouteAction).toHaveBeenCalled();
    const [cid, routeCode, routeArgs] = (sendUnifiedRouteAction as jest.Mock).mock.calls[0];
    expect(cid).toBe('c-1');
    expect(routeCode).toBe('flood_report_agent');
    expect(routeArgs.action).toBe('generate_from_materials');
    expect(routeArgs.reportId).toBe('RPT1');
    expect(routeArgs.watershed).toBeUndefined();
    expect(routeArgs.watershedCode).toBeUndefined();
    wrapper.unmount();
  });
});