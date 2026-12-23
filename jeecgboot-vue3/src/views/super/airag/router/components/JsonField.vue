<template>
  <div class="json-field">
    <a-textarea
      :value="value || ''"
      :rows="rows"
      :placeholder="placeholder"
      :allow-clear="true"
      @update:value="onChange"
    />
    <div class="json-field-foot">
      <span v-if="error" class="json-error">{{ error }}</span>
      <span v-else class="json-ok">JSON 合法</span>
      <a-button type="link" size="small" :disabled="!valid" @click="format">格式化</a-button>
    </div>
  </div>
</template>

<script lang="ts" setup>
  import { computed } from 'vue';
  import { parseJson, prettyJson } from '../agentRouter.data';

  const props = withDefaults(
    defineProps<{
      value?: string | null;
      rows?: number;
      placeholder?: string;
    }>(),
    { rows: 6, placeholder: '请输入 JSON' }
  );
  const emit = defineEmits<{ (e: 'update:value', value: string): void }>();

  const parsed = computed(() => parseJson(props.value));
  const valid = computed(() => parsed.value.ok);
  const error = computed(() => (parsed.value.ok ? '' : parsed.value.error || 'JSON 格式非法'));

  function onChange(value: string) {
    emit('update:value', value ?? '');
  }

  function format() {
    if (!parsed.value.ok) {
      return;
    }
    const value = parsed.value.value;
    if (value === null || value === undefined) {
      emit('update:value', '');
      return;
    }
    emit('update:value', prettyJson(value));
  }
</script>

<style lang="less" scoped>
  .json-field-foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 2px;
    font-size: 12px;
  }
  .json-error {
    color: #ff4d4f;
  }
  .json-ok {
    color: #52c41a;
  }
</style>
