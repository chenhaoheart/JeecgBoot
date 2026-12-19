<template>
  <div class="wrap ai-assistant-theme">
    <div class="content">
      <AiChat @agent-action="handleAgentAction"></AiChat>
    </div>
  </div>
</template>

<script setup>
  import { useRouter } from 'vue-router';
  import AiChat from '/@/views/super/airag/aiapp/chat/AiChat.vue';
  import { runAgentAction } from './agentAction';

  const router = useRouter();
  // 通用智能体打开了页面、或把生成报告交给报告工作台时跳转过去
  const handleAgentAction = (action) => runAgentAction(router, action);
  
</script>

<style lang="less" scoped>
  .wrap {
    height: 100%;
    width: 100%;
    .content {
      background: #fff;
      width: 100%;
      height: 100%;
    }
  }
</style>
<style lang="less">
  // AI 助手主题，与悬浮窗保持一致
  @import './aiAssistantTheme.less';
</style>
