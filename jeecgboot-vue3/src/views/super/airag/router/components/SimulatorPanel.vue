<template>
  <div class="simulator-panel">
    <a-alert
      type="warning"
      show-icon
      message="试路由只做漏斗解析，不执行任何工具、子智能体或工作流，不写 pendingRoute 与路由日志；启用决策/LLM 层时会真实调用模型并消耗 token。"
      style="margin-bottom: 12px"
    />

    <a-card size="small" title="输入">
      <a-form layout="vertical" :model="form">
        <a-form-item label="用户消息" required>
          <a-textarea v-model:value="form.message" :rows="2" placeholder="例如：吕家河有多少隐患点 / 帮我生成大崖沟流域的报告 / 打开一张图" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :xs="24" :md="12">
            <a-form-item label="pagePath（可选）">
              <a-input v-model:value="form.pagePath" placeholder="如 /super/airag/shreport/ShReportAssistant" />
            </a-form-item>
          </a-col>
          <a-col :xs="12" :md="6">
            <a-form-item label="boundWatershed（可选）">
              <a-input v-model:value="form.boundWatershed" placeholder="如 大崖沟" />
            </a-form-item>
          </a-col>
          <a-col :xs="12" :md="6">
            <a-form-item label="boundLybm（可选）">
              <a-input v-model:value="form.boundLybm" placeholder="流域编码" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :xs="24" :md="8">
            <a-form-item label="权限模拟">
              <a-select v-model:value="form.permissionMode" :options="permissionModeOptions" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :md="8" v-if="form.permissionMode === 'USERNAME'">
            <a-form-item label="模拟用户名" required>
              <a-input v-model:value="form.username" placeholder="按该用户的菜单/权限码过滤路由" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :md="8">
            <a-form-item label="sessionType（可选）">
              <a-input v-model:value="form.sessionType" placeholder="如 general" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="执行层开关">
          <div class="layer-row">
            <div class="layer-switch">
              <a-switch v-model:checked="form.semantic" /><span>语义层</span>
            </div>
            <div class="layer-switch">
              <a-switch v-model:checked="form.decision" /><span>决策层</span>
            </div>
            <div class="layer-switch">
              <a-switch v-model:checked="form.llm" /><span>LLM 路由层</span>
            </div>
            <a-divider type="vertical" />
            <a-button size="small" @click="preset('rule')">仅规则+权限</a-button>
            <a-button size="small" @click="preset('semantic')">规则+语义（不调模型）</a-button>
            <a-button size="small" @click="preset('full')">完整漏斗</a-button>
          </div>
        </a-form-item>
        <div class="run-row">
          <a-button type="primary" :loading="running" v-auth="'airag:router:simulate'" @click="run">开始试路由</a-button>
          <span class="muted">提示：未开启任何模型层时不会产生 token 消耗</span>
        </div>
      </a-form>
    </a-card>

    <template v-if="result">
      <a-alert
        v-for="(warning, index) in result.warnings || []"
        :key="index"
        type="info"
        show-icon
        :message="warning"
        style="margin-top: 10px"
      />

      <a-card size="small" class="result-card" title="最终结果">
        <template #extra>
          <a-tag color="blue">干跑 dryRun</a-tag>
          <a-tag>{{ result.latencyMs }} ms</a-tag>
        </template>
        <a-descriptions :column="2" size="small" bordered>
          <a-descriptions-item label="路由">
            <a-tag v-if="result.decision?.routeCode" color="blue">{{ result.decision.routeCode }}</a-tag>
            <span v-else>-</span>
          </a-descriptions-item>
          <a-descriptions-item label="命中层">
            <a-tag color="purple">{{ LAYER_LABELS[result.decision?.layer || ''] || result.decision?.layer || '-' }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="目标类型">{{ result.decision?.targetType || '-' }}</a-descriptions-item>
          <a-descriptions-item label="目标 id">{{ result.decision?.targetId || '-' }}</a-descriptions-item>
          <a-descriptions-item label="置信度">{{ result.decision?.confidence ?? '-' }}</a-descriptions-item>
          <a-descriptions-item label="判定">
            <a-tag v-if="result.decision?.denied" color="red">无权限</a-tag>
            <a-tag v-else-if="result.decision?.clarify" color="orange">需要澄清</a-tag>
            <a-tag v-else-if="result.decision?.fallback" color="orange">兜底 LLM+工具循环</a-tag>
            <a-tag v-else color="green">命中路由</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="原因" :span="2">{{ result.decision?.reason || '-' }}</a-descriptions-item>
          <a-descriptions-item label="解析参数" :span="2">
            <pre class="inline-json">{{ prettyJson(result.decision?.args || {}) }}</pre>
          </a-descriptions-item>
          <a-descriptions-item v-if="(result.decision?.missingArgs || []).length > 0" label="缺少必填参数" :span="2">
            <a-tag v-for="arg in result.decision?.missingArgs || []" :key="arg" color="red">{{ arg }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item v-if="result.decision?.clarify" label="澄清问题" :span="2">
            <div>{{ result.decision?.clarify?.question }}</div>
            <div v-if="(result.decision?.clarify?.options || []).length > 0" class="clarify-options">
              <a-tag v-for="opt in result.decision?.clarify?.options || []" :key="opt.code || opt.label" color="blue">
                {{ opt.label }}（{{ opt.routeCode || opt.code }}）
              </a-tag>
            </div>
          </a-descriptions-item>
          <a-descriptions-item label="traceId" :span="2">{{ result.traceId }}</a-descriptions-item>
        </a-descriptions>
      </a-card>

      <a-card size="small" class="result-card" title="分层漏斗过程">
        <a-table :columns="stepColumns" :data-source="result.steps || []" row-key="layer" size="small" :pagination="false">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'layer'">{{ LAYER_LABELS[record.layer] || record.layer }}</template>
            <template v-else-if="column.key === 'status'">
              <a-tag :color="STEP_STATUS_COLORS[record.status] || 'default'">
                {{ STATUS_LABELS[record.status] || record.status }}
              </a-tag>
            </template>
            <template v-else-if="column.key === 'costMs'">{{ record.costMs }} ms</template>
            <template v-else-if="column.key === 'detail'">
              <pre class="step-detail">{{ prettyJson(record.detail) }}</pre>
            </template>
          </template>
        </a-table>
      </a-card>

      <a-collapse class="result-card">
        <a-collapse-panel key="raw" header="原始 trace（candidates / tokenUsage）">
          <div class="raw-title">candidates</div>
          <pre class="code-block">{{ prettyJson(result.candidates || {}) }}</pre>
          <div class="raw-title">tokenUsage</div>
          <pre class="code-block">{{ prettyJson(result.tokenUsage || {}) }}</pre>
        </a-collapse-panel>
      </a-collapse>
    </template>
  </div>
</template>

<script lang="ts" setup>
  import { reactive, ref, watch } from 'vue';
  import { useMessage } from '@/hooks/web/useMessage';
  import { simulateRoute } from '../agentRouter.api';
  import type { SimulateResult } from '../agentRouter.api';
  import { LAYER_LABELS, STATUS_LABELS, STEP_STATUS_COLORS, prettyJson } from '../agentRouter.data';

  const props = defineProps<{ prefill?: { message?: string } | null }>();
  const { createMessage } = useMessage();

  const running = ref(false);
  const result = ref<SimulateResult | null>(null);
  const form = reactive({
    message: '',
    pagePath: '',
    boundWatershed: '',
    boundLybm: '',
    sessionType: '',
    permissionMode: 'CURRENT_USER' as 'CURRENT_USER' | 'USERNAME' | 'ALL',
    username: '',
    semantic: true,
    decision: true,
    llm: true,
  });

  const permissionModeOptions = [
    { value: 'CURRENT_USER', label: '当前管理员权限' },
    { value: 'USERNAME', label: '指定用户权限' },
    { value: 'ALL', label: '全部路由可见（忽略权限）' },
  ];
  const stepColumns = [
    { title: '层', key: 'layer', width: 120 },
    { title: '状态', key: 'status', width: 110 },
    { title: '耗时', key: 'costMs', width: 90 },
    { title: '明细', key: 'detail' },
  ];

  watch(
    () => props.prefill,
    (val) => {
      if (val?.message) {
        form.message = val.message;
      }
    },
    { immediate: true }
  );

  function preset(type: 'rule' | 'semantic' | 'full') {
    form.semantic = type !== 'rule';
    form.decision = type === 'full';
    form.llm = type === 'full';
  }

  async function run() {
    if (!form.message.trim()) {
      createMessage.warning('请输入要测试的用户消息');
      return;
    }
    const pageContext: Record<string, any> = {};
    if (form.boundWatershed.trim()) {
      pageContext.boundWatershed = form.boundWatershed.trim();
    }
    if (form.boundLybm.trim()) {
      pageContext.boundLybm = form.boundLybm.trim();
    }
    running.value = true;
    try {
      result.value = await simulateRoute({
        message: form.message.trim(),
        pagePath: form.pagePath.trim() || undefined,
        pageContext: Object.keys(pageContext).length > 0 ? pageContext : undefined,
        sessionType: form.sessionType.trim() || undefined,
        permissionMode: form.permissionMode,
        username: form.permissionMode === 'USERNAME' ? form.username.trim() : undefined,
        layers: { semantic: form.semantic, decision: form.decision, llm: form.llm },
      });
    } catch (e: any) {
      createMessage.error(e?.message || '试路由失败');
    } finally {
      running.value = false;
    }
  }
</script>

<style lang="less" scoped>
  .layer-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
  }
  .layer-switch {
    display: flex;
    align-items: center;
    gap: 6px;
  }
  .run-row {
    display: flex;
    align-items: center;
    gap: 12px;
  }
  .result-card {
    margin-top: 12px;
  }
  .inline-json {
    margin: 0;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
  }
  .clarify-options {
    margin-top: 6px;
  }
  .step-detail {
    margin: 0;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
    max-height: 180px;
    overflow: auto;
  }
  .raw-title {
    margin: 8px 0 4px;
    font-weight: 500;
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
  .muted {
    color: rgba(0, 0, 0, 0.45);
    font-size: 12px;
  }
</style>
