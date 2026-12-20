<template>
  <button
    type="button"
    class="ai-assistant-entry"
    :class="{ active: visible }"
    :aria-expanded="visible"
    aria-label="打开山洪AI助手"
    title="山洪AI助手"
    @click="toggleAiAssistant"
  >
    <span class="ai-assistant-entry__icon">
      <Icon icon="ant-design:robot-outlined" :size="18" />
    </span>
  </button>
</template>

<script setup lang="ts">
  import { Icon } from '/@/components/Icon';
  import { useAiAssistant } from './useAiAssistant';

  const { visible, toggleAiAssistant } = useAiAssistant();
</script>

<style lang="less">
  .ai-assistant-entry {
    position: fixed;
    right: 24px;
    bottom: 24px;
    z-index: 950;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 48px;
    height: 48px;
    padding: 0;
    cursor: pointer;
    background: rgba(255, 255, 255, 0.92);
    border: 1px solid rgba(255, 255, 255, 0.78);
    border-radius: 50%;
    box-shadow: 0 10px 24px rgba(15, 23, 42, 0.18), 0 2px 6px rgba(15, 23, 42, 0.08);
    backdrop-filter: blur(18px) saturate(1.5);
    -webkit-backdrop-filter: blur(18px) saturate(1.5);
    transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;

    &:hover {
      transform: translateY(-2px);
      box-shadow: 0 14px 30px rgba(15, 23, 42, 0.22), 0 3px 8px rgba(15, 23, 42, 0.1);
    }

    &:focus-visible {
      outline: 2px solid #8ec5ff;
      outline-offset: 3px;
    }

    &.active {
      border-color: rgba(99, 102, 241, 0.42);
      box-shadow: 0 10px 24px rgba(99, 102, 241, 0.2), 0 2px 6px rgba(15, 23, 42, 0.08);
    }

    &__icon {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 34px;
      height: 34px;
      color: #fff;
      background: linear-gradient(135deg, #8b5cf6 0%, #d946ef 55%, #fb7185 100%);
      border-radius: 50%;
      box-shadow: 0 4px 10px rgba(139, 92, 246, 0.35);
    }

    @media (max-width: 600px) {
      right: 16px;
      bottom: 16px;
    }
  }
</style>
