import type { CSSProperties } from 'vue';
import { computed, reactive, ref, unref } from 'vue';
import { useWindowSizeFn } from '/@/hooks/event/useWindowSizeFn';

export interface FloatWindowRect {
  left: number;
  top: number;
  width: number;
  height: number;
}

interface FloatWindowOptions {
  /** 位置大小在 localStorage 中的 key */
  storageKey: string;
  defaultWidth: number;
  defaultHeight: number;
  minWidth: number;
  minHeight: number;
}

type ResizeDir = 'e' | 's' | 'se';

/** 窗口与视口边缘的最小间距 */
const MARGIN = 16;
/** 默认不遮挡顶栏+标签栏（约 84px） */
const DEFAULT_TOP_SAFE = 100;

export function useFloatWindow(options: FloatWindowOptions) {
  const { storageKey, defaultWidth, defaultHeight, minWidth, minHeight } = options;

  const maximized = ref(false);

  function getDefaultRect(): FloatWindowRect {
    const width = Math.min(defaultWidth, window.innerWidth - MARGIN * 2);
    const height = Math.min(defaultHeight, window.innerHeight - DEFAULT_TOP_SAFE);
    return {
      width,
      height,
      left: window.innerWidth - width - MARGIN,
      top: window.innerHeight - height - MARGIN,
    };
  }

  /** 把位置和大小限制在视口内；视口太小时允许低于最小尺寸 */
  function limitRect(rect: FloatWindowRect): FloatWindowRect {
    const width = Math.min(Math.max(rect.width, minWidth), Math.max(280, window.innerWidth - MARGIN * 2));
    const height = Math.min(Math.max(rect.height, minHeight), Math.max(280, window.innerHeight - MARGIN * 2));
    return {
      width,
      height,
      left: Math.min(Math.max(rect.left, MARGIN), Math.max(MARGIN, window.innerWidth - width - MARGIN)),
      top: Math.min(Math.max(rect.top, MARGIN), Math.max(MARGIN, window.innerHeight - height - MARGIN)),
    };
  }

  function readSavedRect(): FloatWindowRect | null {
    try {
      const saved = JSON.parse(localStorage.getItem(storageKey) || 'null');
      if (!saved || ![saved.left, saved.top, saved.width, saved.height].every((n) => Number.isFinite(n))) {
        return null;
      }
      maximized.value = !!saved.maximized;
      return { left: saved.left, top: saved.top, width: saved.width, height: saved.height };
    } catch (error) {
      console.error('读取AI助手悬浮窗位置失败', error);
      return null;
    }
  }

  function saveState() {
    try {
      localStorage.setItem(storageKey, JSON.stringify({ ...rect, maximized: maximized.value }));
    } catch (error) {
      console.error('保存AI助手悬浮窗位置失败', error);
    }
  }

  const savedRect = readSavedRect();
  const rect = reactive<FloatWindowRect>(limitRect(savedRect || getDefaultRect()));

  /**
   * 基于指针捕获的拖动：捕获后即使指针划过 iframe，事件也不会丢
   */
  function trackPointer(e: PointerEvent, onMove: (dx: number, dy: number) => void, onEnd?: () => void) {
    const target = e.currentTarget as HTMLElement;
    const startX = e.clientX;
    const startY = e.clientY;
    target.setPointerCapture(e.pointerId);

    const move = (ev: PointerEvent) => onMove(ev.clientX - startX, ev.clientY - startY);
    const end = () => {
      target.removeEventListener('pointermove', move);
      target.removeEventListener('pointerup', end);
      target.removeEventListener('pointercancel', end);
      onEnd?.();
    };
    target.addEventListener('pointermove', move);
    target.addEventListener('pointerup', end);
    target.addEventListener('pointercancel', end);
  }

  function handleDragStart(e: PointerEvent) {
    if (unref(maximized) || e.button !== 0) {
      return;
    }
    const { left, top } = rect;
    trackPointer(
      e,
      (dx, dy) => {
        Object.assign(rect, limitRect({ ...rect, left: left + dx, top: top + dy }));
      },
      saveState
    );
  }

  function handleResizeStart(dir: ResizeDir, e: PointerEvent) {
    if (unref(maximized) || e.button !== 0) {
      return;
    }
    const { width, height } = rect;
    const maxWidth = window.innerWidth - rect.left - MARGIN;
    const maxHeight = window.innerHeight - rect.top - MARGIN;
    trackPointer(
      e,
      (dx, dy) => {
        if (dir.includes('e')) {
          rect.width = Math.min(Math.max(width + dx, minWidth), maxWidth);
        }
        if (dir.includes('s')) {
          rect.height = Math.min(Math.max(height + dy, minHeight), maxHeight);
        }
      },
      saveState
    );
  }

  function toggleMaximize() {
    maximized.value = !maximized.value;
    saveState();
  }

  /**
   * 视口尺寸变化（页面缩放、换显示器）后重新贴住右下角。
   * 只调整位置，尺寸超出可视区时一并收缩，保证窗口始终完整可见。
   */
  function anchorBottomRight() {
    const width = Math.min(rect.width, Math.max(280, window.innerWidth - MARGIN * 2));
    const height = Math.min(rect.height, Math.max(280, window.innerHeight - MARGIN * 2));
    Object.assign(rect, {
      width,
      height,
      left: Math.max(MARGIN, window.innerWidth - width - MARGIN),
      top: Math.max(MARGIN, window.innerHeight - height - MARGIN),
    });
    saveState();
  }

  // 浏览器窗口变化后（如外接显示器拔掉）把悬浮窗拉回可视区域
  useWindowSizeFn(() => {
    Object.assign(rect, limitRect(rect));
  });

  const winStyle = computed<CSSProperties>(() => {
    // 最大化时由样式类接管尺寸
    if (unref(maximized)) {
      return {};
    }
    return {
      left: `${rect.left}px`,
      top: `${rect.top}px`,
      width: `${rect.width}px`,
      height: `${rect.height}px`,
    };
  });

  return { rect, maximized, winStyle, handleDragStart, handleResizeStart, toggleMaximize, anchorBottomRight };
}
