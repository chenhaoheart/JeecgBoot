<template>
  <div class="wrap ai-assistant-theme">
    <div class="content">
      <AiChat></AiChat>
    </div>
  </div>
</template>

<script setup>
  import AiChat from '/@/views/super/airag/aiapp/chat/AiChat.vue';
  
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
