/**
 * chat.vue 新建对话导航集成：空会话展示、有消息/非空分组隐藏、prologue 不误判为消息、
 * 点击结构化项传 routeCode+routeArgs、普通项仅发 prompt、普通应用保留 presetQuestion。
 */
jest.mock('vue-router', () => ({
  useRoute: () => ({ path: '/dashboard/ai', query: {} }),
}));

jest.mock('lodash-es', () => ({
  cloneDeep: (value: any) => (value == null ? value : JSON.parse(JSON.stringify(value))),
}));

jest.mock('ant-design-vue', () => ({
  message: {
    config: jest.fn(),
    warning: jest.fn(),
    error: jest.fn(),
    success: jest.fn(),
    info: jest.fn(),
  },
  Tabs: { name: 'TabsStub', template: '<div />' },
}));

jest.mock('@ant-design/icons-vue', () => ({
  CheckOutlined: { name: 'CheckOutlined', template: '<i />' },
  DownOutlined: { name: 'DownOutlined', template: '<i />' },
}));

jest.mock('@/utils/http/axios', () => ({
  defHttp: {
    get: jest.fn().mockResolvedValue([]),
    post: jest.fn(),
  },
}));

jest.mock('@/utils/common/compUtils', () => ({
  calculateFileSize: jest.fn(),
  getFileAccessHttpUrl: jest.fn((v: any) => v),
  getFileIcon: jest.fn(() => 'ant-design:file-outlined'),
  getHeaders: jest.fn(() => ({})),
  getFileIconColor: jest.fn(() => '#000'),
}));

jest.mock('@/components/Preview', () => ({
  createImgPreview: jest.fn(),
}));

jest.mock('@/hooks/web/useAppInject', () => {
  const { ref } = require('vue');
  return {
    useAppInject: () => ({ getIsMobile: ref(false) }),
  };
});

jest.mock('@/hooks/setting', () => ({
  useGlobSetting: () => ({ uploadUrl: '/sys/common/upload' }),
}));

jest.mock('/@/components/Icon', () => ({
  Icon: {
    name: 'IconStub',
    props: ['icon', 'size'],
    template: '<i class="icon-stub" :data-icon="icon" />',
  },
}));

jest.mock('@jeecg/aiflow', () => ({
  buildFlowOutputSegments: jest.fn(() => []),
}));

jest.mock('/@/views/super/airag/shreport/ShReportAssistant.api', () => ({
  downloadReport: jest.fn(),
}));

jest.mock('/@/views/super/airag/shreport/reportEventBus', () => ({
  emitReportEvent: jest.fn(),
}));

jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => {
  const { reactive } = require('vue');
  return {
    unifiedChatState: reactive({
      conversationId: '',
      title: '',
      batchNo: '',
      lybm: '',
      lymc: '',
      thoughtLevel: 'off',
      modelId: '',
      modelLabel: '',
      generating: false,
    }),
    applyReportContext: jest.fn(),
    normalizeThoughtLevel: jest.fn((v: any) => v || 'off'),
  };
});

jest.mock('/@/views/super/airag/aiapp/chat/chatError', () => ({
  getChatErrorMessage: jest.fn(() => '请求失败'),
}));

jest.mock('/@/views/super/airag/aiapp/chat/useVoiceInput', () => {
  const { ref } = require('vue');
  return {
    useVoiceInput: () => ({
      state: ref('idle'),
      showVoiceBar: ref(false),
      volume: ref(0),
      elapsedText: ref('0:00'),
      maxDurationText: ref('2:00'),
      sessionTotalSec: ref(0),
      processingText: ref(''),
      degradedMode: ref(false),
      retryable: ref(false),
      canCorrectAll: ref(false),
      liveMessage: ref(''),
      voiceTooltip: ref('语音输入'),
      voiceDisabled: ref(false),
      limits: { maxSessionSec: 120 },
      init: jest.fn(),
      dispose: jest.fn(),
      resetAll: jest.fn(),
      probeStatus: jest.fn().mockResolvedValue(undefined),
      toggle: jest.fn(),
      cancel: jest.fn(),
      stop: jest.fn(),
      retry: jest.fn(),
      correctAll: jest.fn(),
      handleCompositionStart: jest.fn(),
      handleCompositionEnd: jest.fn(),
    }),
  };
});

jest.mock('/@/views/super/airag/aiapp/chat/js/useScroll', () => {
  const { ref } = require('vue');
  return {
    useScroll: () => ({
      scrollRef: ref(null),
      scrollToBottom: jest.fn(),
      scrollToBottomIfAuto: jest.fn(),
      scrollToBottomIfAtBottom: jest.fn(),
      scrollToTop: jest.fn(),
    }),
  };
});

jest.mock('/@/views/super/airag/aiapp/chat/chatMessage.vue', () => ({
  __esModule: true,
  default: {
    name: 'ChatMessageStub',
    props: ['text', 'inversion'],
    template: '<div class="chat-message-stub" :data-inversion="inversion">{{ text }}</div>',
  },
}));

jest.mock('/@/views/super/airag/aiapp/chat/presetQuestion.vue', () => ({
  __esModule: true,
  default: {
    name: 'PresetQuestionStub',
    props: ['quickCommandData'],
    template:
      '<div class="preset-stub"><span v-for="(q, i) in (quickCommandData || [])" :key="i" class="quick-cmd">{{ q.name }}</span></div>',
  },
}));

import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';

const Chat = require('/@/views/super/airag/aiapp/chat/chat.vue').default;
const { defHttp } = require('@/utils/http/axios');

const stubs = {
  'a-button': {
    name: 'AButtonStub',
    inheritAttrs: false,
    template: '<button class="ant-btn-stub" @click="$emit(\'click\', $event)"><slot /></button>',
  },
  'a-textarea': {
    name: 'ATextareaStub',
    inheritAttrs: false,
    props: ['value'],
    template: '<textarea class="textarea-stub" />',
  },
  'a-tooltip': { name: 'ATooltipStub', template: '<span class="tooltip-stub"><slot /></span>' },
  'a-popover': { name: 'APopoverStub', template: '<span class="popover-stub"><slot /></span>' },
  'a-dropdown': { name: 'ADropdownStub', template: '<span class="dropdown-stub"><slot /></span>' },
  'a-menu': { name: 'AMenuStub', template: '<div class="menu-stub"><slot /></div>' },
  'a-menu-item': { name: 'AMenuItemStub', template: '<div class="menu-item-stub"><slot /></div>' },
  'a-upload': { name: 'AUploadStub', template: '<div class="upload-stub"><slot /></div>' },
  'a-divider': { name: 'ADividerStub', template: '<hr />' },
};

function makeGuide(overrides: Record<string, any> = {}): any {
  return {
    enabled: true,
    title: '你好，我是山水安澜智能助手',
    subtitle: '可以直接提问，也可以从下面选择常用操作开始',
    tips: ['提示一'],
    groups: [
      {
        code: 'navigate',
        title: '页面导航',
        description: '打开系统功能页面',
        icon: 'ant-design:compass-outlined',
        items: [
          {
            id: 'g1',
            title: '打开一张图',
            description: '进入山洪灾害一张图',
            icon: 'ant-design:environment-outlined',
            prompt: '打开一张图',
            routeCode: 'open_page',
            routeArgs: { keyword: '一张图' },
          },
          {
            id: 'g2',
            title: '普通问答项',
            description: '纯文本命令',
            prompt: '什么是山洪危险区',
          },
        ],
      },
    ],
    ...overrides,
  };
}

async function flush() {
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
}

function mountChat(props: Record<string, any> = {}) {
  return mount(Chat, {
    props: {
      uuid: 'conv-guide-1',
      url: '/airag/chat/send',
      type: 'view',
      formState: { id: 'app-general', type: 'chatSimple' },
      historyData: [],
      chatTitle: '新建聊天',
      prologue: '你好，我是智能助手',
      presetQuestion: '',
      quickCommandData: [],
      usingContext: true,
      showContextButton: false,
      sessionMeta: {},
      agentGuide: null,
      ...props,
    },
    global: { stubs },
  });
}

describe('chat.vue agent guide', () => {
  beforeEach(() => {
    defHttp.post.mockRejectedValue({ code: 'ERR' });
  });

  it('shows guide for new empty conversation and hides presetQuestion', async () => {
    const wrapper = mountChat({ agentGuide: makeGuide() });
    await flush();

    expect(wrapper.find('.agent-guide-panel').exists()).toBe(true);
    expect(wrapper.find('.agent-guide-title').text()).toBe('你好，我是山水安澜智能助手');
    expect(wrapper.findAll('.agent-guide-item').length).toBe(2);
    // guide 展示时隐藏底部 presetQuestion 快捷指令栏
    expect(wrapper.find('.preset-stub').exists()).toBe(false);
  });

  it('treats prologue welcome message as empty conversation', async () => {
    const wrapper = mountChat({
      agentGuide: makeGuide(),
      prologue: '欢迎使用通用智能体',
      chatTitle: '新建聊天',
    });
    await flush();

    // topChat(prologue) 生成的 key='prologue' 欢迎语不影响空会话判定
    expect(wrapper.findAll('.chat-message-stub').length).toBe(1);
    expect(wrapper.find('.chat-message-stub').text()).toContain('欢迎使用通用智能体');
    expect(wrapper.find('.agent-guide-panel').exists()).toBe(true);
  });

  it('hides guide when history conversation has messages and keeps presetQuestion', async () => {
    const wrapper = mountChat({
      agentGuide: makeGuide(),
      historyData: [
        { content: '之前的问题', inversion: 'user' },
        { content: '之前的回答', inversion: 'ai' },
      ],
      presetQuestion: '[{"name":"预设问题"}]',
    });
    await flush();

    expect(wrapper.find('.agent-guide-panel').exists()).toBe(false);
    expect(wrapper.find('.preset-stub').exists()).toBe(true);
  });

  it('does not show guide for normal AI app (no agentGuide) and keeps quickCommand presetQuestion', async () => {
    const wrapper = mountChat({
      agentGuide: null,
      formState: { id: 'app-normal', type: 'chatSimple' },
      prologue: '',
      presetQuestion: '',
      quickCommandData: [
        { name: '快捷指令一', descr: '内容一' },
        { name: '快捷指令二', descr: '内容二' },
      ],
    });
    await flush();

    expect(wrapper.find('.agent-guide-panel').exists()).toBe(false);
    expect(wrapper.find('.preset-stub').exists()).toBe(true);
    expect(wrapper.findAll('.quick-cmd').length).toBe(2);
    expect(wrapper.find('.quick-cmd').text()).toBe('快捷指令一');
  });

  it('hides guide when disabled or groups empty', async () => {
    const disabled = mountChat({ agentGuide: makeGuide({ enabled: false }) });
    await flush();
    expect(disabled.find('.agent-guide-panel').exists()).toBe(false);
    expect(disabled.find('.preset-stub').exists()).toBe(true);
    disabled.unmount();

    const empty = mountChat({ agentGuide: makeGuide({ groups: [] }) });
    await flush();
    expect(empty.find('.agent-guide-panel').exists()).toBe(false);
    expect(empty.find('.preset-stub').exists()).toBe(true);
    empty.unmount();
  });

  it('sends structured routeCode+routeArgs when clicking a route item', async () => {
    const wrapper = mountChat({ agentGuide: makeGuide() });
    await flush();

    const items = wrapper.findAll('.agent-guide-item');
    await items[0].trigger('click');
    await flush();

    expect(defHttp.post).toHaveBeenCalled();
    const payload = defHttp.post.mock.calls[0][0].params;
    expect(payload.content).toBe('打开一张图');
    expect(payload.routeCode).toBe('open_page');
    expect(payload.routeArgs).toEqual({ keyword: '一张图' });
    // 发送后 user 消息出现，guide 自动隐藏，presetQuestion 恢复
    expect(wrapper.find('.agent-guide-panel').exists()).toBe(false);
    expect(wrapper.find('.preset-stub').exists()).toBe(true);
    expect(wrapper.findAll('.chat-message-stub').some((m) => m.text().includes('打开一张图'))).toBe(true);
  });

  it('sends only prompt when clicking a plain item without routeArgs', async () => {
    const wrapper = mountChat({ agentGuide: makeGuide() });
    await flush();

    const items = wrapper.findAll('.agent-guide-item');
    await items[1].trigger('click');
    await flush();

    expect(defHttp.post).toHaveBeenCalled();
    const payload = defHttp.post.mock.calls[0][0].params;
    expect(payload.content).toBe('什么是山洪危险区');
    expect(payload.routeCode).toBeUndefined();
    expect(payload.routeArgs).toBeUndefined();
    expect(wrapper.find('.agent-guide-panel').exists()).toBe(false);
  });

  it('falls back to plain prompt when routeArgs is empty object', async () => {
    const guide = makeGuide();
    guide.groups[0].items[0].routeArgs = {};
    const wrapper = mountChat({ agentGuide: guide });
    await flush();

    await wrapper.findAll('.agent-guide-item')[0].trigger('click');
    await flush();

    const payload = defHttp.post.mock.calls[0][0].params;
    expect(payload.content).toBe('打开一张图');
    expect(payload.routeCode).toBeUndefined();
    expect(payload.routeArgs).toBeUndefined();
  });
});