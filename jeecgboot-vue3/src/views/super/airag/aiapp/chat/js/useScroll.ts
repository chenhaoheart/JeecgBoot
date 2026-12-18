import type { Ref } from 'vue';
import { nextTick, ref, watch, onBeforeUnmount } from 'vue';

type ScrollElement = HTMLDivElement | null;

interface ScrollReturn {
  scrollRef: Ref<ScrollElement>;
  scrollToBottom: (smooth?: boolean) => Promise<void>;
  scrollToTop: () => Promise<void>;
  scrollToBottomIfAtBottom: () => Promise<void>;
  scrollToBottomIfAuto: () => Promise<void>;
}

export function useScroll(): ScrollReturn {
  const scrollRef = ref<ScrollElement>(null);
  // update-begin--author:liaozhiyang---date:20261027---for：【LHZP-1351】AI生成过程中用户向上滚动时不再强制滚动到底部
  const autoScroll = ref(true);
  // 距离底部小于该值视为在底部
  const bottomThreshold = 30;
  // 是否正在拖动滚动条
  let dragging = false;
  let lastScrollTop = 0;
  let touchStartY = 0;
  const getDistanceToBottom = (el: HTMLDivElement) => el.scrollHeight - el.scrollTop - el.clientHeight;
  const getMaxScrollTop = (el: HTMLDivElement) => Math.max(0, el.scrollHeight - el.clientHeight);
  const prefersReducedMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;

  // 统一滚动动画：targetTop 为 null 表示“跟随底部”，否则为滚轮的目标位置
  let frameId = 0;
  let targetTop: number | null = null;
  const cancelSmoothScroll = () => {
    if (frameId) {
      cancelAnimationFrame(frameId);
      frameId = 0;
    }
  };
  const runSmoothScroll = () => {
    const el = scrollRef.value;
    if (!el) {
      frameId = 0;
      return;
    }
    if (targetTop === null) {
      // 自动跟随底部：用户接管滚动后立即让出控制权
      if (!autoScroll.value || dragging) {
        frameId = 0;
        return;
      }
      const distance = getDistanceToBottom(el);
      if (distance <= 1) {
        frameId = 0;
        return;
      }
      // 按剩余距离的比例滚动：越接近底部越慢，衔接自然
      el.scrollTop += Math.max(1, Math.ceil(distance / 4));
    } else {
      // 滚轮：向目标位置做插值，避免一格一跳
      const goal = Math.min(targetTop, getMaxScrollTop(el));
      const distance = goal - el.scrollTop;
      if (Math.abs(distance) <= 1) {
        frameId = 0;
        return;
      }
      el.scrollTop += distance * 0.3;
    }
    frameId = requestAnimationFrame(runSmoothScroll);
  };
  const startSmoothScroll = (follow: boolean, target = 0) => {
    targetTop = follow ? null : target;
    if (!frameId) frameId = requestAnimationFrame(runSmoothScroll);
  };
  const smoothScrollToBottom = () => {
    const el = scrollRef.value;
    if (!el) return;
    // 尊重系统“减少动态效果”设置，直接定位
    if (prefersReducedMotion()) {
      cancelSmoothScroll();
      el.scrollTop = el.scrollHeight;
      return;
    }
    // 首屏、切换会话这类大跨度定位直接跳到底部，避免长距离滚动动画
    if (getDistanceToBottom(el) > el.clientHeight) {
      cancelSmoothScroll();
      el.scrollTop = el.scrollHeight;
      return;
    }
    startSmoothScroll(true);
  };
  // 内容可滚动时才暂停，避免内容未溢出时误暂停导致后续不再跟随
  const pauseAutoScroll = () => {
    const el = scrollRef.value;
    if (el && el.scrollHeight > el.clientHeight) {
      autoScroll.value = false;
      // 用户接管滚动时打断正在进行的平滑跟随
      cancelSmoothScroll();
    }
  };
  // 判断滚轮是否落在内部可滚动区域（如展开的工具输出、代码块），这类区域交给浏览器原生滚动
  const canNestedScroll = (target: EventTarget | null, root: HTMLElement, delta: number) => {
    let node = target instanceof HTMLElement ? target : null;
    while (node && node !== root) {
      if (node.scrollHeight > node.clientHeight) {
        const overflowY = window.getComputedStyle(node).overflowY;
        if (overflowY === 'auto' || overflowY === 'scroll') {
          const maxScrollTop = node.scrollHeight - node.clientHeight;
          if (delta < 0 ? node.scrollTop > 0 : node.scrollTop < maxScrollTop) {
            return true;
          }
        }
      }
      node = node.parentElement;
    }
    return false;
  };
  // 鼠标滚轮：接管默认滚动，按目标位置插值，滚轮不再一格一跳
  const handleWheel = (e: WheelEvent) => {
    const el = scrollRef.value;
    if (!el || e.ctrlKey) return;
    // 系统开启“减少动态效果”时不接管，保持原生滚动
    if (prefersReducedMotion()) return;
    // 横向滚动（如 Shift+滚轮）交还给浏览器
    if (Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
    if (el.scrollHeight <= el.clientHeight) return;
    let delta = e.deltaY;
    if (e.deltaMode === 1) {
      delta *= 16;
    } else if (e.deltaMode === 2) {
      delta *= el.clientHeight;
    }
    if (!delta) return;
    if (canNestedScroll(e.target, el, delta)) return;
    e.preventDefault();
    // 向上滚动：暂停自动跟随，并把控制权交给用户
    if (delta < 0) pauseAutoScroll();
    const base = frameId && targetTop !== null ? targetTop : el.scrollTop;
    startSmoothScroll(false, Math.min(Math.max(base + delta, 0), getMaxScrollTop(el)));
  };
  // 移动端手指下滑（内容向上）：暂停
  const handleTouchStart = (e: TouchEvent) => {
    touchStartY = e.touches[0]?.clientY ?? 0;
  };
  const handleTouchMove = (e: TouchEvent) => {
    if ((e.touches[0]?.clientY ?? 0) > touchStartY) pauseAutoScroll();
  };
  // 拖动滚动条期间不自动滚动（点击滚动条时 target 为容器本身）
  const handlePointerDown = (e: PointerEvent) => {
    if (e.target === scrollRef.value) {
      dragging = true;
      cancelSmoothScroll();
      window.addEventListener('pointerup', handlePointerUp, { once: true });
    }
  };
  const handlePointerUp = () => {
    dragging = false;
    const el = scrollRef.value;
    if (el) autoScroll.value = getDistanceToBottom(el) <= bottomThreshold;
  };
  const handleScroll = () => {
    const el = scrollRef.value;
    if (!el) return;
    const scrollTop = el.scrollTop;
    const distanceToBottom = getDistanceToBottom(el);
    if (scrollTop < lastScrollTop && distanceToBottom > bottomThreshold) {
      // 向上滚动离开底部（键盘、拖动滚动条等）
      autoScroll.value = false;
    } else if (scrollTop >= lastScrollTop && distanceToBottom <= bottomThreshold && !dragging) {
      // 向下滚动回到底部，恢复跟随
      autoScroll.value = true;
    }
    lastScrollTop = scrollTop;
  };
  // 除滚轮外都使用 passive 监听；滚轮需要 preventDefault 接管
  const passiveListeners: [string, any][] = [
    ['scroll', handleScroll],
    ['touchstart', handleTouchStart],
    ['touchmove', handleTouchMove],
    ['pointerdown', handlePointerDown],
  ];
  watch(scrollRef, (el, oldEl) => {
    cancelSmoothScroll();
    passiveListeners.forEach(([type, fn]) => {
      oldEl?.removeEventListener(type, fn);
      el?.addEventListener(type, fn, { passive: true });
    });
    oldEl?.removeEventListener('wheel', handleWheel);
    el?.addEventListener('wheel', handleWheel, { passive: false });
  });
  onBeforeUnmount(() => {
    passiveListeners.forEach(([type, fn]) => scrollRef.value?.removeEventListener(type, fn));
    scrollRef.value?.removeEventListener('wheel', handleWheel);
    window.removeEventListener('pointerup', handlePointerUp);
    cancelSmoothScroll();
  });

  // 强制滚动到底部（如用户发送消息），并恢复自动跟随；smooth=false 用于首屏/切换会话直接定位
  const scrollToBottom = async (smooth = true) => {
    await nextTick();
    autoScroll.value = true;
    const el = scrollRef.value;
    if (!el) return;
    if (!smooth) {
      cancelSmoothScroll();
      el.scrollTop = el.scrollHeight;
      return;
    }
    smoothScrollToBottom();
  };

  // 仅在自动跟随状态下滚动到底部（用于AI流式输出过程）
  const scrollToBottomIfAuto = async () => {
    await nextTick();
    if (autoScroll.value && !dragging) smoothScrollToBottom();
  };
  // update-end--author:liaozhiyang---date:20261027---for：【LHZP-1351】AI生成过程中用户向上滚动时不再强制滚动到底部

  const scrollToTop = async () => {
    await nextTick();
    cancelSmoothScroll();
    if (scrollRef.value) scrollRef.value.scrollTop = 0;
  };

  const scrollToBottomIfAtBottom = async () => {
    await nextTick();
    if (scrollRef.value) {
      const threshold = 100; // Threshold, indicating the distance threshold to the bottom of the scroll bar.
      const distanceToBottom = scrollRef.value.scrollHeight - scrollRef.value.scrollTop - scrollRef.value.clientHeight;
      if (distanceToBottom <= threshold) {
        cancelSmoothScroll();
        scrollRef.value.scrollTop = scrollRef.value.scrollHeight;
      }
    }
  };

  return {
    scrollRef,
    scrollToBottom,
    scrollToTop,
    scrollToBottomIfAtBottom,
    scrollToBottomIfAuto,
  };
}
