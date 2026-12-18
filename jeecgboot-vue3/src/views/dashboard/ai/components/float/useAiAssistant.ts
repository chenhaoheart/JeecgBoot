import { ref } from 'vue';

/** 悬浮窗是否显示：关闭只是隐藏，组件保持挂载，切换页面不会丢会话 */
const visible = ref(false);
/** 是否打开过：首次打开才加载悬浮窗，不用 AI 助手的用户不产生任何开销 */
const loaded = ref(false);

function openAiAssistant() {
  loaded.value = true;
  visible.value = true;
}

function closeAiAssistant() {
  visible.value = false;
}

function toggleAiAssistant() {
  visible.value ? closeAiAssistant() : openAiAssistant();
}

/** 布局卸载（退出登录等）时重置，避免重新登录后悬浮窗自动弹出 */
function resetAiAssistant() {
  visible.value = false;
  loaded.value = false;
}

export function useAiAssistant() {
  return {
    visible,
    loaded,
    openAiAssistant,
    closeAiAssistant,
    toggleAiAssistant,
    resetAiAssistant,
  };
}
