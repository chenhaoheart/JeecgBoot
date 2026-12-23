<template>
  <div class="settings-panel">
    <a-spin :spinning="loading">
      <a-alert
        type="info"
        show-icon
        message="全局配置修改保存后下一句对话立即生效；提示词仍在「AI应用管理」维护，本页只读展示；yml 运行参数需修改配置并重启后端。"
        style="margin-bottom: 12px"
      />

      <a-card v-for="group in groups" :key="group.key" size="small" class="config-card" :title="group.title">
        <template #extra>
          <a-button type="primary" size="small" :loading="savingGroup === group.key" v-auth="'airag:router:config:edit'" @click="saveGroup(group)">
            保存{{ group.title }}
          </a-button>
        </template>
        <a-row :gutter="16">
          <a-col :xs="24" :md="12" v-for="item in group.items" :key="item.configKey">
            <div class="config-item">
              <div class="config-label">
                <span>{{ item.label }}</span>
                <span class="config-key">{{ item.configKey }}</span>
              </div>
              <template v-if="item.type === 'boolean'">
                <a-switch
                  :checked="formValues[item.configKey] === true"
                  checked-children="true"
                  un-checked-children="false"
                  @change="setBooleanValue(item.configKey, $event)"
                />
              </template>
              <template v-else-if="item.type === 'number' || item.type === 'int'">
                <a-input-number
                  v-model:value="formValues[item.configKey]"
                  :min="item.min ?? undefined"
                  :max="item.max ?? undefined"
                  :step="item.type === 'number' ? 0.01 : 1"
                  :precision="item.type === 'number' ? 4 : 0"
                  style="width: 200px"
                />
              </template>
              <template v-else-if="item.type === 'enum'">
                <a-select v-model:value="formValues[item.configKey]" :options="(item.options || []).map((o) => ({ value: o, label: o }))" style="width: 200px" />
              </template>
              <template v-else-if="item.type === 'jsonArray'">
                <div class="array-box">
                  <a-tag
                    v-for="(row, idx) in formValues[item.configKey] || []"
                    :key="idx + '-' + row"
                    closable
                    @close="removeArrayItem(item.configKey, idx)"
                  >
                    {{ row }}
                  </a-tag>
                  <a-input
                    v-model:value="arrayInputs[item.configKey]"
                    size="small"
                    style="width: 220px"
                    placeholder="输入一条提示后回车"
                    @press-enter="addArrayItem(item.configKey)"
                  />
                  <a-button size="small" @click="addArrayItem(item.configKey)">添加</a-button>
                </div>
              </template>
              <template v-else-if="item.type === 'text'">
                <a-textarea v-model:value="formValues[item.configKey]" :rows="2" />
              </template>
              <template v-else>
                <a-input v-model:value="formValues[item.configKey]" />
              </template>
              <div class="config-desc">{{ item.description }}</div>
            </div>
          </a-col>
        </a-row>
      </a-card>

      <a-card size="small" class="config-card" title="新建对话导航配置（ai_agent_guide_item）">
        <template #extra>
          <a-button type="primary" size="small" v-auth="'airag:router:route:edit'" @click="openGuideModal(null)">新增导航项</a-button>
        </template>
        <a-table :columns="guideColumns" :data-source="guideItems" row-key="id" size="small" :pagination="{ pageSize: 8, hideOnSinglePage: true }">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'group'">{{ record.groupTitle }}（{{ record.groupCode }}）</template>
            <template v-else-if="column.key === 'routeCode'">
              <a-tag v-if="record.routeCode" color="blue">{{ record.routeCode }}</a-tag>
              <span v-else class="muted">自然语言</span>
            </template>
            <template v-else-if="column.key === 'status'">
              <a-tag :color="record.status === 'enable' ? 'green' : 'default'">{{ record.status === 'enable' ? '启用' : '停用' }}</a-tag>
            </template>
            <template v-else-if="column.key === 'action'">
              <a v-auth="'airag:router:route:edit'" @click="openGuideModal(record)">编辑</a>
              <a-divider type="vertical" />
              <a-popconfirm :title="record.status === 'enable' ? '确认停用该导航项？' : '确认启用该导航项？'" @confirm="toggleGuide(record)">
                <a v-auth="'airag:router:route:edit'">{{ record.status === 'enable' ? '停用' : '启用' }}</a>
              </a-popconfirm>
              <a-divider type="vertical" />
              <a-popconfirm title="确认删除该导航项？" @confirm="removeGuide(record)">
                <a class="danger-link" v-auth="'airag:router:route:delete'">删除</a>
              </a-popconfirm>
            </template>
          </template>
        </a-table>
      </a-card>

      <a-card size="small" class="config-card" title="提示词记录（只读）">
        <template #extra>
          <a-button type="link" size="small" @click="goAiApp">去 AI 应用管理编辑</a-button>
        </template>
        <a-table :columns="promptColumns" :data-source="overview?.promptRecords || []" row-key="id" size="small" :pagination="false">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'name'">
              <div>{{ record.name }}</div>
              <div class="prompt-desc">{{ record.descr }}</div>
            </template>
            <template v-else-if="column.key === 'updateTime'">{{ formatTime(record.updateTime) }}</template>
          </template>
        </a-table>
      </a-card>
    </a-spin>

    <a-modal
      v-model:open="guideModalOpen"
      :title="guideForm.id ? '编辑导航项' : '新增导航项'"
      width="760px"
      :confirm-loading="guideSaving"
      destroy-on-close
      @ok="saveGuide"
    >
      <a-form layout="vertical" :model="guideForm">
        <a-row :gutter="12">
          <a-col :span="8">
            <a-form-item label="分组编码" required>
              <a-input v-model:value="guideForm.groupCode" placeholder="如 navigate / data / report" />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="分组标题" required>
              <a-input v-model:value="guideForm.groupTitle" placeholder="如 调查数据查询" />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="分组图标（Iconify）">
              <a-input v-model:value="guideForm.groupIcon" placeholder="如 ant-design:compass-outlined" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="分组说明">
              <a-input v-model:value="guideForm.groupDesc" />
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="分组排序">
              <a-input-number v-model:value="guideForm.groupSort" style="width: 100%" :min="0" />
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="组内排序">
              <a-input-number v-model:value="guideForm.sortNo" style="width: 100%" :min="0" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="命令标题" required>
              <a-input v-model:value="guideForm.title" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="命令说明">
              <a-input v-model:value="guideForm.description" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="点击后发送文本 prompt" required>
          <a-textarea v-model:value="guideForm.prompt" :rows="2" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="关联路由 route_code（可选）">
              <a-select
                v-model:value="guideForm.routeCode"
                allow-clear
                show-search
                option-filter-prop="label"
                placeholder="留空表示仅发送自然语言"
                :options="routeOptions"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="补充权限 required_permission（可选）">
              <a-input v-model:value="guideForm.requiredPermission" placeholder="留空继承路由权限" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="结构化参数 route_args（可选）">
          <JsonField v-model:value="guideForm.routeArgs" :rows="4" placeholder='例如 {"action":"list"}' />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="8">
            <a-form-item label="图标（Iconify）">
              <a-input v-model:value="guideForm.icon" />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="状态">
              <a-switch v-model:checked="guideForm.enable" checked-children="启用" un-checked-children="停用" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref } from 'vue';
  import { useRouter } from 'vue-router';
  import { useMessage } from '@/hooks/web/useMessage';
  import JsonField from './JsonField.vue';
  import {
    deleteGuideItem,
    getConfigs,
    getGuideItems,
    saveConfigs,
    saveGuideItem,
    updateGuideItemStatus,
  } from '../agentRouter.api';
  import type { ConfigGroup, ConfigItem, GuideItem, RouterMeta, RouterOverview } from '../agentRouter.api';
  import { formatTime, safeParseArray } from '../agentRouter.data';

  const props = defineProps<{ meta: RouterMeta | null; overview: RouterOverview | null }>();
  const emit = defineEmits<{ (e: 'changed'): void }>();
  const { createMessage } = useMessage();
  const router = useRouter();

  const loading = ref(false);
  const groups = ref<ConfigGroup[]>([]);
  const formValues = reactive<Record<string, any>>({});
  const arrayInputs = reactive<Record<string, string>>({});
  const savingGroup = ref('');

  const guideItems = ref<GuideItem[]>([]);
  const guideModalOpen = ref(false);
  const guideSaving = ref(false);
  const guideForm = reactive({
    id: '',
    groupCode: '',
    groupTitle: '',
    groupDesc: '',
    groupIcon: '',
    groupSort: 10,
    title: '',
    description: '',
    icon: '',
    prompt: '',
    routeCode: undefined as string | undefined,
    routeArgs: '',
    requiredPermission: '',
    sortNo: 10,
    enable: true,
  });

  const guideColumns = [
    { title: '分组', key: 'group', width: 180, ellipsis: true },
    { title: '命令标题', dataIndex: 'title', width: 150, ellipsis: true },
    { title: '发送文本', dataIndex: 'prompt', ellipsis: true },
    { title: '关联路由', key: 'routeCode', width: 160 },
    { title: '排序', dataIndex: 'sortNo', width: 70 },
    { title: '状态', key: 'status', width: 80 },
    { title: '操作', key: 'action', width: 170 },
  ];
  const promptColumns = [
    { title: '提示词', key: 'name' },
    { title: 'ID', dataIndex: 'id', width: 200 },
    { title: '更新时间', key: 'updateTime', width: 170 },
  ];
  const routeOptions = computed(() =>
    (props.meta?.routes || []).map((item) => ({
      value: item.code,
      label: `${item.code} - ${item.name || ''}${item.status === 'disable' ? '（停用）' : ''}`,
    }))
  );

  function initValue(item: ConfigItem) {
    const raw = item.configValue ?? '';
    if (item.type === 'boolean') {
      return raw.trim().toLowerCase() === 'true';
    }
    if (item.type === 'number' || item.type === 'int') {
      if (raw.trim() === '') {
        return null;
      }
      const n = Number(raw);
      return Number.isNaN(n) ? null : n;
    }
    if (item.type === 'jsonArray') {
      return safeParseArray(raw).map((v) => String(v));
    }
    return raw;
  }

  async function loadConfigs() {
    const res = await getConfigs();
    groups.value = res?.groups || [];
    for (const key of Object.keys(formValues)) {
      delete formValues[key];
    }
    for (const group of groups.value) {
      for (const item of group.items || []) {
        formValues[item.configKey] = initValue(item);
      }
    }
  }

  async function loadGuides() {
    guideItems.value = (await getGuideItems()) || [];
  }

  async function load() {
    loading.value = true;
    try {
      await Promise.all([loadConfigs(), loadGuides()]);
    } catch (e: any) {
      createMessage.error(e?.message || '配置加载失败');
    } finally {
      loading.value = false;
    }
  }

  function setBooleanValue(key: string, checked: any) {
    formValues[key] = !!checked;
  }

  function addArrayItem(key: string) {
    const value = (arrayInputs[key] || '').trim();
    if (!value) {
      return;
    }
    const list: string[] = Array.isArray(formValues[key]) ? formValues[key] : [];
    if (!list.includes(value)) {
      list.push(value);
    }
    formValues[key] = list;
    arrayInputs[key] = '';
  }
  function removeArrayItem(key: string, index: number) {
    const list: string[] = Array.isArray(formValues[key]) ? [...formValues[key]] : [];
    list.splice(index, 1);
    formValues[key] = list;
  }

  function serialize(item: ConfigItem) {
    const value = formValues[item.configKey];
    if (item.type === 'boolean') {
      return value ? 'true' : 'false';
    }
    if (item.type === 'jsonArray') {
      return JSON.stringify(Array.isArray(value) ? value : []);
    }
    if (value === null || value === undefined) {
      return '';
    }
    return String(value);
  }

  async function saveGroup(group: ConfigGroup) {
    const values: Record<string, string> = {};
    for (const item of group.items || []) {
      const serialized = serialize(item);
      if (serialized !== (item.configValue ?? '')) {
        values[item.configKey] = serialized;
      }
    }
    if (Object.keys(values).length === 0) {
      createMessage.info('没有需要保存的修改');
      return;
    }
    savingGroup.value = group.key;
    try {
      const res = await saveConfigs(values);
      const warnings = res?.warnings || [];
      if (warnings.length > 0) {
        createMessage.warning(warnings.join('；'));
      } else {
        createMessage.success(`「${group.title}」已保存，下一句对话立即生效`);
      }
      await loadConfigs();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '保存失败');
    } finally {
      savingGroup.value = '';
    }
  }

  function openGuideModal(item: GuideItem | null) {
    if (item) {
      guideForm.id = item.id;
      guideForm.groupCode = item.groupCode || '';
      guideForm.groupTitle = item.groupTitle || '';
      guideForm.groupDesc = item.groupDesc || '';
      guideForm.groupIcon = item.groupIcon || '';
      guideForm.groupSort = item.groupSort ?? 0;
      guideForm.title = item.title || '';
      guideForm.description = item.description || '';
      guideForm.icon = item.icon || '';
      guideForm.prompt = item.prompt || '';
      guideForm.routeCode = item.routeCode || undefined;
      guideForm.routeArgs = item.routeArgs || '';
      guideForm.requiredPermission = item.requiredPermission || '';
      guideForm.sortNo = item.sortNo ?? 0;
      guideForm.enable = item.status !== 'disable';
    } else {
      guideForm.id = '';
      guideForm.groupCode = '';
      guideForm.groupTitle = '';
      guideForm.groupDesc = '';
      guideForm.groupIcon = '';
      guideForm.groupSort = 10;
      guideForm.title = '';
      guideForm.description = '';
      guideForm.icon = '';
      guideForm.prompt = '';
      guideForm.routeCode = undefined;
      guideForm.routeArgs = '';
      guideForm.requiredPermission = '';
      guideForm.sortNo = 10;
      guideForm.enable = true;
    }
    guideModalOpen.value = true;
  }

  async function saveGuide() {
    if (!guideForm.groupCode.trim() || !guideForm.groupTitle.trim() || !guideForm.title.trim() || !guideForm.prompt.trim()) {
      createMessage.warning('请填写分组编码、分组标题、命令标题与发送文本');
      return;
    }
    guideSaving.value = true;
    try {
      const res = await saveGuideItem({
        id: guideForm.id || undefined,
        groupCode: guideForm.groupCode.trim(),
        groupTitle: guideForm.groupTitle.trim(),
        groupDesc: guideForm.groupDesc.trim() || null as any,
        groupIcon: guideForm.groupIcon.trim() || null as any,
        groupSort: guideForm.groupSort ?? 0,
        title: guideForm.title.trim(),
        description: guideForm.description.trim() || null as any,
        icon: guideForm.icon.trim() || null as any,
        prompt: guideForm.prompt.trim(),
        routeCode: guideForm.routeCode || null as any,
        routeArgs: guideForm.routeArgs.trim() || null as any,
        requiredPermission: guideForm.requiredPermission.trim() || null as any,
        sortNo: guideForm.sortNo ?? 0,
        status: guideForm.enable ? 'enable' : 'disable',
      });
      const warnings = res?.warnings || [];
      if (warnings.length > 0) {
        createMessage.warning(warnings.join('；'));
      } else {
        createMessage.success('导航项已保存');
      }
      guideModalOpen.value = false;
      await loadGuides();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '保存失败');
    } finally {
      guideSaving.value = false;
    }
  }

  async function toggleGuide(item: GuideItem) {
    try {
      await updateGuideItemStatus(item.id, item.status === 'enable' ? 'disable' : 'enable');
      createMessage.success('导航项状态已更新');
      await loadGuides();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '操作失败');
    }
  }

  async function removeGuide(item: GuideItem) {
    try {
      await deleteGuideItem(item.id);
      createMessage.success('导航项已删除');
      await loadGuides();
      emit('changed');
    } catch (e: any) {
      createMessage.error(e?.message || '删除失败');
    }
  }

  function goAiApp() {
    router.push('/super/airag/aiapp/AiAppList');
  }

  onMounted(load);
  defineExpose({ reload: load });
</script>

<style lang="less" scoped>
  .config-card {
    margin-bottom: 12px;
  }
  .config-item {
    margin-bottom: 14px;
  }
  .config-label {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 4px;
    font-weight: 500;
  }
  .config-key {
    font-size: 12px;
    font-weight: 400;
    color: rgba(0, 0, 0, 0.35);
  }
  .config-desc {
    margin-top: 3px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .array-box {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
  }
  .muted {
    color: rgba(0, 0, 0, 0.45);
  }
  .danger-link {
    color: #ff4d4f;
  }
  .prompt-desc {
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
</style>
