<template>
  <div
    ref="winRef"
    class="sh-chat-float"
    :class="{ 'is-max': maximized, 'is-open': open }"
    :style="winStyle"
  >
    <div class="cf-head" @pointerdown="handleDragStart" @dblclick="toggleMaximize">
      <span class="cf-logo"><RobotOutlined /></span>
      <div class="cf-title">
        <div class="cf-name">AI 对话</div>
        <div class="cf-sub" :title="subtitle">{{ subtitle }}</div>
      </div>
      <div class="cf-actions" @pointerdown.stop @dblclick.stop>
        <button
          type="button"
          class="cf-btn"
          :class="{ on: historyOpen }"
          :aria-pressed="historyOpen"
          title="历史对话"
          @click="historyOpen = !historyOpen"
        >
          <HistoryOutlined />
          <span class="cf-btn-text">历史对话</span>
        </button>
        <button type="button" class="cf-btn icon" :title="maximized ? '还原' : '最大化'" :aria-label="maximized ? '还原' : '最大化'" @click="toggleMaximize">
          <FullscreenExitOutlined v-if="maximized" />
          <FullscreenOutlined v-else />
        </button>
        <button type="button" class="cf-btn icon close" title="关闭" aria-label="关闭" @click="close">
          <CloseOutlined />
        </button>
      </div>
    </div>

    <div class="cf-body">
      <!-- 历史会话抽屉：参考 AI 助手悬浮窗，会话列表收进对话窗内 -->
      <aside class="cf-drawer" :class="{ open: historyOpen }">
        <SessionSide @select="onSessionPicked" />
      </aside>
      <div class="cf-main">
        <AgentChat
          ref="agentRef"
          @refresh="(payload: string) => emit('refresh', payload)"
          @progress="(payload: any) => emit('progress', payload)"
          @outline="(payload: any) => emit('outline', payload)"
          @graph="(payload: any) => emit('graph', payload)"
        />
      </div>
    </div>

    <template v-if="!maximized">
      <span class="cf-rz" data-dir="e" @pointerdown="handleResizeStart('e', $event)" />
      <span class="cf-rz" data-dir="s" @pointerdown="handleResizeStart('s', $event)" />
      <span class="cf-rz" data-dir="se" @pointerdown="handleResizeStart('se', $event)" />
    </template>
  </div>

  <!-- 关闭后的入口：右下角悬浮按钮 -->
  <Transition name="cf-launcher">
    <button v-show="!open" type="button" class="sh-chat-launcher" @click="openChat">
      <span class="launcher-icon"><RobotOutlined /></span>
      <span>AI 对话</span>
      <span class="launcher-dot" :class="{ on: loading }"></span>
    </button>
  </Transition>
</template>

<script lang="ts" setup>
  import { computed, ref, watch } from 'vue';
  import { CloseOutlined, FullscreenExitOutlined, FullscreenOutlined, HistoryOutlined, RobotOutlined } from '@ant-design/icons-vue';
  import { useFloatWindow } from '/@/views/dashboard/ai/components/float/useFloatWindow';
  import { useWindowSizeFn } from '/@/hooks/event/useWindowSizeFn';
  import AgentChat from './AgentChat.vue';
  import SessionSide from './SessionSide.vue';
  import { useReportSession } from '../useReportSession';

  defineOptions({ name: 'ShReportChatFloat' });

  const props = defineProps<{ open: boolean }>();
  const emit = defineEmits<{
    (e: 'update:open', v: boolean): void;
    (e: 'refresh', batchNo: string): void;
    (e: 'progress', p: { chapterNo: number; status: string; message: string; batchNo: string }): void;
    (e: 'outline', outline: any[]): void;
    (e: 'graph', p: Record<string, any>): void;
  }>();

  const { activeSession, boundWatershed, loading } = useReportSession();

  const winRef = ref<HTMLElement | null>(null);
  const agentRef = ref<InstanceType<typeof AgentChat>>();
  /** 历史会话抽屉是否展开 */
  const historyOpen = ref(false);

  const { rect, maximized, winStyle, handleDragStart, handleResizeStart, toggleMaximize, anchorBottomRight } = useFloatWindow({
    storageKey: 'shreport_chat_float_window',
    defaultWidth: 520,
    defaultHeight: 680,
    minWidth: 420,
    minHeight: 400,
  });

  /**
   * 视口变化时保持贴住右下角：
   * - 浏览器页面缩放（Ctrl +/-）会改变 devicePixelRatio；
   * - 窗口缩小/放大时，如果窗口原本就贴着右下角，也跟着重新贴边。
   * 手动拖到别处的窗口只做可视区兜底（由 useFloatWindow 处理），不会强行拉回。
   */
  let lastDpr = window.devicePixelRatio || 1;
  let lastViewport = { w: window.innerWidth, h: window.innerHeight };
  useWindowSizeFn(() => {
    const dpr = window.devicePixelRatio || 1;
    const zoomed = Math.abs(dpr - lastDpr) > 0.001;
    const wasDocked =
      lastViewport.w - (rect.left + rect.width) <= 48 && lastViewport.h - (rect.top + rect.height) <= 48;
    lastDpr = dpr;
    lastViewport = { w: window.innerWidth, h: window.innerHeight };
    if (zoomed || wasDocked) {
      anchorBottomRight();
    }
  }, 120);

  /** 标题栏副标题：当前会话 + 绑定流域 */
  const subtitle = computed(() => {
    const title = activeSession()?.title || '新会话';
    const lymc = boundWatershed.value?.lymc;
    return lymc ? `${title} · ${lymc}` : title;
  });

  function openChat() {
    emit('update:open', true);
  }

  function close() {
    historyOpen.value = false;
    emit('update:open', false);
  }

  /** 抽屉里点选会话后自动收起，把空间还给对话 */
  function onSessionPicked() {
    historyOpen.value = false;
  }

  // 关闭时收起抽屉，下次打开回到对话本身
  watch(
    () => props.open,
    (v) => {
      if (!v) {
        historyOpen.value = false;
      }
    }
  );

  defineExpose({
    submitOutline: (outline: any[]) => (agentRef.value as any)?.submitOutline(outline),
    sendText: (text: string) => (agentRef.value as any)?.sendText(text),
  });
</script>

<style lang="less" scoped>
  .sh-chat-float {
    position: fixed;
    z-index: 940;
    display: flex;
    flex-direction: column;
    overflow: hidden;
    border: 1px solid rgba(255, 255, 255, 0.68);
    border-radius: 18px;
    background: rgba(255, 255, 255, 0.82);
    backdrop-filter: blur(20px) saturate(1.25);
    box-shadow:
      0 2px 6px rgba(15, 45, 92, 0.08),
      0 28px 60px -18px rgba(15, 45, 92, 0.38);
    transition:
      opacity 0.22s ease,
      transform 0.22s ease,
      visibility 0s;

    &.is-max {
      left: 12px;
      top: 12px;
      width: calc(100vw - 24px);
      height: calc(100vh - 24px);
    }

    /* 关闭时保留组件实例（生成中的流不中断），仅做淡出隐藏 */
    &:not(.is-open) {
      visibility: hidden;
      opacity: 0;
      transform: translateY(12px) scale(0.985);
      pointer-events: none;
      transition:
        opacity 0.18s ease,
        transform 0.18s ease,
        visibility 0s linear 0.18s;
    }

    .cf-head {
      flex: 0 0 auto;
      display: flex;
      align-items: center;
      gap: 10px;
      height: 52px;
      padding: 0 10px 0 14px;
      color: #f3f7ff;
      background: linear-gradient(120deg, rgba(16, 45, 92, 0.97) 0%, rgba(24, 88, 168, 0.94) 55%, rgba(46, 124, 214, 0.92) 100%);
      box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14);
      cursor: move;
      user-select: none;
      touch-action: none;
    }

    &.is-max .cf-head {
      cursor: default;
    }

    .cf-logo {
      flex: 0 0 auto;
      display: flex;
      align-items: center;
      justify-content: center;
      width: 30px;
      height: 30px;
      font-size: 16px;
      color: #fff;
      border-radius: 9px;
      background: rgba(255, 255, 255, 0.16);
      box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.22);
    }

    .cf-title {
      flex: 1;
      min-width: 0;
      line-height: 1.2;
    }

    .cf-name {
      font-size: 13.5px;
      font-weight: 600;
      letter-spacing: 0.02em;
    }

    .cf-sub {
      margin-top: 2px;
      overflow: hidden;
      font-size: 11px;
      color: rgba(243, 247, 255, 0.72);
      white-space: nowrap;
      text-overflow: ellipsis;
    }

    .cf-actions {
      flex: 0 0 auto;
      display: flex;
      align-items: center;
      gap: 6px;
    }

    .cf-btn {
      display: inline-flex;
      gap: 5px;
      align-items: center;
      justify-content: center;
      height: 28px;
      padding: 0 10px;
      font-size: 12px;
      color: rgba(243, 247, 255, 0.9);
      background: rgba(255, 255, 255, 0.1);
      border: 1px solid rgba(255, 255, 255, 0.16);
      border-radius: 8px;
      cursor: pointer;
      transition:
        color 0.15s ease,
        background-color 0.15s ease,
        border-color 0.15s ease;

      &:hover {
        color: #fff;
        background: rgba(255, 255, 255, 0.2);
      }

      &:focus-visible {
        outline: 2px solid #8ec5ff;
        outline-offset: 2px;
      }

      &.on {
        color: #164a8a;
        background: #fff;
        border-color: #fff;
      }

      &.icon {
        width: 28px;
        padding: 0;
      }

      &.close:hover {
        color: #fff;
        background: rgba(255, 96, 96, 0.85);
        border-color: rgba(255, 96, 96, 0.9);
      }
    }

    .cf-body {
      position: relative;
      display: flex;
      flex: 1;
      min-height: 0;
      overflow: hidden;
    }

    /* 抽屉：窄窗口盖在对话上，最大化时推开对话 */
    .cf-drawer {
      position: absolute;
      top: 0;
      bottom: 0;
      left: 0;
      z-index: 4;
      width: 300px;
      overflow: hidden;
      background: rgba(248, 251, 255, 0.96);
      backdrop-filter: blur(16px);
      border-right: 1px solid rgba(23, 43, 99, 0.08);
      box-shadow: 10px 0 28px -18px rgba(15, 45, 92, 0.35);
      opacity: 0;
      transform: translateX(-100%);
      pointer-events: none;
      transition:
        transform 0.26s cubic-bezier(0.2, 0, 0, 1),
        opacity 0.2s ease;

      &.open {
        opacity: 1;
        transform: translateX(0);
        pointer-events: auto;
      }

      :deep(.session-side) {
        width: 300px;
        height: 100%;
        background: transparent;
      }
    }

    &.is-max .cf-drawer {
      position: relative;
      flex: 0 0 auto;
      width: 0;
      opacity: 1;
      transform: none;
      pointer-events: auto;
      transition: width 0.26s cubic-bezier(0.2, 0, 0, 1);

      :deep(.session-side) {
        width: 300px;
      }

      &.open {
        width: 300px;
      }
    }

    .cf-main {
      display: flex;
      flex: 1;
      min-width: 0;
      background: rgba(247, 250, 255, 0.6);

      :deep(.agent-chat) {
        flex: 1;
        background: transparent;
      }
    }

    .cf-rz {
      position: absolute;
      z-index: 5;

      &[data-dir='e'] {
        top: 52px;
        right: -3px;
        width: 7px;
        height: calc(100% - 52px);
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
        width: 16px;
        height: 16px;
        cursor: nwse-resize;
      }
    }
  }

  .sh-chat-launcher {
    position: fixed;
    right: 26px;
    bottom: 26px;
    z-index: 940;
    display: inline-flex;
    gap: 9px;
    align-items: center;
    height: 46px;
    padding: 0 18px 0 8px;
    font-size: 13px;
    font-weight: 500;
    color: #fff;
    background: linear-gradient(135deg, #1b5fb8 0%, #2b86e8 100%);
    border: 0;
    border-radius: 999px;
    box-shadow: 0 10px 26px -8px rgba(22, 88, 168, 0.65);
    cursor: pointer;
    transition:
      transform 0.18s ease,
      box-shadow 0.18s ease;

    &:hover {
      transform: translateY(-2px);
      box-shadow: 0 16px 32px -10px rgba(22, 88, 168, 0.72);
    }

    .launcher-icon {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      font-size: 17px;
      border-radius: 50%;
      background: rgba(255, 255, 255, 0.18);
    }

    .launcher-dot {
      width: 7px;
      height: 7px;
      margin-left: 2px;
      background: rgba(255, 255, 255, 0.5);
      border-radius: 50%;

      &.on {
        background: #7dffb0;
        box-shadow: 0 0 0 3px rgba(125, 255, 176, 0.25);
        animation: cf-launcher-blink 0.9s ease-in-out infinite;
      }
    }
  }

  @keyframes cf-launcher-blink {
    50% {
      opacity: 0.35;
    }
  }

  .cf-launcher-enter-active,
  .cf-launcher-leave-active {
    transition:
      opacity 0.18s ease,
      transform 0.18s ease;
  }

  .cf-launcher-enter-from,
  .cf-launcher-leave-to {
    opacity: 0;
    transform: translateY(8px) scale(0.96);
  }
</style>
