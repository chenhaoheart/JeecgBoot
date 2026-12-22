<template>
  <header class="rt-header">
    <!-- 品牌区 -->
    <div class="hd-brand">
      <div class="hd-logo"><FileDoneOutlined /></div>
      <div class="hd-text">
        <div class="hd-name">山洪报告助手</div>
        <div class="hd-sub">调查评价报告智能生成工作台</div>
      </div>
    </div>

    <!-- 当前上下文：流域 + 会话 -->
    <a-tooltip :title="contextText">
      <div class="hd-ctx">
        <EnvironmentOutlined class="ctx-ic" />
        <span class="ctx-text">{{ contextText }}</span>
        <span v-if="loading" class="ctx-live"><LoadingOutlined spin />生成中</span>
      </div>
    </a-tooltip>

    <div class="hd-flex"></div>

    <!-- 迷你进度：7 格章节状态 + 已通过数，点击跳到章节审核 -->
    <a-tooltip v-if="chapters.length" title="查看章节审核进度">
      <div class="hd-progress" @click="emit('go-chapter')">
        <span class="pg-segs">
          <span
            v-for="ch in sortedChapters"
            :key="ch.chapterNo"
            class="pg-seg"
            :class="{ live: String(ch.status).includes('生成中') }"
            :style="{ background: statusMeta(ch.status).color }"
          ></span>
        </span>
        <span class="pg-text">
          已通过 <b :class="{ done: passedCount === chapters.length }">{{ passedCount }}</b
          >/{{ chapters.length }}
        </span>
      </div>
    </a-tooltip>

    <!-- 视图入口：打开全局通用 AI 对话框（同一对话窗口/同一会话） / 生成流水线 -->
    <a-tooltip :title="aiVisible ? '查看 AI 对话（全局悬浮窗）' : '打开 AI 对话（全局悬浮窗）'">
      <button type="button" class="hd-action" :class="{ active: aiVisible }" @click="openGlobalChat">
        <RobotOutlined />
        <span>AI 对话</span>
        <span class="action-led" :class="{ on: aiVisible }"></span>
      </button>
    </a-tooltip>

    <a-tooltip title="悬浮查看生成流水线，不离开当前页面">
      <button type="button" class="hd-action" :class="{ active: graphOpen }" @click="emit('update:graphOpen', !graphOpen)">
        <PartitionOutlined />
        <span>流水线</span>
      </button>
    </a-tooltip>

    <a-button type="primary" class="hd-export" :disabled="!canExport" :loading="exporting" @click="openExportPicker">
      <template #icon><DownloadOutlined /></template>
      导出 Word
    </a-button>
  </header>
</template>

<script lang="ts" setup>
  import { computed } from 'vue';
  import { DownloadOutlined, EnvironmentOutlined, FileDoneOutlined, LoadingOutlined, PartitionOutlined, RobotOutlined } from '@ant-design/icons-vue';
  import { statusMeta } from './reportStatus';
  import { useReportSession } from '../useReportSession';
  import { useAiAssistant } from '/@/views/dashboard/ai/components/float/useAiAssistant';
  import { requestFocusConversation, unifiedChatState } from '../unifiedChatBridge';

  defineOptions({ name: 'ShReportToolbar' });

  defineProps<{ graphOpen: boolean }>();
  const emit = defineEmits<{
    (e: 'update:graphOpen', v: boolean): void;
    (e: 'go-chapter'): void;
  }>();

  const { visible: aiVisible, openAiAssistant } = useAiAssistant();
  function openGlobalChat() {
    requestFocusConversation(unifiedChatState.conversationId);
    openAiAssistant();
  }

  const {
    chapters,
    passedCount,
    canExport,
    exporting,
    openExportPicker,
    boundWatershed,
    reportName,
    reportMode,
    activeSession,
    loading,
  } = useReportSession();

  const sortedChapters = computed(() => chapters.value.slice().sort((a, b) => a.chapterNo - b.chapterNo));

  const contextText = computed(() => {
    const ws = reportName.value || boundWatershed.value?.lymc || '资料报告';
    const modeTag =
      reportMode.value === 'hybrid'
        ? '（资料+流域）'
        : reportMode.value === 'material'
          ? '（资料独立）'
          : '';
    const title = activeSession()?.title || '新会话';
    return `${ws}${modeTag} · ${title}`;
  });
</script>

<style lang="less" scoped>
  /* 顶部玻璃工具条：品牌 + 报告上下文 + 进度 / 门户按钮 */
  .rt-header {
    position: relative;
    z-index: 2;
    display: flex;
    flex: 0 0 auto;
    flex-wrap: wrap;
    gap: 8px 10px;
    align-items: center;
    padding: 9px 14px;
    margin-bottom: 10px;
    background: rgba(255, 255, 255, 0.72);
    border: 1px solid rgba(255, 255, 255, 0.72);
    border-radius: 16px;
    backdrop-filter: blur(16px) saturate(1.2);
    box-shadow:
      0 1px 2px rgba(16, 33, 61, 0.04),
      0 10px 30px -22px rgba(16, 33, 61, 0.32);

    .hd-brand {
      display: flex;
      gap: 9px;
      align-items: center;

      .hd-logo {
        display: flex;
        align-items: center;
        justify-content: center;
        width: 34px;
        height: 34px;
        font-size: 17px;
        color: #fff;
        background: linear-gradient(135deg, @primary-color 0%, #5b8ff9 55%, #7cb8ff 100%);
        border-radius: 10px;
        box-shadow: 0 4px 12px -2px fade(@primary-color, 45%);
      }

      .hd-name {
        font-size: 14px;
        font-weight: 600;
        line-height: 18px;
        color: rgba(0, 0, 0, 0.88);
      }

      .hd-sub {
        font-size: 11px;
        line-height: 14px;
        color: #98a2b3;
        white-space: nowrap;
      }
    }

    .hd-ctx {
      display: inline-flex;
      gap: 7px;
      align-items: center;
      max-width: 320px;
      padding: 4px 11px;
      color: #475467;
      background: fade(@primary-color, 5%);
      border: 1px solid fade(@primary-color, 14%);
      border-radius: 999px;

      .ctx-ic {
        color: @primary-color;
      }

      .ctx-text {
        max-width: 190px;
        overflow: hidden;
        font-size: 12px;
        white-space: nowrap;
        text-overflow: ellipsis;
      }

      .ctx-live {
        display: inline-flex;
        gap: 3px;
        align-items: center;
        padding-left: 8px;
        font-size: 11px;
        color: @primary-color;
        border-left: 1px solid fade(@primary-color, 20%);
        white-space: nowrap;
      }
    }

    .hd-flex {
      flex: 1 1 0;
      min-width: 0;
    }

    /* 迷你进度：7 格章节状态 */
    .hd-progress {
      display: inline-flex;
      gap: 7px;
      align-items: center;
      padding: 3px 11px;
      cursor: pointer;
      background: rgba(247, 250, 255, 0.9);
      border: 1px solid #e8eef7;
      border-radius: 999px;
      transition:
        border-color 0.2s,
        background 0.2s,
        box-shadow 0.2s;

      &:hover {
        background: fade(@primary-color, 5%);
        border-color: fade(@primary-color, 40%);
        box-shadow: 0 4px 12px -8px fade(@primary-color, 60%);
      }

      .pg-segs {
        display: inline-flex;
        gap: 3px;

        .pg-seg {
          width: 10px;
          height: 8px;
          border-radius: 3px;
          transition: background 0.3s;

          &.live {
            animation: rt-seg-pulse 0.9s ease-in-out infinite;
          }
        }
      }

      .pg-text {
        font-size: 12px;
        color: #667085;
        white-space: nowrap;

        b {
          color: @primary-color;
          font-weight: 600;

          &.done {
            color: #52c41a;
          }
        }
      }
    }

    .hd-action {
      display: inline-flex;
      gap: 6px;
      align-items: center;
      height: 30px;
      padding: 0 12px;
      font-size: 12px;
      color: #475467;
      background: rgba(255, 255, 255, 0.7);
      border: 1px solid #e4ebf5;
      border-radius: 9px;
      cursor: pointer;
      transition:
        color 0.18s,
        background-color 0.18s,
        border-color 0.18s,
        box-shadow 0.18s;

      &:hover {
        color: @primary-color;
        background: #fff;
        border-color: fade(@primary-color, 40%);
        box-shadow: 0 5px 14px -10px fade(@primary-color, 80%);
      }

      &.active {
        color: @primary-color;
        background: fade(@primary-color, 8%);
        border-color: fade(@primary-color, 38%);
      }

      .action-led {
        width: 6px;
        height: 6px;
        background: #d0d7e2;
        border-radius: 50%;

        &.on {
          background: #52c41a;
          box-shadow: 0 0 0 3px rgba(82, 196, 26, 0.16);
        }
      }
    }

    .hd-export {
      height: 32px;
      padding: 0 16px;
      font-weight: 500;
      border: 0;
      border-radius: 9px;
      background: linear-gradient(135deg, @primary-color 0%, #2f86f6 100%);
      box-shadow: 0 6px 16px -8px fade(@primary-color, 80%);

      &:not(:disabled):hover {
        background: linear-gradient(135deg, #2f86f6 0%, #4f9dff 100%);
      }
    }
  }

  @keyframes rt-seg-pulse {
    50% {
      opacity: 0.35;
    }
  }

  /* 窄屏隐藏副标题与上下文，保住主操作 */
  @media (max-width: 1500px) {
    .rt-header .hd-sub {
      display: none;
    }
  }

  @media (max-width: 1200px) {
    .rt-header .hd-ctx {
      display: none;
    }
  }
</style>
