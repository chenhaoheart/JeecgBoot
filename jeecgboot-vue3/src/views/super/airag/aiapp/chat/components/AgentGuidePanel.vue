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
        <header class="agent-guide-group-head">
          <Icon v-if="group.icon" :icon="group.icon" :size="18" class="agent-guide-group-icon" />
          <div class="agent-guide-group-text">
            <div class="agent-guide-group-title">{{ group.title }}</div>
            <div v-if="group.description" class="agent-guide-group-desc">{{ group.description }}</div>
          </div>
        </header>
        <div class="agent-guide-items">
          <button
            v-for="item in group.items"
            :key="item.id"
            type="button"
            class="agent-guide-item"
            :data-item-id="item.id"
            @click="handleSelect(item)"
          >
            <Icon v-if="item.icon" :icon="item.icon" :size="18" class="agent-guide-item-icon" />
            <span class="agent-guide-item-text">
              <span class="agent-guide-item-title">{{ item.title }}</span>
              <span v-if="item.description" class="agent-guide-item-desc">{{ item.description }}</span>
            </span>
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
    padding: 4px 2px 18px;
    box-sizing: border-box;
    color: var(--ai-ink, #172033);
    container-type: inline-size;

    .agent-guide-hero {
      padding: 6px 4px 14px;
      text-align: center;
    }

    .agent-guide-title {
      font-size: 22px;
      font-weight: 600;
      line-height: 1.35;
      color: var(--ai-ink, #172033);
    }

    .agent-guide-subtitle {
      margin-top: 6px;
      font-size: 13px;
      line-height: 1.5;
      color: var(--ai-ink-3, #4f5a70);
    }

    .agent-guide-tips {
      list-style: none;
      margin: 12px auto 0;
      padding: 10px 14px;
      max-width: 720px;
      text-align: left;
      background: rgba(255, 255, 255, 0.72);
      border: 1px solid var(--ai-line, rgba(23, 43, 99, 0.1));
      border-radius: 12px;
    }

    .agent-guide-tip {
      display: flex;
      align-items: flex-start;
      gap: 8px;
      font-size: 12px;
      line-height: 1.6;
      color: var(--ai-ink-2, #445066);

      & + .agent-guide-tip {
        margin-top: 4px;
      }
    }

    .agent-guide-tip-dot {
      flex: none;
      width: 6px;
      height: 6px;
      margin-top: 7px;
      border-radius: 50%;
      background: var(--ai-accent, #1890ff);
    }

    .agent-guide-tip-text {
      min-width: 0;
      overflow-wrap: anywhere;
    }

    .agent-guide-groups {
      display: flex;
      flex-direction: column;
      gap: 12px;
      margin-top: 12px;
    }

    .agent-guide-group {
      padding: 12px 14px 14px;
      background: rgba(255, 255, 255, 0.82);
      border: 1px solid var(--ai-line, rgba(23, 43, 99, 0.1));
      border-radius: 14px;
      box-shadow: var(--ai-shadow-card, 0 1px 2px rgba(16, 40, 80, 0.04), 0 6px 16px -10px rgba(16, 40, 80, 0.18));
    }

    .agent-guide-group-head {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-bottom: 10px;
      min-width: 0;
    }

    .agent-guide-group-icon {
      flex: none;
      color: var(--ai-accent-strong, #1a6ef0);
    }

    .agent-guide-group-text {
      min-width: 0;
    }

    .agent-guide-group-title {
      font-size: 14px;
      font-weight: 600;
      line-height: 1.4;
      color: var(--ai-ink, #172033);
    }

    .agent-guide-group-desc {
      margin-top: 2px;
      font-size: 12px;
      line-height: 1.45;
      color: var(--ai-ink-4, #8a94a8);
      overflow-wrap: anywhere;
    }

    .agent-guide-items {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
      gap: 8px;
    }

    .agent-guide-item {
      display: flex;
      align-items: flex-start;
      gap: 8px;
      width: 100%;
      min-width: 0;
      padding: 9px 10px;
      margin: 0;
      font: inherit;
      color: inherit;
      text-align: left;
      background: var(--ai-surface, #ffffff);
      border: 1px solid var(--ai-line, rgba(23, 43, 99, 0.1));
      border-radius: 10px;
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
      margin-top: 1px;
      color: var(--ai-accent-strong, #1a6ef0);
    }

    .agent-guide-item-text {
      display: flex;
      flex-direction: column;
      min-width: 0;
    }

    .agent-guide-item-title {
      font-size: 13px;
      font-weight: 500;
      line-height: 1.4;
      color: var(--ai-ink, #172033);
      overflow-wrap: anywhere;
    }

    .agent-guide-item-desc {
      margin-top: 2px;
      font-size: 12px;
      line-height: 1.45;
      color: var(--ai-ink-3, #4f5a70);
      overflow-wrap: anywhere;
    }

    // 悬浮窗/窄容器：紧凑布局，限制高度可滚动，不挤压底部输入区
    @container (max-width: 520px) {
      .agent-guide-hero {
        padding: 4px 2px 10px;
        text-align: left;
      }

      .agent-guide-title {
        font-size: 18px;
      }

      .agent-guide-tips {
        margin-top: 8px;
        padding: 8px 10px;
      }

      .agent-guide-groups {
        gap: 8px;
        margin-top: 8px;
      }

      .agent-guide-group {
        padding: 10px 10px 12px;
      }

      .agent-guide-items {
        grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
        gap: 6px;
      }

      .agent-guide-item {
        padding: 8px 9px;
      }
    }
  }

  // 极窄屏幕兜底单列
  @media (max-width: 480px) {
    .agent-guide-panel {
      .agent-guide-items {
        grid-template-columns: 1fr;
      }
    }
  }
</style>