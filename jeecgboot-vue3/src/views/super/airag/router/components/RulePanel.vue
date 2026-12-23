<template>
  <div class="rule-panel">
    <div class="panel-toolbar">
      <div class="filters">
        <a-select
          v-model:value="filters.routeCode"
          allow-clear
          show-search
          option-filter-prop="label"
          placeholder="所属路由"
          style="width: 200px"
          :options="routeOptions"
          @change="load"
        />
        <a-select v-model:value="filters.matchType" allow-clear placeholder="匹配类型" style="width: 140px" :options="matchTypes" @change="load" />
        <a-select v-model:value="filters.status" allow-clear placeholder="状态" style="width: 110px" :options="statusOptions" @change="load" />
        <a-input-search v-model:value="filters.keyword" allow-clear placeholder="表达式关键字" style="width: 200px" @search="load" />
      </div>
      <a-button type="primary" v-auth="'airag:router:route:edit'" @click="openModal(null)">新建规则</a-button>
    </div>

    <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" size="small" :pagination="{ pageSize: 10, showSizeChanger: true }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'matchType'">{{ MATCH_TYPE_LABELS[record.matchType] || record.matchType }}</template>
        <template v-else-if="column.key === 'status'">
          <a-tag :color="record.status === 'enable' ? 'green' : 'default'">{{ record.status === 'enable' ? '启用' : '停用' }}</a-tag>
        </template>
        <template v-else-if="column.key === 'action'">
          <a v-auth="'airag:router:route:edit'" @click="openModal(record)">编辑</a>
          <a-divider type="vertical" />
          <a-popconfirm :title="record.status === 'enable' ? '确认停用该规则？' : '确认启用该规则？'" @confirm="toggleStatus(record)">
            <a v-auth="'airag:router:route:edit'">{{ record.status === 'enable' ? '停用' : '启用' }}</a>
          </a-popconfirm>
          <a-divider type="vertical" />
          <a-popconfirm title="确认删除该规则？" @confirm="remove(record)">
            <a class="danger-link" v-auth="'airag:router:route:delete'">删除</a>
          </a-popconfirm>
        </template>
        <template v-else-if="column.key === 'updateTime'">{{ formatTime(record.updateTime) }}</template>
      </template>
    </a-table>

    <a-card size="small" title="规则试匹配（只走规则层，不调用模型、不写日志）" class="test-card">
      <div class="test-row">
        <a-input v-model:value="testMessage" placeholder="输入测试消息，例如 /sql SELECT 1 或 生成整份报告" style="max-width: 460px" @press-enter="runTest" />
        <a-input v-model:value="testPagePath" placeholder="pagePath（可选）" style="width: 240px" />
        <a-button type="primary" :loading="testing" v-auth="'airag:router:simulate'" @click="runTest">测试匹配</a-button>
      </div>
      <template v-if="testResult">
        <a-alert
          v-if="testResult.matched"
          type="success"
          show-icon
          style="margin-top: 10px"
          :message="`命中规则 ${testResult.ruleId}（优先级 ${testResult.priority}）`"
        >
          <template #description>
            <div>路由：{{ testResult.routeCode }}（{{ testResult.routeName || '-' }}），类型：{{ testResult.matchType }}</div>
            <div>表达式：{{ testResult.pattern }}</div>
            <div>抽取参数：{{ JSON.stringify(testResult.args || {}) }}</div>
          </template>
        </a-alert>
        <a-alert v-else type="info" show-icon style="margin-top: 10px" :message="testResult.message || '未命中任何启用的规则'" />
        <div class="test-hint">当前启用规则数：{{ testResult.enabledRuleCount ?? '-' }}</div>
      </template>
    </a-card>

    <RuleEditModal v-model:open="modalOpen" :rule="editingRule" :route-options="routeOptions" @saved="onSaved" />
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref } from 'vue';
  import { useMessage } from '@/hooks/web/useMessage';
  import RuleEditModal from './RuleEditModal.vue';
  import { deleteRule, getRules, testRule, updateRuleStatus } from '../agentRouter.api';
  import type { RouterMeta, RuleRow, RuleTestResult } from '../agentRouter.api';
  import { MATCH_TYPE_LABELS, formatTime } from '../agentRouter.data';

  const props = defineProps<{ meta: RouterMeta | null }>();
  const emit = defineEmits<{ (e: 'changed'): void }>();
  const { createMessage } = useMessage();

  const loading = ref(false);
  const rows = ref<RuleRow[]>([]);
  const modalOpen = ref(false);
  const editingRule = ref<RuleRow | null>(null);
  const filters = reactive({
    routeCode: undefined as string | undefined,
    matchType: undefined as string | undefined,
    status: undefined as string | undefined,
    keyword: '',
  });
  const testMessage = ref('');
  const testPagePath = ref('');
  const testing = ref(false);
  const testResult = ref<RuleTestResult | null>(null);

  const statusOptions = [
    { value: 'enable', label: '启用' },
    { value: 'disable', label: '停用' },
  ];
  const matchTypes = computed(() =>
    (props.meta?.matchTypes || []).map((item) => ({ value: item.value, label: item.label || MATCH_TYPE_LABELS[item.value] || item.value }))
  );
  const routeOptions = computed(() => (props.meta?.routes || []).map((item) => ({ value: item.code, label: `${item.code} - ${item.name || ''}` })));

  const columns = [
    { title: '优先级', dataIndex: 'priority', width: 80 },
    { title: '所属路由', dataIndex: 'routeCode', width: 160, ellipsis: true },
    { title: '匹配类型', key: 'matchType', width: 120 },
    { title: '表达式 / 协议', dataIndex: 'pattern', ellipsis: true },
    { title: '参数抽取', dataIndex: 'argExtract', ellipsis: true, width: 180 },
    { title: '上下文条件', dataIndex: 'contextCondition', ellipsis: true, width: 160 },
    { title: '状态', key: 'status', width: 80 },
    { title: '更新时间', key: 'updateTime', width: 160 },
    { title: '操作', key: 'action', width: 160 },
  ];

  async function load() {
    loading.value = true;
    try {
      rows.value =
        (await getRules({
          routeCode: filters.routeCode || undefined,
          matchType: filters.matchType || undefined,
          status: filters.status || undefined,
          keyword: filters.keyword || undefined,
        })) || [];
    } catch (e: any) {
      createMessage.error(e?.message || '规则列表加载失败');
    } finally {
      loading.value = false;
    }
  }

  function openModal(rule: RuleRow | null) {
    editingRule.value = rule;
    modalOpen.value = true;
  }

  function onSaved() {
    load();
    emit('changed');
  }

  async function toggleStatus(rule: RuleRow) {
    try {
      await updateRuleStatus(rule.id, rule.status === 'enable' ? 'disable' : 'enable');
      createMessage.success('规则状态已更新');
      onSaved();
    } catch (e: any) {
      createMessage.error(e?.message || '操作失败');
    }
  }

  async function remove(rule: RuleRow) {
    try {
      await deleteRule(rule.id);
      createMessage.success('规则已删除');
      onSaved();
    } catch (e: any) {
      createMessage.error(e?.message || '删除失败');
    }
  }

  async function runTest() {
    if (!testMessage.value.trim()) {
      createMessage.warning('请输入测试消息');
      return;
    }
    testing.value = true;
    try {
      testResult.value = await testRule({
        message: testMessage.value.trim(),
        pagePath: testPagePath.value.trim() || undefined,
      });
    } catch (e: any) {
      createMessage.error(e?.message || '测试失败');
    } finally {
      testing.value = false;
    }
  }

  onMounted(load);
  defineExpose({ reload: load });
</script>

<style lang="less" scoped>
  .panel-toolbar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    margin-bottom: 12px;
  }
  .filters {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
  }
  .test-card {
    margin-top: 12px;
  }
  .test-row {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
  }
  .test-hint {
    margin-top: 6px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .danger-link {
    color: #ff4d4f;
  }
</style>
