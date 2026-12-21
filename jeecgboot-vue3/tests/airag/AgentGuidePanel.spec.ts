/**
 * 通用智能体新建对话导航面板：标题/说明/tips/分组/命令渲染与点击事件。
 */
jest.mock('/@/components/Icon', () => ({
  Icon: {
    name: 'IconStub',
    props: ['icon', 'size'],
    template: '<i class="icon-stub" :data-icon="icon" />',
  },
}));

import { mount } from '@vue/test-utils';
import { nextTick } from 'vue';

const AgentGuidePanel = require('/@/views/super/airag/aiapp/chat/components/AgentGuidePanel.vue').default;

function sampleGuide() {
  return {
    enabled: true,
    title: '你好，我是山水安澜智能助手',
    subtitle: '可以直接提问，也可以从下面选择常用操作开始',
    tips: ['提示一', '提示二', '提示三'],
    groups: [
      {
        code: 'navigate',
        title: '页面导航',
        description: '打开系统功能页面',
        icon: 'ant-design:compass-outlined',
        sortNo: 10,
        items: [
          {
            id: 'g1',
            title: '打开一张图',
            description: '进入山洪灾害一张图',
            icon: 'ant-design:environment-outlined',
            prompt: '打开一张图',
            routeCode: 'open_page',
            routeArgs: { keyword: '一张图' },
            sortNo: 10,
          },
          {
            id: 'g2',
            title: '普通命令',
            description: '无结构化参数',
            prompt: '什么是山洪危险区',
            routeCode: null,
            routeArgs: null,
            sortNo: 20,
          },
        ],
      },
      {
        code: 'chat',
        title: '普通问答',
        description: '概念咨询与写作建议',
        items: [
          {
            id: 'g3',
            title: '流域概况应该怎么写',
            prompt: '流域概况应该怎么写',
          },
        ],
      },
    ],
  };
}

describe('AgentGuidePanel', () => {
  it('renders title, subtitle, tips, groups and items from guide config', async () => {
    const wrapper = mount(AgentGuidePanel, { props: { guide: sampleGuide() } });
    await nextTick();

    expect(wrapper.find('.agent-guide-title').text()).toBe('你好，我是山水安澜智能助手');
    expect(wrapper.find('.agent-guide-subtitle').text()).toBe('可以直接提问，也可以从下面选择常用操作开始');

    const tips = wrapper.findAll('.agent-guide-tip');
    expect(tips.length).toBe(3);
    expect(tips[0].text()).toBe('提示一');
    expect(tips[1].text()).toBe('提示二');

    const groups = wrapper.findAll('.agent-guide-group');
    expect(groups.length).toBe(2);
    expect(groups[0].find('.agent-guide-group-title').text()).toBe('页面导航');
    // 分组说明不再作为可见文字展示，仅保留为标题 tooltip
    expect(groups[0].find('.agent-guide-group-desc').exists()).toBe(false);
    expect(groups[0].find('.agent-guide-group-head').attributes('title')).toBe('打开系统功能页面');
    expect(groups[0].find('.agent-guide-group-icon').attributes('data-icon')).toBe('ant-design:compass-outlined');
    expect(groups[1].find('.agent-guide-group-title').text()).toBe('普通问答');

    const items = groups[0].findAll('.agent-guide-item');
    expect(items.length).toBe(2);
    expect(items[0].find('.agent-guide-item-title').text()).toBe('打开一张图');
    // 卡片只展示关键 keyword（标题），说明只作为 tooltip
    expect(items[0].find('.agent-guide-item-desc').exists()).toBe(false);
    expect(items[0].text()).toBe('打开一张图');
    expect(items[0].attributes('title')).toBe('进入山洪灾害一张图');
    expect(items[1].attributes('title')).toBe('无结构化参数');
    expect(items[0].attributes('data-item-id')).toBe('g1');
  });

  it('emits select with the clicked item including routeCode and routeArgs', async () => {
    const guide = sampleGuide();
    const wrapper = mount(AgentGuidePanel, { props: { guide } });
    await nextTick();

    const buttons = wrapper.findAll('.agent-guide-item');
    await buttons[0].trigger('click');

    const emitted = wrapper.emitted('select');
    expect(emitted).toBeTruthy();
    expect(emitted?.[0]?.[0]).toEqual(guide.groups[0].items[0]);
    expect((emitted?.[0]?.[0] as any).routeCode).toBe('open_page');
    expect((emitted?.[0]?.[0] as any).routeArgs).toEqual({ keyword: '一张图' });

    await buttons[1].trigger('click');
    const emitted2 = wrapper.emitted('select');
    expect(emitted2?.length).toBe(2);
    expect((emitted2?.[1]?.[0] as any).routeCode).toBeNull();
    expect((emitted2?.[1]?.[0] as any).prompt).toBe('什么是山洪危险区');
  });

  it('does not render hero or group containers when config is empty', async () => {
    const wrapper = mount(AgentGuidePanel, {
      props: { guide: { enabled: true, title: '', subtitle: '', tips: [], groups: [] } },
    });
    await nextTick();

    expect(wrapper.find('.agent-guide-hero').exists()).toBe(false);
    expect(wrapper.find('.agent-guide-groups').exists()).toBe(false);
    expect(wrapper.find('.agent-guide-group').exists()).toBe(false);
  });

  it('renders item without icon or description gracefully', async () => {
    const wrapper = mount(AgentGuidePanel, {
      props: {
        guide: {
          enabled: true,
          groups: [
            {
              code: 'chat',
              title: '普通问答',
              items: [{ id: 'only', title: '纯文本命令', prompt: '纯文本命令' }],
            },
          ],
        },
      },
    });
    await nextTick();

    const item = wrapper.find('.agent-guide-item');
    expect(item.exists()).toBe(true);
    expect(item.find('.agent-guide-item-icon').exists()).toBe(false);
    expect(item.find('.agent-guide-item-desc').exists()).toBe(false);
    expect(item.attributes('title')).toBe('纯文本命令');
    expect(item.find('.agent-guide-item-title').text()).toBe('纯文本命令');
  });
});