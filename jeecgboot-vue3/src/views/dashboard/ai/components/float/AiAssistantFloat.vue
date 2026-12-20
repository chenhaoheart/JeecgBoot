<template>
  <div
    v-show="visible"
    ref="winRef"
    :class="[
      prefixCls,
      'ai-assistant-theme',
      !maximized && 'ai-assistant-theme--compact',
      !maximized && rect.height < 560 && 'ai-assistant-theme--short',
      maximized && `${prefixCls}--max`,
    ]"
    :style="winStyle"
  >
    <div :class="`${prefixCls}__header`" @pointerdown="handleDragStart" @dblclick="toggleMaximize">
      <button
        type="button"
        :class="`${prefixCls}__history`"
        :aria-pressed="sessionExpanded"
        @pointerdown.stop
        @dblclick.stop
        @click="sessionExpanded = !sessionExpanded"
      >
        <Icon icon="ant-design:history-outlined" :size="15" />
        <span>历史对话</span>
      </button>
      <div :class="`${prefixCls}__center`">
        <Icon icon="ant-design:robot-outlined" :size="16" :class="`${prefixCls}__logo`" />
        <span :class="`${prefixCls}__title`">AI助手</span>
        <span v-if="conversationTitle" :class="`${prefixCls}__conversation`" :title="conversationTitle">{{ conversationTitle }}</span>
      </div>
      <div :class="`${prefixCls}__actions`" @pointerdown.stop @dblclick.stop>
        <button
          type="button"
          :class="`${prefixCls}__btn`"
          :aria-label="maximized ? '还原' : '最大化'"
          :title="maximized ? '还原' : '最大化'"
          @click="toggleMaximize"
        >
          <Icon :icon="maximized ? 'ant-design:fullscreen-exit-outlined' : 'ant-design:fullscreen-outlined'" :size="14" />
        </button>
        <button type="button" :class="`${prefixCls}__btn`" aria-label="关闭" title="关闭" @click="closeAiAssistant">
          <Icon icon="ant-design:close-outlined" :size="14" />
        </button>
      </div>
    </div>
    <div :class="`${prefixCls}__body`">
      <!-- ignoreRoute：固定为系统默认助手，不跟随当前路由；会话列表由标题栏的“历史对话”按钮开关 -->
      <AiChat
        v-model:expand="sessionExpanded"
        ignoreRoute
        :lockHeight="false"
        :hide-chat-header="true"
        @chat-title-change="conversationTitle = $event || ''"
        @agent-action="handleAgentAction"
      />
    </div>
    <template v-if="!maximized">
      <span :class="`${prefixCls}__resize`" data-dir="e" @pointerdown="handleResizeStart('e', $event)" />
      <span :class="`${prefixCls}__resize`" data-dir="s" @pointerdown="handleResizeStart('s', $event)" />
      <span :class="`${prefixCls}__resize`" data-dir="se" @pointerdown="handleResizeStart('se', $event)" />
    </template>
  </div>
</template>

<script setup lang="ts">
  import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
  import { Icon } from '/@/components/Icon';
  import { useDesign } from '/@/hooks/web/useDesign';
  import { useAppInject } from '/@/hooks/web/useAppInject';
  import { useRouter } from 'vue-router';
  import AiChat from '/@/views/super/airag/aiapp/chat/AiChat.vue';
  import { runAgentAction, type AgentAction } from '../../agentAction';
  import { useAiAssistant } from './useAiAssistant';
  import { useFloatWindow } from './useFloatWindow';

  const { prefixCls } = useDesign('ai-assistant-float');
  const { getIsMobile } = useAppInject();
  const { visible, closeAiAssistant, resetAiAssistant } = useAiAssistant();
  const router = useRouter();
  const winRef = ref<HTMLElement | null>(null);
  // 历史对话面板是否展开
  const sessionExpanded = ref(false);
  // 悬浮窗标题栏展示的当前会话标题
  const conversationTitle = ref('');

  /** 通用智能体打开了页面、或把生成报告交给报告工作台：收起悬浮窗，把屏幕让给目标页面（回复仍在后台继续） */
  function handleAgentAction(action: AgentAction) {
    if (runAgentAction(router, action)) {
      closeAiAssistant();
    }
  }

  const { rect, maximized, winStyle, handleDragStart, handleResizeStart, toggleMaximize } = useFloatWindow({
    storageKey: 'ai_assistant_float_window',
    defaultWidth: 480,
    defaultHeight: 620,
    minWidth: 440,
    minHeight: 420,
  });

  /** 打开后把焦点交给输入框，点开即可提问；手机端不自动聚焦，避免一打开就弹出键盘 */
  async function focusInput() {
    for (let i = 0; i < 10 && visible.value; i++) {
      await nextTick();
      // 首次打开时聊天组件还在异步加载，输入框可能尚未渲染，重试几次
      const textarea = winRef.value?.querySelector('textarea');
      if (textarea) {
        textarea.focus();
        return;
      }
      await new Promise((resolve) => setTimeout(resolve, 200));
    }
  }

  watch(visible, (value) => value && !getIsMobile.value && focusInput());
  onMounted(() => {
    visible.value && !getIsMobile.value && focusInput();
  });
  // 布局卸载（退出登录等）后不再保留打开状态
  onBeforeUnmount(resetAiAssistant);
</script>

<style lang="less" scoped>
  @prefix-cls: ~'@{namespace}-ai-assistant-float';

  .@{prefix-cls} {
    position: fixed;
    // 需高于顶栏(500)/侧边栏(510/550)，低于 antd 弹层(1000+)，保证聊天里的弹窗、下拉显示在窗口之上
    z-index: 960;
    display: flex;
    flex-direction: column;
    background: var(--ai-canvas);
    border: 1px solid var(--ai-window-border);
    border-radius: 14px;
    box-shadow: var(--ai-shadow-window);
    // 注意：不要加 transform / filter，否则聊天内 position: fixed 的图片预览会被限制在窗口内

    &--max {
      left: 12px;
      top: 12px;
      width: calc(100vw - 24px);
      height: calc(100vh - 24px);
    }

    &__header {
      position: relative;
      display: flex;
      flex-shrink: 0;
      gap: 8px;
      align-items: center;
      height: 46px;
      padding: 0 8px 0 10px;
      color: var(--ai-header-ink);
      background: var(--ai-header-glass);
      border-radius: 13px 13px 0 0;
      box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.92);
      backdrop-filter: blur(var(--ai-header-blur)) saturate(170%);
      -webkit-backdrop-filter: blur(var(--ai-header-blur)) saturate(170%);
      cursor: move;
      user-select: none;
      touch-action: none;

      // 柔和高光，营造液态玻璃的层次感
      &::before {
        position: absolute;
        inset: 0;
        pointer-events: none;
        border-radius: inherit;
        content: '';
        background: radial-gradient(circle at 12% 0%, rgba(255, 255, 255, 0.86), transparent 38%),
          radial-gradient(circle at 82% 100%, rgba(24, 144, 255, 0.16), transparent 42%);
      }

      > * {
        position: relative;
        z-index: 1;
      }
    }

    // 最大化时不支持拖动
    &--max &__header {
      cursor: default;
    }

    &__history,
    &__btn {
      padding: 0;
      font: inherit;
      cursor: pointer;
      appearance: none;
      -webkit-tap-highlight-color: transparent;
      transition: background-color 0.15s ease, color 0.15s ease;

      // 全局样式把 button 的 outline 去掉了，这里为键盘操作恢复焦点外框
      &:focus-visible {
        outline: 2px solid var(--ai-focus) !important;
        outline-offset: 2px;
      }
    }

    &__history {
      display: inline-flex;
      gap: 6px;
      align-items: center;
      height: 28px;
      padding: 0 10px 0 8px;
      color: var(--ai-header-ink);
      font-size: 13px;
      font-weight: 500;
      letter-spacing: 0.02em;
      white-space: nowrap;
      background: rgba(255, 255, 255, 0.58);
      border: 1px solid var(--ai-header-line);
      border-radius: 8px;

      &:hover {
        background: var(--ai-header-hover);
      }

      // 面板展开时用实心浅色卡片区分状态，文字始终留在深色墨色上
      &[aria-pressed='true'] {
        color: var(--ai-accent-text);
        background: rgba(255, 255, 255, 0.94);
        border-color: var(--ai-accent-border);
        box-shadow: 0 2px 8px rgba(24, 144, 255, 0.12);
      }
    }

    &__center {
      display: flex;
      flex: 1;
      min-width: 0;
      align-items: center;
      justify-content: center;
      gap: 6px;
      padding: 0 4px;
    }

    &__logo {
      flex: none;
      margin-left: 4px;
      color: var(--ai-header-soft);
    }

    &__title {
      flex: none;
      color: var(--ai-header-ink);
      font-size: 14px;
      font-weight: 500;
      letter-spacing: 0.02em;
      white-space: nowrap;
    }

    &__conversation {
      min-width: 0;
      overflow: hidden;
      color: var(--ai-ink-2);
      font-size: 13px;
      font-weight: 400;
      text-overflow: ellipsis;
      white-space: nowrap;

      &::before {
        margin-right: 6px;
        color: var(--ai-line-strong);
        content: '·';
      }
    }

    &__actions {
      display: flex;
      gap: 4px;
      align-items: center;
    }

    &__btn {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 30px;
      height: 30px;
      color: var(--ai-header-ink);
      background: transparent;
      border: 0;
      border-radius: 8px;

      &:hover {
        background: var(--ai-header-hover);
      }
    }

    &__body {
      position: relative;
      flex: 1;
      min-height: 0;
      overflow: hidden;
      border-radius: 0 0 13px 13px;

      :deep(.chat-container) {
        border: none;
      }

      // 原来贴在窗口左边缘的展开按钮，已移到标题栏
      :deep(.toggle-btn) {
        display: none;
      }
    }

    &__resize {
      position: absolute;
      z-index: 1;

      &[data-dir='e'] {
        top: 0;
        right: -3px;
        width: 7px;
        height: 100%;
        cursor: ew-resize;
      }

      &[data-dir='s'] {
        bottom: -3px;
        left: 0;
        width: 100%;
        height: 7px;
        cursor: ns-resize;
      }

      &[data-dir='se'] {
        right: -3px;
        bottom: -3px;
        width: 14px;
        height: 14px;
        cursor: nwse-resize;
      }
    }
  }
</style>

<style lang="less">
  // 主题变量与聊天区皮肤，/ai 页面共用
  @import '../../aiAssistantTheme.less';
</style>
