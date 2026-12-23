<template>
  <PageWrapper contentFullHeight>
    <div class="route-workbench">
      <div class="workbench-header">
        <div class="title-area">
          <div class="title">智能体路由</div>
          <div class="status-bar">
            <a-tag :color="overview?.runtime?.enabled ? 'green' : 'default'">
              yml 路由总开关：{{ overview?.runtime?.enabled ? '开' : '关' }}
            </a-tag>
            <a-tag :color="overview?.generalAgentRouterEnabled ? 'green' : 'default'">
              通用智能体路由（103）：{{ overview?.generalAgentRouterEnabled ? '开' : '关' }}
            </a-tag>
            <a-tag>决策模型：{{ overview?.runtime?.decisionModelId || '平台默认' }}</a-tag>
            <a-tag>LLM 模型：{{ overview?.runtime?.llmModelId || '平台默认' }}</a-tag>
            <a-tag>Embedding：{{ overview?.runtime?.embeddingModelId || '平台默认' }}</a-tag>
          </div>
        </div>
        <div class="header-actions">
          <a-button :loading="overviewLoading" @click="refreshAll">刷新</a-button>
          <a-button type="primary" @click="goSimulate()">去试路由</a-button>
        </div>
      </div>

      <div class="workbench-body">
        <div class="side-nav">
          <div
            v-for="item in navItems"
            :key="item.key"
            class="nav-item"
            :class="{ active: activePanel === item.key }"
            @click="activePanel = item.key"
          >
            <Icon :icon="item.icon" size="16" />
            <span>{{ item.label }}</span>
          </div>
          <a-divider style="margin: 12px 0" />
          <div class="nav-tip">提示词、MCP、流程分别跳转对应管理页维护</div>
        </div>

        <div class="panel-content">
          <OverviewPanel
            v-if="activePanel === 'overview'"
            :overview="overview"
            :loading="overviewLoading"
            @refresh="reloadOverview"
            @go="goPanel"
            @route-detail="openRouteDetail"
          />
          <RouteCatalogPanel
            v-else-if="activePanel === 'routes'"
            :meta="meta"
            :focus-route-code="focusRouteCode"
            @changed="refreshAll"
            @simulate="goSimulate"
            @focus-consumed="focusRouteCode = null"
          />
          <RulePanel v-else-if="activePanel === 'rules'" :meta="meta" @changed="refreshAll" />
          <CapabilityPanel v-else-if="activePanel === 'capabilities'" @simulate="goSimulate" />
          <SettingsPanel v-else-if="activePanel === 'settings'" :meta="meta" :overview="overview" @changed="refreshAll" />
          <SimulatorPanel v-else-if="activePanel === 'simulator'" :prefill="simulatorSeed" />
        </div>
      </div>
    </div>
  </PageWrapper>
</template>

<script lang="ts" setup>
  import { onMounted, ref } from 'vue';
  import { PageWrapper } from '/@/components/Page';
  import { useMessage } from '@/hooks/web/useMessage';
  import OverviewPanel from './components/OverviewPanel.vue';
  import RouteCatalogPanel from './components/RouteCatalogPanel.vue';
  import RulePanel from './components/RulePanel.vue';
  import CapabilityPanel from './components/CapabilityPanel.vue';
  import SettingsPanel from './components/SettingsPanel.vue';
  import SimulatorPanel from './components/SimulatorPanel.vue';
  import { getRouterMeta, getRouterOverview } from './agentRouter.api';
  import type { RouterMeta, RouterOverview } from './agentRouter.api';

  defineOptions({ name: 'super-airag-router-AgentRouteWorkbench' });

  const { createMessage } = useMessage();
  const activePanel = ref('overview');
  const overview = ref<RouterOverview | null>(null);
  const overviewLoading = ref(false);
  const meta = ref<RouterMeta | null>(null);
  const focusRouteCode = ref<string | null>(null);
  const simulatorSeed = ref<{ message?: string } | null>(null);

  const navItems = [
    { key: 'overview', label: '总览', icon: 'ant-design:dashboard-outlined' },
    { key: 'routes', label: '路由目录', icon: 'ant-design:branches-outlined' },
    { key: 'rules', label: '规则管理', icon: 'ant-design:control-outlined' },
    { key: 'capabilities', label: '能力台账', icon: 'ant-design:appstore-outlined' },
    { key: 'settings', label: '全局配置', icon: 'ant-design:setting-outlined' },
    { key: 'simulator', label: '试路由', icon: 'ant-design:play-circle-outlined' },
  ];

  async function loadOverview() {
    overviewLoading.value = true;
    try {
      overview.value = await getRouterOverview();
    } catch (e: any) {
      createMessage.error(e?.message || '总览加载失败');
    } finally {
      overviewLoading.value = false;
    }
  }

  async function loadMeta() {
    try {
      meta.value = await getRouterMeta();
    } catch (e: any) {
      createMessage.error(e?.message || '表单元数据加载失败');
    }
  }

  async function reloadOverview() {
    await Promise.all([loadOverview(), loadMeta()]);
  }

  async function refreshAll() {
    await Promise.all([loadOverview(), loadMeta()]);
  }

  function goPanel(panel: string) {
    activePanel.value = panel;
  }

  function openRouteDetail(routeCode: string) {
    focusRouteCode.value = routeCode;
    activePanel.value = 'routes';
  }

  function goSimulate(message?: string) {
    simulatorSeed.value = message ? { message } : { message: simulatorSeed.value?.message };
    activePanel.value = 'simulator';
  }

  onMounted(reloadOverview);
</script>

<style lang="less" scoped>
  .route-workbench {
    display: flex;
    flex-direction: column;
    height: 100%;
    background: #f5f6f8;
  }
  .workbench-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    flex-wrap: wrap;
    gap: 12px;
    padding: 12px 16px;
    background: #fff;
    border-bottom: 1px solid #f0f0f0;
  }
  .title {
    font-size: 18px;
    font-weight: 600;
    margin-bottom: 6px;
  }
  .status-bar {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }
  .header-actions {
    display: flex;
    gap: 8px;
  }
  .workbench-body {
    display: flex;
    flex: 1;
    min-height: 0;
  }
  .side-nav {
    width: 160px;
    flex-shrink: 0;
    padding: 12px 8px;
    background: #fff;
    border-right: 1px solid #f0f0f0;
  }
  .nav-item {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 9px 12px;
    margin-bottom: 4px;
    border-radius: 6px;
    cursor: pointer;
    color: rgba(0, 0, 0, 0.75);
    transition: all 0.2s;
  }
  .nav-item:hover {
    background: #f5f6f8;
  }
  .nav-item.active {
    background: #e6f4ff;
    color: #1677ff;
    font-weight: 500;
  }
  .nav-tip {
    padding: 0 12px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.35);
    line-height: 1.6;
  }
  .panel-content {
    flex: 1;
    min-width: 0;
    padding: 12px;
    overflow: auto;
  }
</style>
