<template>
  <a-modal
    :open="open"
    :title="rule?.id ? '编辑规则' : '新建规则'"
    width="720px"
    :confirm-loading="saving"
    destroy-on-close
    @cancel="close"
    @ok="onSave"
  >
    <a-form layout="vertical" :model="form">
      <a-row :gutter="12">
        <a-col :span="12">
          <a-form-item label="所属路由" required>
            <a-select
              v-model:value="form.routeCode"
              placeholder="请选择路由"
              :disabled="!!fixedRouteCode"
              show-search
              option-filter-prop="label"
              :options="routeOptions"
            />
          </a-form-item>
        </a-col>
        <a-col :span="6">
          <a-form-item label="匹配类型" required>
            <a-select v-model:value="form.matchType" :options="MATCH_TYPE_OPTIONS" />
          </a-form-item>
        </a-col>
        <a-col :span="6">
          <a-form-item label="优先级">
            <a-input-number v-model:value="form.priority" style="width: 100%" :min="0" :max="9999" />
          </a-form-item>
        </a-col>
      </a-row>
      <a-form-item label="匹配表达式 / 协议" required>
        <a-textarea v-model:value="form.pattern" :rows="2" placeholder="exact/prefix 为字面量，regex/event 为正则整串匹配" />
        <div class="form-hint">规则层只做确定性匹配（显式 SQL、固定回执、明确指令），不要做宽泛关键词猜测；正则长度 ≤ 1000 且避免嵌套量词。</div>
      </a-form-item>
      <a-row :gutter="12">
        <a-col :span="12">
          <a-form-item label="参数抽取 arg_extract（可选）">
            <JsonField v-model:value="form.argExtract" :rows="4" placeholder='例如 {"action":"generate"} 或 {"sql":"$1"}' />
          </a-form-item>
        </a-col>
        <a-col :span="12">
          <a-form-item label="上下文条件 context_condition（可选）">
            <JsonField v-model:value="form.contextCondition" :rows="4" placeholder='例如 {"pagePathPrefix":"/super/airag/shreport"}' />
          </a-form-item>
        </a-col>
      </a-row>
      <a-form-item label="状态">
        <a-switch v-model:checked="form.enable" checked-children="启用" un-checked-children="停用" />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script lang="ts" setup>
  import { computed, reactive, ref, watch } from 'vue';
  import { useMessage } from '@/hooks/web/useMessage';
  import JsonField from './JsonField.vue';
  import { saveRule } from '../agentRouter.api';
  import type { RuleRow } from '../agentRouter.api';
  import { MATCH_TYPE_LABELS } from '../agentRouter.data';

  const props = defineProps<{
    open: boolean;
    rule?: RuleRow | null;
    fixedRouteCode?: string;
    routeOptions?: Array<{ value: string; label: string }>;
  }>();
  const emit = defineEmits<{ (e: 'update:open', value: boolean): void; (e: 'saved'): void }>();
  const { createMessage } = useMessage();

  const MATCH_TYPE_OPTIONS = Object.keys(MATCH_TYPE_LABELS).map((value) => ({ value, label: MATCH_TYPE_LABELS[value] }));
  const saving = ref(false);
  const form = reactive({
    id: '',
    routeCode: '',
    matchType: 'regex',
    pattern: '',
    argExtract: '',
    contextCondition: '',
    priority: 100,
    enable: true,
  });

  const routes = computed(() => {
    if (props.routeOptions && props.routeOptions.length > 0) {
      return props.routeOptions;
    }
    return props.fixedRouteCode ? [{ value: props.fixedRouteCode, label: props.fixedRouteCode }] : [];
  });

  watch(
    () => [props.open, props.rule] as const,
    ([open]) => {
      if (!open) {
        return;
      }
      const rule = props.rule;
      form.id = rule?.id || '';
      form.routeCode = rule?.routeCode || props.fixedRouteCode || '';
      form.matchType = rule?.matchType || 'regex';
      form.pattern = rule?.pattern || '';
      form.argExtract = rule?.argExtract || '';
      form.contextCondition = rule?.contextCondition || '';
      form.priority = rule?.priority ?? 100;
      form.enable = (rule?.status || 'enable') === 'enable';
    },
    { immediate: true }
  );

  function close() {
    emit('update:open', false);
  }

  async function onSave() {
    if (!form.routeCode) {
      createMessage.warning('请选择所属路由');
      return;
    }
    if (!form.pattern.trim()) {
      createMessage.warning('请填写匹配表达式');
      return;
    }
    saving.value = true;
    try {
      const res = await saveRule({
        id: form.id || undefined,
        routeCode: form.routeCode,
        matchType: form.matchType,
        pattern: form.pattern.trim(),
        argExtract: form.argExtract.trim() || null,
        contextCondition: form.contextCondition.trim() || null,
        priority: form.priority,
        status: form.enable ? 'enable' : 'disable',
      });
      const warnings = res?.warnings || [];
      if (warnings.length > 0) {
        createMessage.warning(warnings.join('；'));
      } else {
        createMessage.success('规则已保存');
      }
      emit('saved');
      close();
    } catch (e: any) {
      createMessage.error(e?.message || '保存失败');
    } finally {
      saving.value = false;
    }
  }
</script>

<style lang="less" scoped>
  .form-hint {
    margin-top: 4px;
    font-size: 12px;
    color: rgba(0, 0, 0, 0.45);
  }
</style>
