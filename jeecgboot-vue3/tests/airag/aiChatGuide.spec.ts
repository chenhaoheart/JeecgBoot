/**
 * AiChat.vue：仅在通用助手路径加载新建对话导航；普通 AI 应用（路由带 appId）不加载 guide；
 * guide 接口失败时静默降级并保持原有 prologue / presetQuestion / quickCommand 行为。
 */
const routerState = {
  currentRoute: {
    value: {
      params: {} as Record<string, any>,
      query: {} as Record<string, any>,
      path: '/dashboard/ai',
    },
  },
  push: jest.fn(),
  replace: jest.fn(),
  getRoutes: jest.fn(() => []),
};

jest.mock('vue-router', () => ({
  useRouter: () => routerState,
  useRoute: () => routerState.currentRoute.value,
  //unused Vue Router helpers that AiChat/sub-components might touch
  useRouteQuery: () => ({}),
}));

jest.mock('ant-design-vue', () => ({
  Spin: { name: 'SpinStub', template: '<div />' },
  message: { success: jest.fn(), warning: jest.fn(), error: jest.fn(), info: jest.fn() },
}));

jest.mock('/@/store/modules/user', () => ({
  useUserStore: () => ({ getUserInfo: { id: 'u1', username: 'admin' } }),
}));

jest.mock('@/enums/cacheEnum', () => ({
  JEECG_CHAT_KEY: 'jeecg_chat_key_',
}));

jest.mock('@/utils/http/axios', () => ({
  defHttp: {
    get: jest.fn(),
    post: jest.fn(),
  },
}));

jest.mock('@/hooks/web/useAppInject', () => {
  const { ref } = require('vue');
  return { useAppInject: () => ({ getIsMobile: ref(false) }) };
});

jest.mock('@/components/Loading/src/Loading.vue', () => ({
  __esModule: true,
  default: {
    name: 'LoadingStub',
    props: ['loading', 'tip'],
    template: '<div class="loading-stub" />',
  },
}));

jest.mock('/@/views/super/airag/aiapp/chat/chatError', () => ({
  getChatErrorMessage: jest.fn(() => '请求失败'),
}));

jest.mock('/@/views/super/airag/aiapp/chat/generalAgent.api', () => ({
  getGeneralAgentInfo: jest.fn(),
  getGeneralAgentGuide: jest.fn(),
}));

jest.mock('/@/views/super/airag/shreport/unifiedChatBridge', () => {
  const { reactive, ref } = require('vue');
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
    applySessionMeta: jest.fn(),
    focusConversationSignal: ref(null),
  };
});

jest.mock('/@/views/super/airag/aiapp/chat/slide.vue', () => ({
  __esModule: true,
  default: {
    name: 'SlideStub',
    props: ['dataSource', 'appData', 'source', 'usingContext', 'prologue'],
    template: '<div class="slide-stub" />',
  },
}));

jest.mock('/@/views/super/airag/aiapp/chat/components/ConversationSettingsModal.vue', () => ({
  __esModule: true,
  default: {
    name: 'ConversationSettingsModalStub',
    template: '<div class="settings-stub" />',
  },
}));

jest.mock('/@/views/super/airag/aiapp/chat/chat.vue', () => ({
  __esModule: true,
  default: {
    name: 'ChatStub',
    props: [
      'uuid',
      'historyData',
      'formState',
      'prologue',
      'presetQuestion',
      'chatTitle',
      'quickCommandData',
      'showAdvertising',
      'hasExtraFlowInputs',
      'conversationSettings',
      'usingContext',
      'showContextButton',
      'sessionMeta',
      'hideHeader',
      'agentGuide',
    ],
    template: '<div class="chat-stub">{{ agentGuide ? agentGuide.title : "no-guide" }}</div>',
  },
}));

import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';

const AiChat = require('/@/views/super/airag/aiapp/chat/AiChat.vue').default;
const { defHttp } = require('@/utils/http/axios');
const { getGeneralAgentInfo, getGeneralAgentGuide } = require('/@/views/super/airag/aiapp/chat/generalAgent.api');

const stubs = {
  'a-result': { name: 'AResultStub', props: ['status', 'title', 'subTitle'], template: '<div class="result-stub" />' },
};

function makeGuide(): any {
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
        items: [
          {
            id: 'g1',
            title: '打开一张图',
            prompt: '打开一张图',
            routeCode: 'open_page',
            routeArgs: { keyword: '一张图' },
          },
        ],
      },
    ],
  };
}

async function flush() {
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
  await nextTick();
}

function mountAiChat(props: Record<string, any> = {}) {
  return mount(AiChat, {
    props: {
      lockHeight: false,
      hideChatHeader: true,
      ...props,
    },
    global: { stubs },
  });
}

describe('AiChat.vue agent guide loading', () => {
  beforeEach(() => {
    routerState.currentRoute.value = { params: {}, query: {}, path: '/dashboard/ai' };
    getGeneralAgentInfo.mockResolvedValue({
      id: 'app-general',
      name: '通用智能体',
      type: 'chatSimple',
      prologue: '你好，我是智能助手',
      presetQuestion: '',
      quickCommand: '',
      metadata: '',
    });
    getGeneralAgentGuide.mockReset();
    getGeneralAgentGuide.mockResolvedValue(makeGuide());
    defHttp.get.mockImplementation((config: any) => {
      if (config?.url === '/airag/chat/conversations') {
        return Promise.resolve({ success: true, result: [] });
      }
      if (config?.url === '/airag/chat/init') {
        return Promise.resolve({
          success: true,
          result: {
            id: 'app-general',
            name: '通用智能体',
            type: 'chatSimple',
            prologue: '你好，我是智能助手',
            presetQuestion: '[{"name":"预设问题"}]',
            quickCommand: '',
            metadata: '',
          },
        });
      }
      return Promise.resolve({ success: true, result: [] });
    });
  });

  it('loads guide on general assistant path and passes it to chat', async () => {
    const wrapper = mountAiChat({ ignoreRoute: true });
    await flush();

    expect(getGeneralAgentGuide).toHaveBeenCalledTimes(1);
    const chatStub = wrapper.findComponent({ name: 'ChatStub' });
    expect(chatStub.exists()).toBe(true);
    const passedGuide = chatStub.props('agentGuide');
    expect(passedGuide).toBeTruthy();
    expect(passedGuide.title).toBe('你好，我是山水安澜智能助手');
    expect(passedGuide.groups.length).toBe(1);
    expect(wrapper.find('.chat-stub').text()).toContain('你好，我是山水安澜智能助手');
  });

  it('does not load guide for normal AI app path with route appId', async () => {
    routerState.currentRoute.value = {
      params: { appId: 'app-normal' },
      query: {},
      path: '/ai/chat/app-normal',
    };
    const wrapper = mountAiChat();
    await flush();

    expect(getGeneralAgentGuide).not.toHaveBeenCalled();
    const chatStub = wrapper.findComponent({ name: 'ChatStub' });
    expect(chatStub.props('agentGuide')).toBeNull();
  });

  it('silently degrades when guide API fails and keeps legacy prologue/presetQuestion', async () => {
    getGeneralAgentGuide.mockRejectedValue(new Error('guide api down'));
    const wrapper = mountAiChat({ ignoreRoute: true });
    await flush();

    const chatStub = wrapper.findComponent({ name: 'ChatStub' });
    expect(chatStub.exists()).toBe(true);
    expect(chatStub.props('agentGuide')).toBeNull();
    expect(chatStub.props('prologue')).toBe('你好，我是智能助手');
    expect(chatStub.props('presetQuestion')).toBe('[{"name":"预设问题"}]');
  });

  it('treats disabled guide response as no guide', async () => {
    getGeneralAgentGuide.mockResolvedValue({ enabled: false, title: '', subtitle: '', tips: [], groups: [] });
    const wrapper = mountAiChat({ ignoreRoute: true });
    await flush();

    const chatStub = wrapper.findComponent({ name: 'ChatStub' });
    expect(chatStub.props('agentGuide')).toBeNull();
    expect(wrapper.find('.chat-stub').text()).toContain('no-guide');
  });
});