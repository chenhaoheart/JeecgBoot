<template>
  <div v-if="getMenuFixed && !getIsMobile" :style="getHiddenDomStyle" v-show="showClassSideBarRef"></div>
  <Sider
    v-show="showClassSideBarRef"
    ref="sideRef"
    breakpoint="lg"
    collapsible
    :class="getSiderClass"
    :width="getMenuWidth"
    :collapsed="getCollapsed"
    :collapsedWidth="getCollapsedWidth"
    :theme="getMenuTheme"
    @breakpoint="onBreakpointChange"
    :trigger="getTrigger"
    v-bind="getTriggerAttr"
  >
    <template #trigger v-if="getShowTrigger">
      <LayoutTrigger />
    </template>
    <LayoutMenu :theme="getMenuTheme" :menuMode="getMode" :splitType="getSplitType" />
    <DragBar ref="dragBarRef" />
  </Sider>
</template>
<script lang="ts">
  import { computed, defineComponent, ref, unref, CSSProperties, h } from 'vue';

  import { Layout } from 'ant-design-vue';
  import LayoutMenu from '../menu/index.vue';
  import LayoutTrigger from '/@/layouts/default/trigger/index.vue';

  import { MenuModeEnum, MenuSplitTyeEnum } from '/@/enums/menuEnum';

  import { useAppStore } from "@/store/modules/app";
  import { useGlobSetting } from "/@/hooks/setting";
  import { useMenuSetting } from '/@/hooks/setting/useMenuSetting';
  import { useTrigger, useDragLine, useSiderEvent } from './useLayoutSider';
  import { useAppInject } from '/@/hooks/web/useAppInject';
  import { useDesign } from '/@/hooks/web/useDesign';

  import DragBar from './DragBar.vue';

  export default defineComponent({
    name: 'LayoutSideBar',
    components: { Sider: Layout.Sider, LayoutMenu, DragBar, LayoutTrigger },
    setup() {
      const dragBarRef = ref<ElRef>(null);
      const sideRef = ref<ElRef>(null);

      const { getCollapsed, getMenuWidth, getSplit, getMenuTheme, getRealWidth, getMenuHidden, getMenuFixed, getIsMixMode, toggleCollapsed } =
        useMenuSetting();

      const { prefixCls } = useDesign('layout-sideBar');

      const glob = useGlobSetting()
      const appStore = useAppStore()

      const { getIsMobile } = useAppInject();

      const { getTriggerAttr, getShowTrigger } = useTrigger(getIsMobile);

      useDragLine(sideRef, dragBarRef);

      const { getCollapsedWidth, onBreakpointChange } = useSiderEvent();

      const getMode = computed(() => {
        return unref(getSplit) ? MenuModeEnum.INLINE : null;
      });

      const getSplitType = computed(() => {
        return unref(getSplit) ? MenuSplitTyeEnum.LEFT : MenuSplitTyeEnum.NONE;
      });

      const showClassSideBarRef = computed(() => {
        // 控制是否显示侧边栏
        if (appStore.getLayoutHideSider) {
          return false;
        }
        return unref(getSplit) ? !unref(getMenuHidden) : true;
      });

      const getSiderClass = computed(() => {
        return [
          prefixCls,
          {
            [`${prefixCls}--fixed`]: unref(getMenuFixed),
            [`${prefixCls}--mix`]: unref(getIsMixMode) && !unref(getIsMobile),
            // 【JEECG作为乾坤子应用】
            [`${prefixCls}--qiankun-micro`]: glob.isQiankunMicro,
          },
        ];
      });

      const getHiddenDomStyle = computed((): CSSProperties => {
        const width = `${unref(getRealWidth)}px`;
        return {
          width: width,
          overflow: 'hidden',
          flex: `0 0 ${width}`,
          maxWidth: width,
          minWidth: width,
          transition: 'all 0.2s',
        };
      });

      // 在此处使用计算量可能会导致sider异常
      // andv 更新后，如果trigger插槽可用，则此处代码可废弃
      const getTrigger = h(LayoutTrigger);

      return {
        prefixCls,
        sideRef,
        dragBarRef,
        getIsMobile,
        getHiddenDomStyle,
        getSiderClass,
        getTrigger,
        getTriggerAttr,
        getCollapsedWidth,
        getMenuFixed,
        showClassSideBarRef,
        getMenuWidth,
        getCollapsed,
        getMenuTheme,
        onBreakpointChange,
        getMode,
        getSplitType,
        getShowTrigger,
        toggleCollapsed,
      };
    },
  });
</script>
<style lang="less">
  @prefix-cls: ~'@{namespace}-layout-sideBar';

  .@{prefix-cls} {
    z-index: @layout-sider-fixed-z-index;

    &--fixed {
      position: fixed !important;
      top: 0;
      left: 0;
      height: 100%;
    }

    // 【JEECG作为乾坤子应用】
    &--qiankun-micro {
      position: absolute !important;
    }

    &--mix {
      top: @header-height;
      height: calc(100% - @header-height);
    }

    &.ant-layout-sider-dark {
      --side-ink: rgba(226, 232, 240, 0.74);
      --side-arrow: rgba(148, 163, 184, 0.72);
      --side-line: rgba(148, 163, 184, 0.1);

      position: relative;
      overflow: hidden;
      background:
        radial-gradient(300px 260px at 12% -2%, rgba(59, 130, 246, 0.3), transparent 68%),
        radial-gradient(280px 320px at 108% 34%, rgba(139, 92, 246, 0.18), transparent 70%),
        radial-gradient(240px 300px at -10% 100%, rgba(6, 182, 212, 0.16), transparent 72%),
        linear-gradient(180deg, #06142b 0%, #071a38 48%, #08152e 100%) !important;
      border-right: 1px solid rgba(125, 211, 252, 0.12);
      box-shadow: 10px 0 34px -28px rgba(2, 6, 23, 0.85), inset -1px 0 0 rgba(255, 255, 255, 0.04);
      backdrop-filter: blur(22px) saturate(1.3);
      -webkit-backdrop-filter: blur(22px) saturate(1.3);

      &::before {
        position: absolute;
        inset: 0;
        z-index: 0;
        pointer-events: none;
        content: '';
        background-image: linear-gradient(rgba(148, 163, 184, 0.045) 1px, transparent 1px),
          linear-gradient(90deg, rgba(148, 163, 184, 0.045) 1px, transparent 1px);
        background-size: 28px 28px;
        mask-image: linear-gradient(to bottom, rgba(0, 0, 0, 0.55), transparent 72%);
        -webkit-mask-image: linear-gradient(to bottom, rgba(0, 0, 0, 0.55), transparent 72%);
      }

      .ant-layout-sider-children {
        position: relative;
        z-index: 1;
      }

      .ant-layout-sider-trigger {
        color: rgba(191, 219, 254, 0.72) !important;
        background-color: rgba(255, 255, 255, 0.04) !important;
        border-top: 1px solid var(--side-line);
        backdrop-filter: blur(12px) saturate(1.3);
        -webkit-backdrop-filter: blur(12px) saturate(1.3);
        transition: color 0.2s ease, background-color 0.2s ease;

        &:hover {
          color: #fff !important;
          background-color: rgba(59, 130, 246, 0.18) !important;
        }
      }

      .ant-layout-sider-zero-width-trigger {
        color: #e0f2fe;
        background: rgba(8, 28, 60, 0.9);
        border: 1px solid rgba(125, 211, 252, 0.18);
        border-left: 0;
        border-radius: 0 12px 12px 0;
        box-shadow: 8px 8px 20px -12px rgba(2, 6, 23, 0.8);
        backdrop-filter: blur(16px) saturate(1.4);
        -webkit-backdrop-filter: blur(16px) saturate(1.4);
      }

      .scroll-container {
        box-sizing: border-box;
        padding: 12px 10px 18px;
        scrollbar-width: none;
        -ms-overflow-style: none;

        &::-webkit-scrollbar {
          width: 0;
          height: 0;
        }
      }

      // 顶部 Logo：渐变玻璃徽标
      .jeecg-layout-menu-logo {
        display: flex;
        align-items: center;
        height: @header-height;
        padding: 0 16px !important;
        background: transparent !important;
        border-bottom: 1px solid var(--side-line);
        box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.03);

        &::before {
          display: block;
          flex: none;
          width: 32px;
          height: 32px;
          content: '';
          background:
            radial-gradient(circle at 30% 28%, rgba(255, 255, 255, 0.45), transparent 32%),
            linear-gradient(135deg, #2563eb 0%, #06b6d4 52%, #8b5cf6 100%);
          border-radius: 11px;
          box-shadow: 0 10px 22px -10px rgba(37, 99, 235, 0.85), inset 0 1px 0 rgba(255, 255, 255, 0.38);
        }

        .jeecg-app-logo__title {
          margin-left: 10px !important;
          color: #f4f8ff !important;
          font-size: 17px;
          font-weight: 700;
          letter-spacing: 0.04em;
          text-shadow: 0 0 18px rgba(96, 165, 250, 0.32);
        }
      }

      // 菜单：圆角玻璃项 + 蓝紫渐变选中态
      .jeecg-menu.jeecg-menu-dark {
        color: var(--side-ink);
        background: transparent !important;

        .jeecg-simple-menu__parent,
        .jeecg-simple-menu__parent > .jeecg-menu-submenu-title,
        .jeecg-simple-menu__children {
          background-color: transparent !important;
        }

        .jeecg-menu-item,
        .jeecg-menu-submenu {
          margin: 2px 0;
        }

        .jeecg-menu-item,
        .jeecg-menu-submenu-title {
          position: relative;
          padding-top: 10px !important;
          padding-right: 12px !important;
          padding-bottom: 10px !important;
          color: var(--side-ink) !important;
          font-size: 13px;
          font-weight: 500;
          letter-spacing: 0.01em;
          border-radius: 12px;
          transition: color 0.2s ease, background-color 0.2s ease, box-shadow 0.2s ease, transform 0.2s ease;

          .anticon {
            color: rgba(147, 197, 253, 0.78);
            transition: color 0.2s ease, filter 0.2s ease;
          }
        }

        .jeecg-menu-submenu-title-icon {
          color: var(--side-arrow) !important;
          transition: color 0.2s ease;
        }

        .jeecg-menu-item:hover,
        .jeecg-menu-submenu-title:hover {
          color: #fff !important;
          background-color: rgba(255, 255, 255, 0.065) !important;
          box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.06);

          .anticon {
            color: #8bd8ff;
            filter: drop-shadow(0 0 6px rgba(56, 189, 248, 0.45));
          }
        }

        .jeecg-simple-menu__parent.jeecg-menu-child-item-active > .jeecg-menu-submenu-title {
          color: #f8fafc !important;
          background-color: transparent !important;
          background-image: linear-gradient(120deg, rgba(59, 130, 246, 0.18), rgba(139, 92, 246, 0.12)) !important;
          box-shadow: inset 0 0 0 1px rgba(125, 211, 252, 0.14);

          .anticon {
            color: #bfe3ff;
          }
        }

        .jeecg-menu-item.jeecg-menu-item-selected,
        .jeecg-menu-item.jeecg-menu-item-active:not(.jeecg-menu-submenu) {
          color: #fff !important;
          background-color: transparent !important;
          background-image: linear-gradient(135deg, rgba(37, 99, 235, 0.96) 0%, rgba(59, 130, 246, 0.94) 48%, rgba(139, 92, 246, 0.92) 100%) !important;
          box-shadow: 0 12px 24px -14px rgba(37, 99, 235, 0.9), inset 0 1px 0 rgba(255, 255, 255, 0.26),
            inset 0 0 0 1px rgba(147, 197, 253, 0.28);

          &::before {
            position: absolute;
            top: 50%;
            left: 0;
            width: 3px;
            height: 18px;
            content: '';
            background: #67e8f9;
            border-radius: 0 4px 4px 0;
            box-shadow: 0 0 10px rgba(34, 211, 238, 0.9);
            transform: translateY(-50%);
          }

          .anticon {
            color: #fff !important;
            filter: drop-shadow(0 0 6px rgba(255, 255, 255, 0.32));
          }
        }

        .jeecg-simple-menu-tag {
          background-image: linear-gradient(135deg, #38bdf8, #818cf8);
          border-radius: 999px;
          box-shadow: 0 0 12px rgba(56, 189, 248, 0.5);
        }
      }

      // 折叠态：只保留居中的图标胶囊
      &.ant-layout-sider-collapsed {
        .scroll-container {
          padding: 10px 6px 16px;
        }

        .jeecg-layout-menu-logo {
          justify-content: center;
          padding: 0 !important;
        }

        .jeecg-menu.jeecg-menu-dark {
          .jeecg-menu-item,
          .jeecg-menu-submenu-title {
            justify-content: center;
            height: 44px;
            padding: 0 !important;
            line-height: 44px;
          }

          .jeecg-menu-submenu-title-icon {
            display: none;
          }
        }

        .jeecg-menu-item.jeecg-menu-item-selected::before {
          display: none;
        }
      }
    }

    &:not(.ant-layout-sider-dark) {
      // box-shadow: 2px 0 8px 0 rgba(29, 35, 41, 0.05);

      .ant-layout-sider-trigger {
        color: @text-color-base;
        border-top: 1px solid @border-color-light;
      }
    }

    .ant-layout-sider-zero-width-trigger {
      top: 40%;
      z-index: 10;
    }

    & .ant-layout-sider-trigger {
      height: 36px;
      line-height: 36px;
    }
  }

  // 折叠侧栏弹出的子菜单也使用深色液态玻璃
  .jeecg-menu-menu-popover {
    .ant-popover-inner {
      padding: 0;
      overflow: hidden;
      background: rgba(7, 21, 46, 0.94);
      border: 1px solid rgba(125, 211, 252, 0.16);
      border-radius: 14px;
      box-shadow: 0 24px 48px -24px rgba(2, 6, 23, 0.9), inset 0 1px 0 rgba(255, 255, 255, 0.08);
      backdrop-filter: blur(22px) saturate(1.4);
      -webkit-backdrop-filter: blur(22px) saturate(1.4);
    }

    .ant-popover-inner-content {
      padding: 8px;
    }

    .jeecg-menu {
      background: transparent !important;
    }

    .jeecg-menu-item,
    .jeecg-menu-submenu-title {
      margin: 2px 0;
      padding: 10px 12px !important;
      color: rgba(226, 232, 240, 0.78) !important;
      border-radius: 10px;
      transition: color 0.2s ease, background-color 0.2s ease;

      &:hover {
        color: #fff !important;
        background-color: rgba(255, 255, 255, 0.08) !important;
      }
    }

    .jeecg-menu-item-selected {
      color: #fff !important;
      background: linear-gradient(135deg, #2563eb, #7c3aed) !important;
    }
  }
</style>
