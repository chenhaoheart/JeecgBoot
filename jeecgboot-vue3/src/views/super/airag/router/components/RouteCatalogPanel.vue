<template>
  <div class="route-catalog">
    <div class="panel-toolbar">
      <div class="filters">
        <a-input-search v-model:value="filters.keyword" allow-clear placeholder="编码 / 名称 / 描述" style="width: 240px" @search="load" />
        <a-select v-model:value="filters.targetType" allow-clear placeholder="目标类型" style="width: 140px" :options="targetTypeOptions" @change="load" />
        <a-select v-model:value="filters.status" allow-clear placeholder="状态" style="width: 110px" :options="statusOptions" @change="load" />
        <a-button @click="resetFilters">重置</a-button>
      </div>
      <div>
        <a-button type="primary" v-auth="'airag:router:route:edit'" @click="openDrawer(null)">新建路由</a-button>
      </div>
    </div>

    <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" size="small" :pagination="{ pageSize: 10, showSizeChanger: true }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'code'">
          <a @click="openDrawer(record)">{{ record.code }}</a>
        </template>
        <template v-else-if="column.key === 'target'">
          <a-tag :color="TARGET_TYPE_COLORS[record.targetType] || 'default'">{{ TARGET_TYPE_LABELS[record.targetType] || record.targetType }}</a-tag>
          <span class="target-id">{{ record.targetId }}</span>
        </template>
        <template v-else-if="column.key === 'permission'">
          <span v-if="record.requiredPermission">{{ record.requiredPermission }}</span>
          <span v-else class="muted">公开</span>
        </template>
        <template v-else-if="column.key === 'status'">
          <a-tag :color="record.status === 'enable' ? 'green' : 'default'">{{ record.status === 'enable' ? '启用' : '停用' }}</a-tag>
        </template>
        <template v-else-if="column.key === 'health'">
          <a-tag :color="HEALTH_LEVEL_COLORS[record.healthLevel] || 'green'">
            {{ record.healthLevel === 'OK' ? '正常' : `${record.healthCount || 0} 项` }}
          </a-tag>
        </template>
        <template v-else-if="column.key === 'action'">
          <a @click="openDrawer(record)">编辑</a>
          <a-divider type="vertical" />
          <a v-auth="'airag:router:route:edit'" @click="openCopyDrawer(record)">复制</a>
          <a-divider type="vertical" />
          <a @click="simulate(record)">试路由</a>
          <a-divider type="vertical" />
          <a-popconfirm :title="record.status === 'enable' ? '确认停用该路由？' : '确认启用该路由？'" @confirm="toggleStatus(record)">
            <a v-auth="'airag:router:route:edit'">{{ record.status === 'enable' ? '停用' : '启用' }}</a>
          </a-popconfirm>
          <a-divider type="vertical" />
          <a-popconfirm
            :title="`确认删除路由「${record.code}」？将级联删除其规则与示例向量，已关联的 ${record.guideCount || 0} 个导航项不会自动删除`"
            @confirm="remove(record)"
          >
            <a class="danger-link" v-auth="'airag:router:route:delete'">删除</a>
          </a-popconfirm>
        </template>
      </template>
    </a-table>

    <RouteEditDrawer
      v-model:open="drawerOpen"
      :route-id="currentId"
      :copy-from-id="copySourceId"
      :meta="meta"
      @saved="onSaved"
    />
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { useMessage } from '@/hooks/web/useMessage';
  import RouteEditDrawer from './RouteEditDrawer.vue';
  import { deleteRoute, getRoutes, updateRouteStatus } from '../agentRouter.api';
  import type { RouteRow, RouterMeta } from '../agentRouter.api';
  import { HEALTH_LEVEL_COLORS, TARGET_TYPE_COLORS, TARGET_TYPE_LABELS, formatTime } from '../agentRouter.data';

  const props = defineProps<{ meta: RouterMeta | null; focusRouteCode?: string | null }>();
  const emit = defineEmits<{ (e: 'changed'): void; (e: 'simulate', message: string): void; (e: 'focus-consumed'): void }>();
  const { createMessage } = useMessage();

  const loading = ref(false);
  const rows = ref<RouteRow[]>([]);
  const drawerOpen = ref(false);
  const currentId = ref<string | null>(null);
  const copySourceId = ref<string | null>(null);
  const filters = reactive({ keyword: '', targetType: undefined as string | undefined, status: undefined as string | undefined });

  const targetTypeOptions = computed(() =>
    (props.meta?.targetTypes || []).map((item) => ({ value: item.value, label: item.label || TARGET_TYPE_LABELS[item.value] || item.value }))
  );
  const statusOptions = [
    { value: 'enable', label: '启用' },
    { value: 'disable', label: '停用' },
  ];
  const columns = [
    { title: '路由编码', key: 'code', width: 180 },
    { title: '名称', dataIndex: 'name', width: 150, ellipsis: true },
    { title: '目标', key: 'target', width: 200, ellipsis: true },
    { title: '权限', key: 'permission', width: 170, ellipsis: true },
    { title: '示例', dataIndex: 'exampleCount', width: 60 },
    { title: '规则', dataIndex: 'ruleCount', width: 60 },
    { title: '状态', key: 'status', width: 80 },
    { title: '健康', key: 'health', width: 80 },
    { title: '更新时间', dataIndex: 'updateTime', width: 160, customRender: ({ text }: any) => formatTime(text) },
    { title: '操作', key: 'action', width: 220 },
  ];

  async function load() {
    loading.value = true;
    try {
      rows.value =
        (await getRoutes({
          keyword: filters.keyword || undefined,
          targetType: filters.targetType || undefined,
          status: filters.status || undefined,
        })) || [];
      await consumeFocus();
    } catch (e: any) {
      createMessage.error(e?.message || '路由列表加载失败');
    } finally {
      loading.value = false;
    }
  }

  async function consumeFocus() {
    if (!props.focusRouteCode) {
      return;
    }
    const target = rows.value.find((item) => item.code === props.focusRouteCode);
    if (target) {
      copySourceId.value = null;
      currentId.value = target.id;
      drawerOpen.value = true;
      emit('focus-consumed');
    }
  }

  function resetFilters() {
    filters.keyword = '';
    filters.targetType = undefined;
    filters.status = undefined;
    load();
  }

  function openDrawer(record: RouteRow | null) {
    copySourceId.value = null;
    currentId.value = record?.id || null;
    drawerOpen.value = true;
  }

  function openCopyDrawer(record: RouteRow) {
    currentId.value = null;
    copySourceId.value = record.id;
    drawerOpen.value = true;
  }

  function onSaved() {
    load();
    emit('changed');
  }

  async function toggleStatus(record: RouteRow) {
    try {
      await updateRouteStatus(record.id, record.status === 'enable' ? 'disable' : 'enable');
      createMessage.success('路由状态已更新，下一次路由立即生效');
      load();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '操作失败');
    }
  }

  async function remove(record: RouteRow) {
    try {
      const res = await deleteRoute(record.id);
      const extra = res?.deletedRules ? `，已级联删除 ${res.deletedRules} 条规则` : '';
      createMessage.success(`路由已删除${extra}`);
      load();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '删除失败');
    }
  }

  function simulate(record: RouteRow) {
    emit('simulate', record.name || record.code);
  }

  watch(() => props.focusRouteCode, consumeFocus);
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
  .target-id {
    color: rgba(0, 0, 0, 0.65);
  }
  .muted {
    color: rgba(0, 0, 0, 0.45);
  }
  .danger-link {
    color: #ff4d4f;
  }
</style>
