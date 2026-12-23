<template>
  <div class="overview-panel">
    <a-spin :spinning="!!loading">
      <template v-if="overview">
        <a-row :gutter="12" class="stat-row">
          <a-col :xs="12" :sm="8" :md="6" :xl="4" v-for="card in statCards" :key="card.key">
            <a-card size="small" hoverable class="stat-card" @click="card.panel && emit('go', card.panel)">
              <div class="stat-label">{{ card.label }}</div>
              <div class="stat-value">{{ card.value }}</div>
              <div v-if="card.hint" class="stat-hint">{{ card.hint }}</div>
            </a-card>
          </a-col>
        </a-row>

        <a-row :gutter="12">
          <a-col :xs="24" :lg="12">
            <a-card size="small" title="能力类型分布">
              <template #extra>
                <a-button type="link" size="small" @click="emit('go', 'capabilities')">查看能力台账</a-button>
              </template>
              <div v-for="item in overview.capabilityTypes || []" :key="item.type" class="cap-row">
                <a-tag :color="CAPABILITY_TYPE_COLORS[item.type] || 'default'">{{ item.label }}</a-tag>
                <a-progress
                  :percent="capabilityPercent(item.count)"
                  :show-info="false"
                  size="small"
                  class="cap-progress"
                />
                <span class="cap-count">{{ item.count }}</span>
              </div>
            </a-card>
          </a-col>
          <a-col :xs="24" :lg="12">
            <a-card size="small" title="运行状态（只读）">
              <template #extra>
                <a-button type="link" size="small" @click="emit('go', 'settings')">全局配置</a-button>
              </template>
              <a-descriptions :column="2" size="small" bordered>
                <a-descriptions-item label="路由总开关（yml）">
                  <a-tag :color="overview.runtime?.enabled ? 'green' : 'default'">
                    {{ overview.runtime?.enabled ? '已开启' : '已关闭' }}
                  </a-tag>
                </a-descriptions-item>
                <a-descriptions-item label="通用智能体路由（103）">
                  <a-tag :color="overview.generalAgentRouterEnabled ? 'green' : 'default'">
                    {{ overview.generalAgentRouterEnabled ? '已开启' : '未开启' }}
                  </a-tag>
                </a-descriptions-item>
                <a-descriptions-item label="决策模型">{{ overview.runtime?.decisionModelId || '平台默认 LLM' }}</a-descriptions-item>
                <a-descriptions-item label="LLM 路由模型">{{ overview.runtime?.llmModelId || '平台默认 LLM' }}</a-descriptions-item>
                <a-descriptions-item label="Embedding 模型">{{ overview.runtime?.embeddingModelId || '平台默认 EMBED' }}</a-descriptions-item>
                <a-descriptions-item label="缓存 TTL">
                  {{ overview.runtime?.embeddingCacheTtlSeconds ?? '-' }} 秒
                </a-descriptions-item>
                <a-descriptions-item label="决策提示词 id">{{ overview.runtime?.decisionPromptId || '-' }}</a-descriptions-item>
                <a-descriptions-item label="LLM 路由提示词 id">{{ overview.runtime?.llmPromptId || '-' }}</a-descriptions-item>
              </a-descriptions>
              <div class="runtime-tip">以上 yml 运行参数需修改 application-dev.yml 并重启后端；提示词在「AI应用管理」维护。</div>
            </a-card>
          </a-col>
        </a-row>

        <a-card size="small" class="section-card">
          <template #title>
            <span>健康检查</span>
            <a-tag color="red" style="margin-left: 8px">错误 {{ overview.stats?.healthError || 0 }}</a-tag>
            <a-tag color="orange">警告 {{ overview.stats?.healthWarn || 0 }}</a-tag>
            <a-tag color="blue">提示 {{ overview.stats?.healthInfo || 0 }}</a-tag>
          </template>
          <template #extra>
            <a-button size="small" @click="emit('refresh')">刷新</a-button>
          </template>
          <a-table
            :columns="healthColumns"
            :data-source="overview.healthIssues || []"
            :pagination="{ pageSize: 6, hideOnSinglePage: true }"
            :row-key="issueRowKey"
            size="small"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'severity'">
                <a-tag :color="SEVERITY_COLORS[record.severity]">{{ SEVERITY_LABELS[record.severity] || record.severity }}</a-tag>
              </template>
              <template v-else-if="column.key === 'message'">
                <div>{{ record.message }}</div>
                <div v-if="record.suggestion" class="issue-suggestion">{{ record.suggestion }}</div>
              </template>
              <template v-else-if="column.key === 'routeCode'">
                <a v-if="record.routeCode" @click="goRoute(record.routeCode)">{{ record.routeCode }}</a>
                <span v-else>-</span>
              </template>
            </template>
          </a-table>
        </a-card>

        <a-card size="small" class="section-card" title="路由-能力映射总表">
          <template #extra>
            <a-button type="link" size="small" @click="emit('go', 'routes')">路由目录</a-button>
          </template>
          <a-table :columns="routeColumns" :data-source="overview.routeMapping || []" row-key="code" size="small" :pagination="{ pageSize: 8, hideOnSinglePage: true }">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'targetType'">
                <a-tag :color="TARGET_TYPE_COLORS[record.targetType] || 'default'">
                  {{ TARGET_TYPE_LABELS[record.targetType] || record.targetType }}
                </a-tag>
                <span>{{ record.targetId }}</span>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="record.status === 'enable' ? 'green' : 'default'">{{ record.status === 'enable' ? '启用' : '停用' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'health'">
                <a-tag :color="HEALTH_LEVEL_COLORS[record.healthLevel] || 'green'">
                  {{ record.healthLevel === 'OK' ? '正常' : `${record.healthCount || 0} 项` }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'code'">
                <a @click="goRoute(record.code)">{{ record.code }}</a>
              </template>
            </template>
          </a-table>
        </a-card>

        <a-card size="small" class="section-card" title="提示词记录（在 AI 应用管理维护）">
          <template #extra>
            <a-button type="link" size="small" @click="goAiApp">去 AI 应用管理</a-button>
          </template>
          <a-table :columns="promptColumns" :data-source="overview.promptRecords || []" row-key="id" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'name'">
                <a @click="goAiApp">{{ record.name }}</a>
                <div class="prompt-desc">{{ record.descr }}</div>
              </template>
              <template v-else-if="column.key === 'updateTime'">{{ formatTime(record.updateTime) }}</template>
            </template>
          </a-table>
        </a-card>
      </template>
      <a-empty v-else description="暂无数据" />
    </a-spin>
  </div>
</template>

<script lang="ts" setup>
  import { computed } from 'vue';
  import { useRouter } from 'vue-router';
  import type { RouterOverview } from '../agentRouter.api';
  import {
    CAPABILITY_TYPE_COLORS,
    HEALTH_LEVEL_COLORS,
    SEVERITY_COLORS,
    SEVERITY_LABELS,
    TARGET_TYPE_COLORS,
    TARGET_TYPE_LABELS,
    formatTime,
  } from '../agentRouter.data';

  const props = defineProps<{ overview: RouterOverview | null; loading?: boolean }>();
  const emit = defineEmits<{
    (e: 'refresh'): void;
    (e: 'go', panel: string): void;
    (e: 'route-detail', routeCode: string): void;
  }>();
  const router = useRouter();

  const stats = computed(() => props.overview?.stats || {});
  const statCards = computed(() => [
    { key: 'routeTotal', label: '路由总数', value: stats.value.routeTotal ?? 0, hint: `启用 ${stats.value.routeEnabled ?? 0}`, panel: 'routes' },
    { key: 'ruleTotal', label: '规则总数', value: stats.value.ruleTotal ?? 0, hint: `启用 ${stats.value.ruleEnabled ?? 0}`, panel: 'rules' },
    { key: 'capabilityTotal', label: '能力总数', value: stats.value.capabilityTotal ?? 0, hint: `未接入 ${stats.value.capabilityUnreferenced ?? 0}`, panel: 'capabilities' },
    { key: 'exampleTotal', label: '示例问法', value: stats.value.exampleTotal ?? 0, hint: '语义层向量来源', panel: 'routes' },
    { key: 'guideTotal', label: '导航项', value: stats.value.guideTotal ?? 0, hint: `启用 ${stats.value.guideEnabled ?? 0}`, panel: 'settings' },
    { key: 'healthError', label: '健康问题', value: (stats.value.healthError ?? 0) + (stats.value.healthWarn ?? 0), hint: `错误 ${stats.value.healthError ?? 0} / 警告 ${stats.value.healthWarn ?? 0}`, panel: 'overview' },
  ]);

  const maxCapabilityCount = computed(() => {
    let max = 0;
    for (const item of props.overview?.capabilityTypes || []) {
      max = Math.max(max, item.count || 0);
    }
    return max || 1;
  });
  function capabilityPercent(count: number) {
    return Math.round(((count || 0) / maxCapabilityCount.value) * 100);
  }

  const healthColumns = [
    { title: '级别', key: 'severity', width: 80 },
    { title: '检查项', dataIndex: 'title', width: 160, ellipsis: true },
    { title: '说明', key: 'message' },
    { title: '路由', key: 'routeCode', width: 160, ellipsis: true },
  ];
  const routeColumns = [
    { title: '路由编码', key: 'code', width: 170 },
    { title: '名称', dataIndex: 'name', width: 140, ellipsis: true },
    { title: '目标', key: 'targetType' },
    { title: '权限', dataIndex: 'requiredPermission', width: 180, ellipsis: true },
    { title: '示例', dataIndex: 'exampleCount', width: 60 },
    { title: '规则', dataIndex: 'ruleCount', width: 60 },
    { title: '状态', key: 'status', width: 80 },
    { title: '健康', key: 'health', width: 80 },
  ];
  const promptColumns = [
    { title: '提示词记录', key: 'name' },
    { title: 'ID', dataIndex: 'id', width: 200 },
    { title: '更新时间', key: 'updateTime', width: 170 },
  ];

  function issueRowKey(record: any) {
    return `${record.code}-${record.routeCode || ''}-${record.message}`;
  }

  function goRoute(routeCode: string) {
    emit('route-detail', routeCode);
  }
  function goAiApp() {
    router.push('/super/airag/aiapp/AiAppList');
  }
</script>

<style lang="less" scoped>
  .stat-row {
    margin-bottom: 12px;
  }
  .stat-card {
    cursor: pointer;
    margin-bottom: 12px;
  }
  .stat-label {
    color: rgba(0, 0, 0, 0.45);
    font-size: 12px;
  }
  .stat-value {
    font-size: 24px;
    font-weight: 600;
    line-height: 32px;
  }
  .stat-hint {
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .cap-row {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 8px;
  }
  .cap-progress {
    flex: 1;
    margin: 0;
  }
  .cap-count {
    width: 32px;
    text-align: right;
  }
  .runtime-tip {
    margin-top: 8px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .section-card {
    margin-top: 12px;
  }
  .issue-suggestion {
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .prompt-desc {
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
</style>
