/**
 * 山洪报告助手 - 顶部工具栏 ReportToolbar 测试
 *
 * 覆盖改造后的顶部操作区：
 * 1. “AI 对话”按钮打开全局通用 AI 对话框（不再有独立聊天窗）
 * 2. 导出按钮：有正文的章节即可导出，不必全部审核通过
 */

jest.mock('/@/views/super/airag/shreport/ShReportAssistant.api', () => ({
  createConversation: jest.fn(),
  bindModel: jest.fn().mockResolvedValue({}),
  bindWatershed: jest.fn().mockResolvedValue({}),
  getAgentModels: jest.fn().mockResolvedValue([]),
  getContext: jest.fn().mockResolvedValue({}),
  getWatersheds: jest.fn().mockResolvedValue([]),
  getQcIssues: jest.fn().mockResolvedValue([]),
  getChapterList: jest.fn().mockResolvedValue([]),
  downloadReport: jest.fn(),
}));

jest.mock('/@/store/modules/user', () => ({
  useUserStore: () => ({ getUserInfo: { id: 'u1', username: 'admin' } }),
}));

jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => ({
  unifiedChatState: require('vue').reactive({
    conversationId: 'c-1',
    title: '当前对话',
    batchNo: 'B-1',
    lybm: '',
    lymc: '',
    thoughtLevel: 'off',
    modelId: '',
    modelLabel: '',
    generating: false,
  }),
  focusConversationSignal: { value: null },
  applyReportContext: jest.fn(),
  applySessionMeta: jest.fn(),
  ensureUnifiedConversation: jest.fn().mockResolvedValue('c-1'),
  requestFocusConversation: jest.fn(),
  sendUnifiedRouteAction: jest.fn().mockResolvedValue(undefined),
}));

jest.mock('/@/views/dashboard/ai/components/float/useAiAssistant', () => ({
  useAiAssistant: () => ({ visible: { value: false }, openAiAssistant: jest.fn() }),
}));

jest.mock('ant-design-vue', () => ({
  message: { warning: jest.fn(), error: jest.fn(), success: jest.fn(), info: jest.fn() },
}));

jest.mock('@ant-design/icons-vue', () => ({
  DownloadOutlined: { name: 'DownloadOutlined', template: '<i class="icon-download" />' },
  EnvironmentOutlined: { name: 'EnvironmentOutlined', template: '<i class="icon-env" />' },
  FileDoneOutlined: { name: 'FileDoneOutlined', template: '<i class="icon-file" />' },
  LoadingOutlined: { name: 'LoadingOutlined', template: '<i class="icon-loading" />' },
  PartitionOutlined: { name: 'PartitionOutlined', template: '<i class="icon-partition" />' },
  RobotOutlined: { name: 'RobotOutlined', template: '<i class="icon-robot" />' },
}));

import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';

const ReportToolbar = require('/@/views/super/airag/shreport/components/ReportToolbar.vue').default;
const { useReportSession } = require('/@/views/super/airag/shreport/useReportSession');
const { unifiedChatState } = require('/@/views/super/airag/shreport/unifiedChatBridge');

async function flush() {
  await new Promise((resolve) => setTimeout(resolve, 20));
}

async function mountToolbar() {
  const wrapper = mount(ReportToolbar, {
    props: { graphOpen: false },
    global: {
      components: {
        'a-button': { name: 'AButtonStub', props: ['disabled', 'loading', 'type'], template: '<button :disabled="disabled"><slot /><slot name="icon" /></button>' },
        'a-tooltip': { name: 'ATooltipStub', template: '<span><slot /></span>' },
      },
    },
  });
  await flush();
  return wrapper;
}

describe('山洪报告助手 - 顶部工具栏', () => {
  beforeEach(async () => {
    unifiedChatState.conversationId = 'c-1';
    unifiedChatState.batchNo = 'B-1';
    unifiedChatState.lybm = '';
    unifiedChatState.lymc = '';
    unifiedChatState.generating = false;
    await useReportSession().init();
  });

  test('展示 AI 对话、流水线、导出 Word 入口', async () => {
    const wrapper = await mountToolbar();
    expect(wrapper.text()).toContain('AI 对话');
    expect(wrapper.text()).toContain('流水线');
    expect(wrapper.text()).toContain('导出 Word');
    wrapper.unmount();
  });

  test('导出按钮：有可导出章节即可点击，不必全部审核通过', async () => {
    const { chapters } = useReportSession();
    unifiedChatState.lybm = 'W1';
    unifiedChatState.lymc = '甲流域';

    const wrapper = await mountToolbar();
    await flush();

    chapters.value = Array.from({ length: 7 }, (_, i) => ({
      id: `c${i}`,
      batchNo: 'B-2',
      lybm: 'W1',
      chapterNo: i + 1,
      chapterName: `第${i + 1}章`,
      content: '',
      status: '待审核',
      auditNote: '',
      updateTime: '',
    }));
    await nextTick();

    const exportBtn = wrapper.findAllComponents({ name: 'AButtonStub' }).at(-1)!;
    expect(exportBtn.props('disabled')).toBe(true);

    chapters.value[0].content = '第一章正文';
    chapters.value[0].status = '待审核';
    await nextTick();
    expect(exportBtn.props('disabled')).toBe(false);

    wrapper.unmount();
  });
});