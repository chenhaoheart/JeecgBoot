<template>
  <Layout :class="[layoutBoxClass]" v-bind="lockEvents">
    <LayoutFeatures />
    <!-- AI助手悬浮窗：挂在布局层而不是路由视图里，切换页面不卸载 -->
    <AiAssistantFloat v-if="getAiAssistantLoaded" />
    <!-- 全站右下角 AI 入口：仅一个图标，点击打开/关闭悬浮窗 -->
    <AiAssistantEntry />
    <LayoutHeader fixed v-if="getShowFullHeaderRef" />
    <Layout :class="[layoutClass]">
      <LayoutSideBar v-if="getShowSidebar || getIsMobile" />
      <Layout :class="layoutMainClass">
        <LayoutMultipleHeader />
        <LayoutContent />
        <LayoutFooter />
      </Layout>
    </Layout>
  </Layout>
</template>

<script lang="ts">
  import { defineComponent, computed, unref, ref } from 'vue';
  import { Layout } from 'ant-design-vue';
  import { createAsyncComponent } from '/@/utils/factory/createAsyncComponent';

  import LayoutHeader from './header/index.vue';
  import LayoutContent from './content/index.vue';
  import LayoutSideBar from './sider/index.vue';
  import LayoutMultipleHeader from './header/MultipleHeader.vue';

  import { useHeaderSetting } from '/@/hooks/setting/useHeaderSetting';
  import { useMenuSetting } from '/@/hooks/setting/useMenuSetting';
  import { useDesign } from '/@/hooks/web/useDesign';
  import { useLockPage } from '/@/hooks/web/useLockPage';

  import { useAppInject } from '/@/hooks/web/useAppInject';
  import { useGlobSetting } from '/@/hooks/setting';
  import { useAiAssistant } from '/@/views/dashboard/ai/components/float/useAiAssistant';

  export default defineComponent({
    name: 'DefaultLayout',
    components: {
      LayoutFeatures: createAsyncComponent(() => import('/@/layouts/default/feature/index.vue')),
      LayoutFooter: createAsyncComponent(() => import('/@/layouts/default/footer/index.vue')),
      // 首次打开才加载，不用 AI 助手的用户不产生开销
      AiAssistantFloat: createAsyncComponent(() => import('/@/views/dashboard/ai/components/float/AiAssistantFloat.vue')),
      // 全站悬浮入口
      AiAssistantEntry: createAsyncComponent(() => import('/@/views/dashboard/ai/components/float/AiAssistantEntry.vue')),
      LayoutHeader,
      LayoutContent,
      LayoutSideBar,
      LayoutMultipleHeader,
      Layout,
    },
    setup() {
      const { prefixCls } = useDesign('default-layout');
      const { getIsMobile } = useAppInject();
      const { getShowFullHeaderRef } = useHeaderSetting();
      const { getShowSidebar, getIsMixSidebar, getShowMenu, getMenuType } = useMenuSetting();
      const glob = useGlobSetting();
      const { isQiankunMicro } = glob;
      const { loaded: getAiAssistantLoaded } = useAiAssistant();

      // Create a lock screen monitor
      const lockEvents = useLockPage();

      const layoutBoxClass = computed(() => {
        let cls: string[] = [prefixCls];
        if (unref(getMenuType)) {
          cls.push(`${prefixCls}--menu-${unref(getMenuType)}`);
        }
        return cls;
      });

      const layoutClass = computed(() => {
        let cls: string[] = ['ant-layout'];
        if (unref(getIsMixSidebar) || unref(getShowMenu)) {
          cls.push('ant-layout-has-sider');
        }
        return cls;
      });

      const layoutMainClass = computed(() => {
        let cls: string[] = [`${prefixCls}-main`];

        // 【JEECG作为乾坤子应用】
        if (unref(isQiankunMicro)) {
          cls.push(`${prefixCls}-main--qiankun-micro`);
        }
        return cls;
      });

      return {
        getShowFullHeaderRef,
        getShowSidebar,
        getAiAssistantLoaded,
        prefixCls,
        getIsMobile,
        getIsMixSidebar,
        isQiankunMicro,
        layoutBoxClass,
        layoutClass,
        layoutMainClass,
        lockEvents
      };
    },
  });
</script>
<style lang="less">
  @prefix-cls: ~'@{namespace}-default-layout';

  .@{prefix-cls} {
    display: flex;
    width: 100%;
    min-height: 100%;
    background-color: @content-bg;
    flex-direction: column;

    &--menu {
      // 【JEECG作为乾坤子应用】
      &-mix-sidebar {

        .@{namespace}-layout-mix-sider {
          position: absolute;
          overflow: visible;

          > .@{namespace}-layout-mix-sider-menu-list {
            position: absolute;
          }
        }
      }

      // 【JEECG作为乾坤子应用】
      &-mix {
        .@{namespace}-multiple-tabs {
          margin-top: 0 !important;
        }
      }
    }

    > .ant-layout {
      min-height: 100%;
    }

    &-main {
      width: 100%;
      // 代码逻辑说明:【issues/8709】LayoutContent样式多出1px
      // margin-left: 1px;

      // 【JEECG作为乾坤子应用】根 Layout 作为 absolute 定位的参照容器
      &--qiankun-micro {
        position: relative;

        .@{namespace}-multiple-tabs {
          margin-top: 60px;
        }
      }

    }
  }
</style>
