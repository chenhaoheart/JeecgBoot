<template>
  <div class="agent-guide-panel">
    <div v-if="guide.title || guide.subtitle || (guide.tips && guide.tips.length)" class="agent-guide-hero">
      <div v-if="guide.title" class="agent-guide-title">{{ guide.title }}</div>
      <div v-if="guide.subtitle" class="agent-guide-subtitle">{{ guide.subtitle }}</div>
      <ul v-if="guide.tips && guide.tips.length" class="agent-guide-tips">
        <li v-for="(tip, index) in guide.tips" :key="index" class="agent-guide-tip">
          <span class="agent-guide-tip-dot" aria-hidden="true"></span>
          <span class="agent-guide-tip-text">{{ tip }}</span>
        </li>
      </ul>
    </div>
    <div v-if="guide.groups && guide.groups.length" class="agent-guide-groups">
      <section v-for="group in guide.groups" :key="group.code" class="agent-guide-group" :data-group="group.code">
        <header class="agent-guide-group-head" :title="group.description || undefined">
          <Icon v-if="group.icon" :icon="group.icon" :size="16" class="agent-guide-group-icon" />
          <div class="agent-guide-group-title">{{ group.title }}</div>
        </header>
        <div class="agent-guide-items">
          <button
            v-for="item in group.items"
            :key="item.id"
            type="button"
            class="agent-guide-item"
            :data-item-id="item.id"
            :title="item.description || item.title"
            :aria-label="item.title"
            @click="handleSelect(item)"
          >
            <Icon v-if="item.icon" :icon="item.icon" :size="16" class="agent-guide-item-icon" />
            <span class="agent-guide-item-title">{{ item.title }}</span>
          </button>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { Icon } from '/@/components/Icon';
  import type { AgentGuide, AgentGuideItem } from '../generalAgent.api';

  const props = defineProps<{
    guide: AgentGuide;
  }>();

  const emit = defineEmits<{
    (e: 'select', item: AgentGuideItem): void;
  }>();

  function handleSelect(item: AgentGuideItem) {
    if (!item) {
      return;
    }
    emit('select', item);
  }
</script>

<style lang="less" scoped>
  .agent-guide-panel {
    width: 100%;
    max-width: 920px;
    margin: 0 auto;
    padding: 2px 2px 14px;
    box-sizing: border-box;
    color: var(--ai-ink, #172033);
    container-type: inline-size;

    .agent-guide-hero {
      padding: 4px 4px 8px;
      text-align: center;
    }

    .agent-guide-title {
      font-size: 20px;
      font-weight: 600;
      line-height: 1.35;
      color: var(--ai-ink, #172033);
    }

    .agent-guide-subtitle {
      margin-top: 4px;
      font-size: 12px;
      line-height: 1.5;
      color: var(--ai-ink-3, #4f5a70);
    }

    .agent-guide-tips {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: 4px 14px;
      list-style: none;
      margin: 8px auto 0;
      padding: 0;
      max-width: 780px;
      text-align: left;
    }

    .agent-guide-tip {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      font-size: 12px;
      line-height: 1.5;
      color: var(--ai-ink-3, #4f5a70);
    }

    .agent-guide-tip-dot {
      flex: none;
      width: 4px;
      height: 4px;
      border-radius: 50%;
      background: var(--ai-accent, #1890ff);
      opacity: 0.85;
    }

    .agent-guide-tip-text {
      min-width: 0;
      overflow-wrap: anywhere;
    }

    .agent-guide-groups {
      display: flex;
      flex-direction: column;
      gap: 8px;
      margin-top: 8px;
    }

    .agent-guide-group {
      padding: 10px 12px 12px;
      background: rgba(255, 255, 255, 0.82);
      border: 1px solid var(--ai-line, rgba(23, 43, 99, 0.1));
      border-radius: 12px;
      box-shadow: var(--ai-shadow-card, 0 1px 2px rgba(16, 40, 80, 0.04), 0 6px 16px -10px rgba(16, 40, 80, 0.18));
    }

    .agent-guide-group-head {
      display: flex;
      align-items: center;
      gap: 6px;
      margin-bottom: 8px;
      min-width: 0;
    }

    .agent-guide-group-icon {
      flex: none;
      color: var(--ai-accent-strong, #1a6ef0);
    }

    .agent-guide-group-title {
      font-size: 13px;
      font-weight: 600;
      line-height: 1.4;
      color: var(--ai-ink, #172033);
      overflow-wrap: anywhere;
    }

    .agent-guide-items {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
      gap: 6px;
    }

    .agent-guide-item {
      display: flex;
      align-items: center;
      gap: 6px;
      width: 100%;
      min-width: 0;
      padding: 7px 10px;
      margin: 0;
      font: inherit;
      color: inherit;
      text-align: left;
      background: var(--ai-surface, #ffffff);
      border: 1px solid var(--ai-line, rgba(23, 43, 99, 0.1));
      border-radius: 8px;
      cursor: pointer;
      transition: border-color 0.15s ease, background-color 0.15s ease, transform 0.15s ease;

      &:hover {
        border-color: var(--ai-accent-border, rgba(24, 144, 255, 0.45));
        background: var(--ai-accent-tint, #e8f2ff);
      }

      &:active {
        transform: translateY(1px);
      }

      &:focus-visible {
        outline: 2px solid var(--ai-focus, #8ec5ff);
        outline-offset: 1px;
      }
    }

    .agent-guide-item-icon {
      flex: none;
      color: var(--ai-accent-strong, #1a6ef0);
    }

    .agent-guide-item-title {
      min-width: 0;
      font-size: 13px;
      font-weight: 500;
      line-height: 1.4;
      color: var(--ai-ink, #172033);
      overflow-wrap: anywhere;
    }

    // 悬浮窗/窄容器：紧凑布局，限制高度可滚动，不挤压底部输入区
    @container (max-width: 520px) {
      .agent-guide-hero {
        padding: 2px 2px 8px;
        text-align: left;
      }

      .agent-guide-title {
        font-size: 17px;
      }

      .agent-guide-tips {
        justify-content: flex-start;
        gap: 3px 12px;
        margin-top: 6px;
      }

      .agent-guide-groups {
        gap: 6px;
        margin-top: 6px;
      }

      .agent-guide-group {
        padding: 8px 10px 10px;
      }

      .agent-guide-group-head {
        margin-bottom: 6px;
      }

      .agent-guide-items {
        grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
        gap: 6px;
      }

      .agent-guide-item {
        padding: 6px 8px;
      }
    }
  }

  // 极窄屏幕兜底单列
  @media (max-width: 420px) {
    .agent-guide-panel {
      .agent-guide-items {
        grid-template-columns: 1fr;
      }
    }
  }
</style>