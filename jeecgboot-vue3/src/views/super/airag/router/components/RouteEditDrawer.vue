<template>
  <a-drawer
    :open="open"
    :title="form.id ? `编辑路由：${form.code}` : copyFromId ? '复制路由' : '新建路由'"
    width="960"
    :destroy-on-close="true"
    @close="close"
  >
    <a-spin :spinning="loading">
      <a-tabs v-model:activeKey="activeTab">
        <a-tab-pane key="basic" tab="基本信息">
          <a-form layout="vertical" :model="form">
            <a-row :gutter="12">
              <a-col :span="10">
                <a-form-item label="路由编码 code" required>
                  <a-input v-model:value="form.code" :disabled="!!form.id" placeholder="例如 survey_data_agent（创建后不可修改）" />
                </a-form-item>
              </a-col>
              <a-col :span="14">
                <a-form-item label="显示名称" required>
                  <a-input v-model:value="form.name" placeholder="例如 调查数据查询" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="12">
              <a-col :span="8">
                <a-form-item label="目标类型" required>
                  <a-select v-model:value="form.targetType" :options="targetTypeOptions" @change="form.targetId = ''" />
                </a-form-item>
              </a-col>
              <a-col :span="16">
                <a-form-item label="目标 id" required>
                  <a-auto-complete
                    v-model:value="form.targetId"
                    :options="targetIdOptions"
                    placeholder="选择或输入工具名 / 子智能体编码 / 流程 id"
                    style="width: 100%"
                  />
                </a-form-item>
              </a-col>
            </a-row>
            <a-form-item label="路由说明 description">
              <a-textarea v-model:value="form.description" :rows="2" placeholder="给管理员与模型看的简要说明" />
            </a-form-item>
            <a-form-item label="使用时机 when_to_use">
              <a-textarea v-model:value="form.whenToUse" :rows="3" placeholder="决策层/LLM 路由层判断是否使用该路由的依据" />
            </a-form-item>
            <a-form-item label="所需权限 required_permission（可选）">
              <a-select
                v-model:value="form.requiredPermissions"
                mode="tags"
                :options="permissionOptions"
                placeholder="选择或输入权限码 / 菜单 URL，多个用,分隔保存"
                :max-tag-count="4"
              />
              <div class="form-hint">留空表示所有用户可见；多个权限之间为 OR 关系。</div>
            </a-form-item>
            <a-row :gutter="12">
              <a-col :span="8">
                <a-form-item label="排序 sort_no">
                  <a-input-number v-model:value="form.sortNo" style="width: 100%" :min="0" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="状态">
                  <a-switch v-model:checked="form.enable" checked-children="启用" un-checked-children="停用" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-tab-pane>

        <a-tab-pane key="examples" :tab="`示例问法（${form.examples.length}）`">
          <a-alert
            type="info"
            show-icon
            message="每个路由建议配置 3~10 条典型问法，语义层会把示例向量化并与用户输入比对相似度。修改示例后，下一次路由或缓存 TTL 后会重新向量化。"
          />
          <div class="examples-box">
            <a-tag v-for="(item, index) in form.examples" :key="item + index" closable @close="removeExample(index)">{{ item }}</a-tag>
            <a-empty v-if="form.examples.length === 0" description="暂无示例问法" />
          </div>
          <a-input-search
            v-model:value="newExample"
            placeholder="输入示例问法后回车或点击添加"
            enter-button="添加"
            style="max-width: 520px"
            @search="addExample"
            @press-enter="addExample"
          />
        </a-tab-pane>

        <a-tab-pane key="params" tab="参数定义">
          <JsonField v-model:value="form.paramSchema" :rows="10" placeholder='例如 {"keyword":{"type":"string","required":true,"description":"页面名称"}}' />
          <div class="preview-title">解析预览</div>
          <a-table :columns="paramColumns" :data-source="parsedParams" row-key="name" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'required'">
                <a-tag :color="record.required ? 'red' : 'default'">{{ record.required ? '是' : '否' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'enumValues'">{{ (record.enumValues || []).join(' / ') || '-' }}</template>
              <template v-else-if="column.key === 'default'">{{ record.defaultFrom || record.fromContext || (record.defaultValue !== undefined ? JSON.stringify(record.defaultValue) : '-') }}</template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="exec" tab="执行配置">
          <a-row :gutter="12">
            <a-col :span="12">
              <a-form-item label="Java 工具收窄 tool_scope.tools">
                <a-select
                  v-model:value="form.tools"
                  mode="multiple"
                  :options="javaToolOptions"
                  placeholder="仅暴露给该路由的 Java 工具"
                  :max-tag-count="4"
                />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item label="MCP 插件收窄 tool_scope.mcpPluginIds">
                <a-select
                  v-model:value="form.mcpPluginIds"
                  mode="multiple"
                  :options="mcpPluginOptions"
                  placeholder="绑定到该路由的 MCP 插件"
                  :max-tag-count="3"
                />
              </a-form-item>
            </a-col>
          </a-row>
          <a-form-item label="动作→工具映射 actionToolMap">
            <div v-for="(row, index) in form.actionToolMap" :key="index" class="mapping-row">
              <a-input v-model:value="row.action" placeholder="动作名，如 generate" style="width: 220px" />
              <span class="mapping-arrow">→</span>
              <a-auto-complete v-model:value="row.tool" :options="javaToolOptions" placeholder="目标工具（留空表示直接回复/无工具）" style="flex: 1" />
              <a-button type="link" danger @click="form.actionToolMap.splice(index, 1)">删除</a-button>
            </div>
            <a-button type="dashed" size="small" @click="form.actionToolMap.push({ action: '', tool: '' })">+ 添加动作映射</a-button>
          </a-form-item>
          <a-form-item label="无需工具直接执行的动作 directNoToolActions">
            <div class="tag-input-row">
              <a-tag v-for="(item, index) in form.directNoToolActions" :key="item + index" closable @close="form.directNoToolActions.splice(index, 1)">{{ item }}</a-tag>
              <a-input
                v-model:value="newDirectAction"
                size="small"
                style="width: 180px"
                placeholder="输入动作后回车"
                @press-enter="addDirectAction"
              />
            </div>
          </a-form-item>
          <a-form-item label="执行补充提示词 execution_prompt">
            <a-textarea v-model:value="form.executionPrompt" :rows="4" placeholder="路由执行时注入的补充说明（可空）" />
          </a-form-item>
          <a-row :gutter="12">
            <a-col :span="12">
              <a-form-item label="路由级阈值覆盖 thresholds（可选）">
                <JsonField v-model:value="form.thresholds" :rows="4" placeholder='例如 {"semantic_high_threshold":0.85}' />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item label="决策提示词覆盖 decision_prompt（可选，一般留空）">
                <a-textarea v-model:value="form.decisionPrompt" :rows="4" placeholder="留空使用全局「智能体路由-决策」提示词" />
              </a-form-item>
              <a-form-item label="LLM 提示词覆盖 llm_prompt（可选，一般留空）">
                <a-textarea v-model:value="form.llmPrompt" :rows="4" placeholder="留空使用全局「智能体路由-LLM」提示词" />
              </a-form-item>
            </a-col>
          </a-row>
        </a-tab-pane>

        <a-tab-pane key="rules" :tab="`规则（${rules.length}）`">
          <a-alert v-if="!form.id" type="info" show-icon message="请先保存路由后再维护该路由的规则" />
          <template v-else>
            <div class="rules-toolbar">
              <a-button type="primary" size="small" v-auth="'airag:router:route:edit'" @click="openRuleModal(null)">新增规则</a-button>
            </div>
            <a-table :columns="ruleColumns" :data-source="rules" row-key="id" size="small" :pagination="false">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'matchType'">{{ MATCH_TYPE_LABELS[record.matchType] || record.matchType }}</template>
                <template v-else-if="column.key === 'status'">
                  <a-tag :color="record.status === 'enable' ? 'green' : 'default'">{{ record.status === 'enable' ? '启用' : '停用' }}</a-tag>
                </template>
                <template v-else-if="column.key === 'action'">
                  <a v-auth="'airag:router:route:edit'" @click="openRuleModal(record)">编辑</a>
                  <a-divider type="vertical" />
                  <a-popconfirm :title="record.status === 'enable' ? '确认停用该规则？' : '确认启用该规则？'" @confirm="toggleRule(record)">
                    <a>{{ record.status === 'enable' ? '停用' : '启用' }}</a>
                  </a-popconfirm>
                  <a-divider type="vertical" />
                  <a-popconfirm title="确认删除该规则？" @confirm="removeRule(record)">
                    <a class="danger-link">删除</a>
                  </a-popconfirm>
                </template>
              </template>
            </a-table>
          </template>
        </a-tab-pane>

        <a-tab-pane key="health" :tab="`健康检查（${health.length}）`">
          <a-empty v-if="health.length === 0" description="该路由暂无健康问题" />
          <div v-else>
            <div v-for="(item, index) in health" :key="index" class="health-row">
              <a-tag :color="SEVERITY_COLORS[item.severity]">{{ SEVERITY_LABELS[item.severity] || item.severity }}</a-tag>
              <div class="health-content">
                <div>{{ item.message }}</div>
                <div v-if="item.suggestion" class="form-hint">{{ item.suggestion }}</div>
              </div>
            </div>
          </div>
        </a-tab-pane>
      </a-tabs>
    </a-spin>

    <template #footer>
      <div class="drawer-footer">
        <a-button @click="close">取消</a-button>
        <a-button type="primary" :loading="saving" v-auth="'airag:router:route:edit'" @click="onSave">保存</a-button>
      </div>
    </template>

    <RuleEditModal
      v-model:open="ruleModalOpen"
      :rule="editingRule"
      :fixed-route-code="form.code"
      :route-options="[{ value: form.code, label: `${form.code} - ${form.name}` }]"
      @saved="onRuleSaved"
    />
  </a-drawer>
</template>

<script lang="ts" setup>
  import { computed, reactive, ref, watch } from 'vue';
  import { useMessage } from '@/hooks/web/useMessage';
  import JsonField from './JsonField.vue';
  import RuleEditModal from './RuleEditModal.vue';
  import {
    deleteRule,
    getRouteDetail,
    saveRoute,
    updateRuleStatus,
  } from '../agentRouter.api';
  import type { HealthIssue, RouterMeta, RuleRow } from '../agentRouter.api';
  import {
    MATCH_TYPE_LABELS,
    SEVERITY_COLORS,
    SEVERITY_LABELS,
    TARGET_TYPE_LABELS,
    parseJson,
    parseParamSchemaPreview,
  } from '../agentRouter.data';

  const props = defineProps<{ open: boolean; routeId?: string | null; copyFromId?: string | null; meta: RouterMeta | null }>();
  const emit = defineEmits<{ (e: 'update:open', value: boolean): void; (e: 'saved'): void; (e: 'simulate', message: string): void }>();
  const { createMessage } = useMessage();

  const loading = ref(false);
  const saving = ref(false);
  const activeTab = ref('basic');
  const rules = ref<RuleRow[]>([]);
  const health = ref<HealthIssue[]>([]);
  const newExample = ref('');
  const newDirectAction = ref('');
  const ruleModalOpen = ref(false);
  const editingRule = ref<RuleRow | null>(null);

  const form = reactive({
    id: '',
    code: '',
    name: '',
    targetType: 'TOOL',
    targetId: '',
    description: '',
    whenToUse: '',
    requiredPermissions: [] as string[],
    sortNo: 0,
    enable: true,
    examples: [] as string[],
    paramSchema: '{}',
    tools: [] as string[],
    mcpPluginIds: [] as string[],
    actionToolMap: [] as Array<{ action: string; tool: string }>,
    directNoToolActions: [] as string[],
    executionPrompt: '',
    thresholds: '',
    decisionPrompt: '',
    llmPrompt: '',
  });

  const targetTypeOptions = computed(() =>
    (props.meta?.targetTypes || []).map((item) => ({ value: item.value, label: item.label || TARGET_TYPE_LABELS[item.value] || item.value }))
  );
  const targetIdOptions = computed(() => {
    const meta = props.meta;
    if (!meta) {
      return [];
    }
    let list: Array<{ value: string; name: string; description?: string }> = [];
    if (form.targetType === 'TOOL') {
      list = meta.javaTools || [];
    } else if (form.targetType === 'MCP_TOOL') {
      list = meta.mcpTools || [];
    } else if (form.targetType === 'WORKFLOW') {
      list = meta.workflows || [];
    }
    const seen = new Set<string>();
    return list
      .filter((item) => {
        if (!item.value || seen.has(item.value)) {
          return false;
        }
        seen.add(item.value);
        return true;
      })
      .map((item) => ({ value: item.value, label: `${item.value}${item.description ? ' - ' + item.description.slice(0, 40) : ''}` }));
  });
  const javaToolOptions = computed(() => {
    const seen = new Set<string>();
    return (props.meta?.javaTools || [])
      .filter((item) => {
        if (!item.value || seen.has(item.value)) {
          return false;
        }
        seen.add(item.value);
        return true;
      })
      .map((item) => ({ value: item.value, label: item.value }));
  });
  const mcpPluginOptions = computed(() =>
    (props.meta?.mcpPlugins || []).map((item) => ({
      value: item.id,
      label: `${item.name || item.id}${item.status === 'enable' ? '' : '（' + (item.status || '未知') + '）'}`,
    }))
  );
  const permissionOptions = computed(() => (props.meta?.permissions || []).map((item) => ({ value: item, label: item })));
  const parsedParams = computed(() => parseParamSchemaPreview(form.paramSchema));

  const paramColumns = [
    { title: '参数', dataIndex: 'name', width: 120 },
    { title: '类型', dataIndex: 'type', width: 90 },
    { title: '必填', key: 'required', width: 70 },
    { title: '枚举', key: 'enumValues', width: 160 },
    { title: '上下文/默认来源', key: 'default', width: 180 },
    { title: '说明', dataIndex: 'description' },
  ];
  const ruleColumns = [
    { title: '优先级', dataIndex: 'priority', width: 80 },
    { title: '类型', key: 'matchType', width: 110 },
    { title: '表达式', dataIndex: 'pattern', ellipsis: true },
    { title: '状态', key: 'status', width: 80 },
    { title: '操作', key: 'action', width: 180 },
  ];

  watch(
    () => [props.open, props.routeId, props.copyFromId] as const,
    async ([open, routeId, copyFromId]) => {
      if (!open) {
        return;
      }
      activeTab.value = 'basic';
      if (copyFromId) {
        await loadDetail(copyFromId, true);
        return;
      }
      if (!routeId) {
        resetForm();
        rules.value = [];
        health.value = [];
        return;
      }
      await loadDetail(routeId);
    },
    { immediate: true }
  );

  function resetForm() {
    form.id = '';
    form.code = '';
    form.name = '';
    form.targetType = 'TOOL';
    form.targetId = '';
    form.description = '';
    form.whenToUse = '';
    form.requiredPermissions = [];
    form.sortNo = 0;
    form.enable = true;
    form.examples = [];
    form.paramSchema = '{}';
    form.tools = [];
    form.mcpPluginIds = [];
    form.actionToolMap = [];
    form.directNoToolActions = [];
    form.executionPrompt = '';
    form.thresholds = '';
    form.decisionPrompt = '';
    form.llmPrompt = '';
  }

  async function loadDetail(id: string, asCopy = false) {
    loading.value = true;
    try {
      const detail = await getRouteDetail(id);
      const route = detail.route;
      form.id = asCopy ? '' : route.id;
      form.code = asCopy ? '' : route.code;
      form.name = asCopy ? `${route.name || route.code || '路由'}（副本）` : route.name || '';
      form.targetType = route.targetType || 'TOOL';
      form.targetId = route.targetId || '';
      form.description = route.description || '';
      form.whenToUse = route.whenToUse || '';
      form.requiredPermissions = route.requiredPermission ? route.requiredPermission.split(/[,|]/).map((s) => s.trim()).filter(Boolean) : [];
      form.sortNo = route.sortNo ?? 0;
      form.enable = route.status !== 'disable';
      form.examples = Array.isArray(detail.examples) ? [...detail.examples] : [];
      form.paramSchema = route.paramSchema || '{}';
      const scope = detail.toolScope || {};
      form.tools = Array.isArray(scope.tools) ? [...scope.tools] : [];
      form.mcpPluginIds = Array.isArray(scope.mcpPluginIds)
        ? [...scope.mcpPluginIds]
        : scope.mcpPluginId
        ? [scope.mcpPluginId]
        : [];
      const actionMap = scope.actionToolMap && typeof scope.actionToolMap === 'object' ? scope.actionToolMap : {};
      form.actionToolMap = Object.keys(actionMap).map((key) => ({ action: key, tool: actionMap[key] || '' }));
      form.directNoToolActions = Array.isArray(scope.directNoToolActions) ? [...scope.directNoToolActions] : [];
      form.executionPrompt = route.executionPrompt || '';
      form.thresholds = route.thresholds || '';
      form.decisionPrompt = route.decisionPrompt || '';
      form.llmPrompt = route.llmPrompt || '';
      rules.value = asCopy ? [] : detail.rules || [];
      health.value = asCopy ? [] : detail.health || [];
    } catch (e: any) {
      createMessage.error(e?.message || '路由详情加载失败');
    } finally {
      loading.value = false;
    }
  }

  function close() {
    emit('update:open', false);
  }

  function addExample() {
    const value = newExample.value.trim();
    if (!value) {
      return;
    }
    if (form.examples.includes(value)) {
      createMessage.info('示例已存在');
      return;
    }
    form.examples.push(value);
    newExample.value = '';
  }
  function removeExample(index: number) {
    form.examples.splice(index, 1);
  }
  function addDirectAction() {
    const value = newDirectAction.value.trim();
    if (!value) {
      return;
    }
    if (!form.directNoToolActions.includes(value)) {
      form.directNoToolActions.push(value);
    }
    newDirectAction.value = '';
  }

  function buildToolScope() {
    const scope: Record<string, any> = {};
    if (form.tools.length > 0) {
      scope.tools = [...form.tools];
    } else {
      scope.tools = [];
    }
    if (form.mcpPluginIds.length > 0) {
      scope.mcpPluginIds = [...form.mcpPluginIds];
      scope.mcpPluginId = form.mcpPluginIds[0];
    }
    const actionToolMap: Record<string, string> = {};
    for (const row of form.actionToolMap) {
      const action = (row.action || '').trim();
      if (action) {
        actionToolMap[action] = (row.tool || '').trim();
      }
    }
    if (Object.keys(actionToolMap).length > 0) {
      scope.actionToolMap = actionToolMap;
    }
    if (form.directNoToolActions.length > 0) {
      scope.directNoToolActions = [...form.directNoToolActions];
    }
    return scope;
  }

  async function onSave() {
    if (!form.code.trim()) {
      createMessage.warning('请填写路由编码');
      return;
    }
    if (!form.name.trim()) {
      createMessage.warning('请填写显示名称');
      return;
    }
    if (!form.targetId.trim()) {
      createMessage.warning('请填写目标 id');
      return;
    }
    const paramParsed = parseJson(form.paramSchema);
    if (!paramParsed.ok || (paramParsed.value !== null && (typeof paramParsed.value !== 'object' || Array.isArray(paramParsed.value)))) {
      createMessage.error('参数定义 param_schema 必须是合法的 JSON 对象');
      return;
    }
    if (form.thresholds.trim()) {
      const thresholdParsed = parseJson(form.thresholds);
      if (!thresholdParsed.ok || (thresholdParsed.value !== null && (typeof thresholdParsed.value !== 'object' || Array.isArray(thresholdParsed.value)))) {
        createMessage.error('路由级阈值 thresholds 必须是合法的 JSON 对象');
        return;
      }
    }
    saving.value = true;
    try {
      const res = await saveRoute({
        id: form.id || undefined,
        code: form.code.trim(),
        name: form.name.trim(),
        targetType: form.targetType,
        targetId: form.targetId.trim(),
        description: form.description.trim() || null as any,
        whenToUse: form.whenToUse.trim() || null as any,
        examples: JSON.stringify(form.examples),
        paramSchema: form.paramSchema.trim() || '{}',
        requiredPermission: form.requiredPermissions.map((s) => s.trim()).filter(Boolean).join(',') || null as any,
        thresholds: form.thresholds.trim() || null as any,
        toolScope: JSON.stringify(buildToolScope()),
        executionPrompt: form.executionPrompt.trim() || null as any,
        decisionPrompt: form.decisionPrompt.trim() || null as any,
        llmPrompt: form.llmPrompt.trim() || null as any,
        sortNo: form.sortNo ?? 0,
        status: form.enable ? 'enable' : 'disable',
      });
      const warnings = res?.warnings || [];
      if (warnings.length > 0) {
        createMessage.warning(warnings.join('；'));
      } else {
        createMessage.success('路由已保存，下一次路由立即生效');
      }
      emit('saved');
      if (!form.id && res?.id) {
        form.id = res.id;
        await loadDetail(res.id);
      }
    } catch (e: any) {
      createMessage.error(e?.message || '保存失败');
    } finally {
      saving.value = false;
    }
  }

  function openRuleModal(rule: RuleRow | null) {
    editingRule.value = rule;
    ruleModalOpen.value = true;
  }
  async function onRuleSaved() {
    emit('saved');
    if (form.id) {
      const detail = await getRouteDetail(form.id);
      rules.value = detail.rules || [];
      health.value = detail.health || [];
    }
  }
  async function toggleRule(rule: RuleRow) {
    try {
      await updateRuleStatus(rule.id, rule.status === 'enable' ? 'disable' : 'enable');
      createMessage.success('规则状态已更新');
      onRuleSaved();
    } catch (e: any) {
      createMessage.error(e?.message || '操作失败');
    }
  }
  async function removeRule(rule: RuleRow) {
    try {
      await deleteRule(rule.id);
      createMessage.success('规则已删除');
      onRuleSaved();
    } catch (e: any) {
      createMessage.error(e?.message || '删除失败');
    }
  }
</script>

<style lang="less" scoped>
  .form-hint {
    margin-top: 4px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
  .examples-box {
    min-height: 80px;
    margin: 12px 0;
    padding: 12px;
    border: 1px dashed #d9d9d9;
    border-radius: 6px;
  }
  .preview-title {
    margin: 12px 0 8px;
    font-weight: 500;
  }
  .mapping-row {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 8px;
  }
  .mapping-arrow {
    color: rgba(0, 0, 0, 0.45);
  }
  .tag-input-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
  }
  .rules-toolbar {
    margin-bottom: 8px;
  }
  .health-row {
    display: flex;
    gap: 8px;
    padding: 8px 0;
    border-bottom: 1px solid #f0f0f0;
  }
  .health-content {
    flex: 1;
  }
  .danger-link {
    color: #ff4d4f;
  }
  .drawer-footer {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
  }
</style>
