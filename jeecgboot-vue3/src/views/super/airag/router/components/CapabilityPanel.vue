<template>
  <div class="capability-panel">
    <div class="panel-toolbar">
      <div class="filters">
        <a-radio-group v-model:value="filters.type" button-style="solid" size="small" @change="load">
          <a-radio-button value="">全部</a-radio-button>
          <a-radio-button v-for="item in types" :key="item.type" :value="item.type">
            {{ item.label }}（{{ item.count }}）
          </a-radio-button>
        </a-radio-group>
        <a-input-search v-model:value="filters.keyword" allow-clear placeholder="名称 / 说明 / 来源" style="width: 220px" @search="load" />
        <a-checkbox v-model:checked="filters.unreferenced" @change="load">仅看未接入路由</a-checkbox>
      </div>
      <a-button :loading="loading" @click="refresh">刷新能力探测</a-button>
    </div>

    <a-alert v-if="warnings.length > 0" type="warning" show-icon :message="warnings.join('；')" style="margin-bottom: 10px" />

    <a-spin :spinning="loading">
      <a-row :gutter="12">
        <a-col :xs="24" :md="12" :xl="8" v-for="item in items" :key="item.key">
          <a-card size="small" class="cap-card">
            <template #title>
              <div class="cap-card-title">
                <a-tag :color="CAPABILITY_TYPE_COLORS[item.type] || 'default'">{{ item.typeLabel || item.type }}</a-tag>
                <span class="cap-name" :title="item.name">{{ item.name }}</span>
                <a-tag v-if="item.unreferenced" color="orange">未接入</a-tag>
              </div>
            </template>
            <template #extra>
              <a-tag :color="item.status === 'enable' || item.status === 'available' ? 'green' : 'default'">{{ item.status || '-' }}</a-tag>
            </template>
            <div class="cap-desc">{{ item.description || '暂无说明' }}</div>
            <div class="cap-meta">来源：{{ item.source || '-' }}</div>
            <div v-if="item.auth" class="cap-meta">授权：{{ item.auth }}</div>
            <div class="cap-refs">
              <span class="cap-meta">被引用路由：</span>
              <template v-if="(item.referencedRoutes || []).length > 0">
                <a-tag v-for="code in item.referencedRoutes" :key="code" color="blue">{{ code }}</a-tag>
              </template>
              <span v-else class="muted">无</span>
            </div>
            <div class="cap-actions">
              <a @click="openDetail(item)">查看详情</a>
              <a-divider type="vertical" />
              <a @click="copyName(item.name)">复制名称</a>
              <a-divider type="vertical" />
              <a @click="simulate(item)">去试路由</a>
            </div>
          </a-card>
        </a-col>
      </a-row>
      <a-empty v-if="!loading && items.length === 0" description="没有符合条件的能力" />
    </a-spin>

    <a-drawer :open="detailOpen" :title="detailItem?.name || '能力详情'" width="720" @close="detailOpen = false">
      <template v-if="detailItem">
        <a-descriptions :column="1" size="small" bordered>
          <a-descriptions-item label="类型">
            <a-tag :color="CAPABILITY_TYPE_COLORS[detailItem.type] || 'default'">{{ detailItem.typeLabel || detailItem.type }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="名称">{{ detailItem.name }}</a-descriptions-item>
          <a-descriptions-item label="说明">{{ detailItem.description || '-' }}</a-descriptions-item>
          <a-descriptions-item label="来源">{{ detailItem.source || '-' }}</a-descriptions-item>
          <a-descriptions-item label="状态">{{ detailItem.status || '-' }}</a-descriptions-item>
          <a-descriptions-item label="授权条件">{{ detailItem.auth || '无' }}</a-descriptions-item>
          <a-descriptions-item label="被引用路由">
            <a-tag v-for="code in detailItem.referencedRoutes || []" :key="code" color="blue">{{ code }}</a-tag>
            <span v-if="(detailItem.referencedRoutes || []).length === 0" class="muted">未接入任何路由</span>
          </a-descriptions-item>
          <a-descriptions-item v-if="managePath(detailItem)" label="源管理页">
            <a @click="goManage(detailItem)">{{ manageLabel(detailItem) }}</a>
          </a-descriptions-item>
        </a-descriptions>

        <template v-if="detailItem.parametersSchema">
          <div class="detail-title">参数 Schema</div>
          <pre class="code-block">{{ prettyJson(parseJson(detailItem.parametersSchema).value ?? detailItem.parametersSchema) }}</pre>
        </template>

        <template v-if="detailItem.meta">
          <template v-if="detailItem.meta.pages">
            <div class="detail-title">可用页面菜单（{{ detailItem.meta.pageCount || detailItem.meta.pages.length }}）</div>
            <div class="pages-box">
              <a-tag v-for="page in detailItem.meta.pages" :key="page.url">{{ page.name }}（{{ page.url }}）</a-tag>
            </div>
          </template>
          <template v-else>
            <div class="detail-title">扩展信息</div>
            <pre class="code-block">{{ prettyJson(detailItem.meta) }}</pre>
          </template>
        </template>
      </template>
    </a-drawer>
  </div>
</template>

<script lang="ts" setup>
  import { onMounted, reactive, ref } from 'vue';
  import { useRouter } from 'vue-router';
  import { useMessage } from '@/hooks/web/useMessage';
  import { getCapabilities } from '../agentRouter.api';
  import type { CapabilityItem, CapabilityType } from '../agentRouter.api';
  import { CAPABILITY_TYPE_COLORS, parseJson, prettyJson } from '../agentRouter.data';

  const emit = defineEmits<{ (e: 'simulate', message: string): void }>();
  const { createMessage } = useMessage();
  const router = useRouter();

  function managePath(item: CapabilityItem) {
    if (item.type === 'MCP_TOOL') {
      return '/super/airag/aimcp/AiragMcpList';
    }
    if (item.type === 'WORKFLOW') {
      return '/process/list/airag';
    }
    return '';
  }
  function manageLabel(item: CapabilityItem) {
    return item.type === 'MCP_TOOL' ? '去 MCP 配置' : '去流程编排';
  }
  function goManage(item: CapabilityItem) {
    const path = managePath(item);
    if (path) {
      router.push(path);
    }
  }

  const loading = ref(false);
  const items = ref<CapabilityItem[]>([]);
  const types = ref<CapabilityType[]>([]);
  const warnings = ref<string[]>([]);
  const filters = reactive({ type: '', keyword: '', unreferenced: false });
  const detailOpen = ref(false);
  const detailItem = ref<CapabilityItem | null>(null);

  async function load(refresh = false) {
    loading.value = true;
    try {
      const res = await getCapabilities({
        type: filters.type || undefined,
        keyword: filters.keyword || undefined,
        unreferenced: filters.unreferenced || undefined,
        refresh,
      });
      items.value = res?.items || [];
      types.value = res?.types || [];
      warnings.value = res?.warnings || [];
    } catch (e: any) {
      createMessage.error(e?.message || '能力台账加载失败');
    } finally {
      loading.value = false;
    }
  }

  function refresh() {
    load(true);
  }

  function openDetail(item: CapabilityItem) {
    detailItem.value = item;
    detailOpen.value = true;
  }

  async function copyName(name: string) {
    try {
      await navigator.clipboard.writeText(name);
      createMessage.success('已复制：' + name);
    } catch (e) {
      createMessage.info(name);
    }
  }

  function simulate(item: CapabilityItem) {
    const examples = item.meta?.examples;
    const message = Array.isArray(examples) && examples.length > 0 ? String(examples[0]) : item.name;
    emit('simulate', message);
  }

  onMounted(() => load());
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
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
  }
  .cap-card {
    margin-bottom: 12px;
    height: calc(100% - 12px);
  }
  .cap-card-title {
    display: flex;
    align-items: center;
    gap: 6px;
  }
  .cap-name {
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    max-width: 200px;
  }
  .cap-desc {
    min-height: 40px;
    color: rgba(0, 0, 0, 0.65);
    margin-bottom: 8px;
  }
  .cap-meta {
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
    margin-bottom: 4px;
  }
  .cap-refs {
    margin: 6px 0;
  }
  .cap-actions {
    margin-top: 8px;
    padding-top: 8px;
    border-top: 1px solid #f0f0f0;
  }
  .muted {
    color: rgba(0, 0, 0, 0.45);
  }
  .detail-title {
    margin: 16px 0 8px;
    font-weight: 600;
  }
  .code-block {
    padding: 10px;
    background: #f7f8fa;
    border-radius: 6px;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
    max-height: 320px;
    overflow: auto;
  }
  .pages-box {
    max-height: 280px;
    overflow: auto;
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }
</style>
