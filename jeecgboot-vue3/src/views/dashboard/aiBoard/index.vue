<template>
  <div class="ai-board" :class="isWork ? 'ai-board--work' : 'ai-board--home'">
    <header class="head">
      <div class="head-main">
        <span class="hero-mark">
          <Icon icon="ant-design:radar-chart-outlined" :size="22" />
        </span>
        <div>
          <div class="eyebrow">{{ isWork ? 'REPORT WORKBENCH' : 'DATA INTELLIGENCE' }}</div>
          <h1 class="title">{{ isWork ? '报告工作台' : '概览' }}</h1>
          <div class="sub">{{ isWork ? '已生成的调查评价报告和章节进度' : '知识库、小流域、隐患点与防治对象' }}</div>
        </div>
      </div>
      <div class="head-actions">
        <span class="live-chip">实时概览</span>
        <a-button :loading="loading" class="refresh-btn" @click="load">
          <span class="refresh-icon"><Icon icon="ant-design:sync-outlined" :size="14" /></span>
          刷新
        </a-button>
      </div>
    </header>

    <a-row :gutter="[16, 16]">
      <a-col v-for="item in kpis" :key="item.label" :xs="12" :sm="8" :lg="isWork ? 6 : 4">
        <div
          class="kpi"
          :class="{ 'is-link': item.path }"
          :style="{ '--kpi-color': item.color }"
          @click="item.path && go(item.path)"
        >
          <span class="kpi-accent"></span>
          <span class="kpi-orb"></span>
          <div class="kpi-top">
            <span class="kpi-label">{{ item.label }}</span>
            <span class="kpi-icon"><Icon :icon="item.icon" :size="17" /></span>
          </div>
          <div class="kpi-value">{{ item.value }}</div>
          <div class="kpi-foot">{{ item.foot }}</div>
        </div>
      </a-col>
    </a-row>

    <a-row v-if="isWork" :gutter="[16, 16]" class="section">
      <a-col :xs="24" :lg="6">
        <a-card title="章节状态" :bordered="false" :loading="loading" class="glass-card chart-card">
          <Pie v-if="reportStatus.length" :chartData="reportStatus" :option="statusPieOption" height="280px" />
          <a-empty v-else-if="!loading" description="还没有生成章节" />
        </a-card>
      </a-col>
      <a-col :xs="24" :lg="18">
        <a-card title="全部报告" :bordered="false" :loading="loading" class="glass-card table-card">
          <div class="report-tools">
            <a-input-search v-model:value="keyword" allow-clear placeholder="搜索流域或批次" class="report-search" />
            <a class="report-link" @click="go('/super/airag/shreport/ShReportAssistant')">去报告助手继续生成 <span>→</span></a>
          </div>
          <a-table
            :columns="reportColumns"
            :data-source="filteredReports"
            :pagination="reportPagination"
            :scroll="{ x: 760 }"
            size="small"
            :row-key="reportKey"
            @change="onReportTableChange"
          >
            <template #bodyCell="{ column, record, index }">
              <template v-if="column.key === 'index'">{{ (reportPagination.current - 1) * reportPagination.pageSize + index + 1 }}</template>
              <template v-else-if="column.key === 'lymc'">{{ record.lymc || record.lybm }}</template>
              <template v-else-if="column.key === 'action'">
                <a @click="openReport(record)">预览</a>
                <a-divider type="vertical" />
                <a @click="exportReport(record)">导出</a>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>
    <ReportChapterDrawer v-if="isWork" v-model:open="drawerOpen" :report="activeReport" />

    <template v-else>
      <a-row :gutter="[16, 16]" class="section">
        <a-col :xs="24" :lg="8">
          <a-card title="隐患点类型" :bordered="false" :loading="loading" class="glass-card chart-card">
            <Bar v-if="hazardTypes.length" :chartData="hazardTypes" height="260px" :option="barOption" seriesColor="#f97316" />
            <a-empty v-else-if="!loading" />
          </a-card>
        </a-col>
        <a-col :xs="24" :lg="8">
          <a-card title="防治对象类型" :bordered="false" :loading="loading" class="glass-card chart-card">
            <Bar v-if="preventionTypes.length" :chartData="preventionTypes" height="260px" :option="barOption" seriesColor="#2563eb" />
            <a-empty v-else-if="!loading" />
          </a-card>
        </a-col>
        <a-col :xs="24" :lg="8">
          <a-card title="断面类型" :bordered="false" :loading="loading" class="glass-card chart-card">
            <Pie v-if="sectionTypes.length" :chartData="sectionTypes" :option="sectionPieOption" height="260px" />
            <a-empty v-else-if="!loading" />
          </a-card>
        </a-col>
      </a-row>

      <a-row :gutter="[16, 16]" class="section">
        <a-col :xs="24" :lg="8">
          <a-card title="知识库" :bordered="false" :loading="loading" class="glass-card table-card">
            <a-table :columns="kbColumns" :data-source="bases" :pagination="false" size="small" row-key="name" />
          </a-card>
        </a-col>
        <a-col :xs="24" :lg="16">
          <a-card title="快捷入口" :bordered="false" class="glass-card entry-card">
            <div class="entries">
              <button
                v-for="item in entries"
                :key="item.title"
                type="button"
                class="entry"
                :style="{ '--entry-color': item.color }"
                @click="go(item.path)"
              >
                <span class="entry-icon"><Icon :icon="item.icon" :size="18" /></span>
                <span class="entry-content">
                  <span class="entry-title">{{ item.title }}</span>
                  <span class="entry-desc">{{ item.desc }}</span>
                </span>
                <Icon class="entry-arrow" icon="ant-design:arrow-right-outlined" :size="14" />
              </button>
            </div>
            <div class="risk-line">
              <span class="risk-summary">隐患识别 <strong>{{ risk.total }}</strong> 次</span>
              <span class="risk-stat risk-ok">成功 {{ risk.success }}</span>
              <span class="risk-stat risk-fail">失败 {{ risk.fail }}</span>
              <a class="risk-link" @click="go('/super/airag/shreport/ShMapDataAdmin?view=aiRisk')">查看识别明细 →</a>
            </div>
          </a-card>
        </a-col>
      </a-row>
    </template>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';
  import Pie from '/@/components/chart/Pie.vue';
  import Bar from '/@/components/chart/Bar.vue';
  import { Icon } from '/@/components/Icon';
  import { message } from 'ant-design-vue';
  import { downloadReport } from '/@/views/super/airag/shreport/ShReportAssistant.api';
  import { AiBoardOverview, getAiBoardOverview, NameValue, ReportRecent } from './api';
  import ReportChapterDrawer from './ReportChapterDrawer.vue';

  const props = withDefaults(defineProps<{ mode?: 'home' | 'work' }>(), { mode: 'home' });
  const isWork = computed(() => props.mode === 'work');
  const router = useRouter();
  const loading = ref(false);
  const data = ref<AiBoardOverview | null>(null);

  const chartColors = ['#2563eb', '#06b6d4', '#8b5cf6', '#f59e0b', '#10b981', '#f43f5e', '#64748b'];
  const chartTooltip = {
    backgroundColor: 'rgba(15, 23, 42, 0.9)',
    borderWidth: 0,
    padding: [8, 12],
    textStyle: { color: '#fff', fontSize: 12 },
  };

  const barOption = {
    tooltip: {
      ...chartTooltip,
      trigger: 'axis',
      axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(59, 130, 246, 0.06)' } },
    },
    grid: { left: 8, right: 8, bottom: 4, top: 28, containLabel: true },
    xAxis: {
      type: 'category',
      axisLabel: { interval: 0, rotate: 28, fontSize: 11, color: '#64748b' },
      axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.35)' } },
      axisTick: { show: false },
    },
    yAxis: {
      type: 'value',
      axisLabel: { color: '#94a3b8', fontSize: 11 },
      axisLine: { show: false },
      axisTick: { show: false },
      splitLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.18)', type: 'dashed' } },
    },
    series: [
      {
        type: 'bar',
        barMaxWidth: 24,
        itemStyle: { borderRadius: [6, 6, 2, 2] },
        emphasis: { itemStyle: { shadowBlur: 12, shadowColor: 'rgba(37, 99, 235, 0.22)' } },
      },
    ],
  };

  // 1/4 宽度下适度放大饼图，标签移到内部，避免外侧标签被卡片裁掉
  const statusPieOption = {
    color: chartColors,
    tooltip: { ...chartTooltip, trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    legend: {
      bottom: 0,
      left: 'center',
      icon: 'circle',
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 12,
      textStyle: { fontSize: 11, color: '#64748b' },
    },
    series: [
      {
        type: 'pie',
        radius: ['48%', '72%'],
        center: ['50%', '44%'],
        avoidLabelOverlap: true,
        itemStyle: { borderColor: 'rgba(255, 255, 255, 0.95)', borderWidth: 3, borderRadius: 6 },
        label: { show: true, position: 'inside', formatter: '{d}%', color: '#fff', fontSize: 12, fontWeight: 600 },
        labelLine: { show: false },
      },
    ],
  };

  const sectionPieOption = {
    color: chartColors,
    tooltip: { ...chartTooltip, trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    legend: {
      type: 'scroll',
      bottom: 0,
      left: 'center',
      icon: 'circle',
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 10,
      textStyle: { fontSize: 11, color: '#64748b' },
      pageIconColor: '#64748b',
      pageTextStyle: { color: '#94a3b8', fontSize: 10 },
    },
    series: [
      {
        type: 'pie',
        radius: ['42%', '66%'],
        center: ['50%', '42%'],
        avoidLabelOverlap: true,
        itemStyle: { borderColor: 'rgba(255, 255, 255, 0.95)', borderWidth: 3, borderRadius: 6 },
        label: { show: false },
        labelLine: { show: false },
        emphasis: { scale: true, scaleSize: 4 },
      },
    ],
  };

  const keyword = ref('');
  const drawerOpen = ref(false);
  const activeReport = ref<ReportRecent | null>(null);
  const reportPagination = reactive({ current: 1, pageSize: 8, showSizeChanger: false });
  const reportColumns = [
    { title: '序号', key: 'index', width: 50, align: 'center', fixed: 'left' },
    { title: '流域', key: 'lymc', ellipsis: true },
    { title: '批次', dataIndex: 'batchNo', width: 130, ellipsis: true },
    { title: '章节', dataIndex: 'chapters', width: 54, align: 'center' },
    { title: '已通过', dataIndex: 'passed', width: 60, align: 'center' },
    { title: '待审核', dataIndex: 'pending', width: 60, align: 'center' },
    { title: '失败', dataIndex: 'failed', width: 50, align: 'center' },
    { title: '更新时间', dataIndex: 'updateTime', width: 130, ellipsis: true },
    { title: '操作', key: 'action', width: 100, align: 'center', fixed: 'right' },
  ];
  const kbColumns = [
    { title: '知识库', dataIndex: 'name', ellipsis: true },
    { title: '文档', dataIndex: 'docCount', width: 80 },
    { title: '状态', dataIndex: 'status', width: 80 },
  ];

  const entries = [
    {
      title: '山洪报告助手',
      desc: '按流域生成调查评价报告',
      path: '/super/airag/shreport/ShReportAssistant',
      icon: 'ant-design:file-text-outlined',
      color: '#2563eb',
    },
    {
      title: '山洪一张图',
      desc: '查看流域、隐患点与防治对象',
      path: '/super/airag/shreport/ShReportOneMap',
      icon: 'ant-design:environment-outlined',
      color: '#0891b2',
    },
    {
      title: 'AI知识库',
      desc: '调查成果与编制规范',
      path: '/super/airag/aiknowledge/AiKnowledgeBaseList',
      icon: 'ant-design:book-outlined',
      color: '#7c3aed',
    },
    {
      title: '识别明细',
      desc: '每次隐患点 AI 识别的留痕',
      path: '/super/airag/shreport/ShMapDataAdmin?view=aiRisk',
      icon: 'ant-design:scan-outlined',
      color: '#f97316',
    },
  ];

  const report = computed(() => data.value?.report);
  const knowledge = computed(() => data.value?.knowledge);
  const map = computed(() => data.value?.map);
  const risk = computed(() => data.value?.aiRisk || { total: 0, success: 0, fail: 0 });
  const recent = computed(() => report.value?.recent || []);
  const filteredReports = computed(() => {
    const q = keyword.value.trim();
    if (!q) {
      return recent.value;
    }
    return recent.value.filter((item) => `${item.lymc || ''} ${item.lybm || ''} ${item.batchNo || ''}`.includes(q));
  });

  // 搜索条件变化时回到第一页，避免停留在空页
  watch(keyword, () => {
    reportPagination.current = 1;
  });

  function onReportTableChange(pagination: any) {
    reportPagination.current = pagination?.current || 1;
  }

  function reportKey(row: ReportRecent) {
    // 资料独立报告任务以 reportId 为主键；旧流域报告继续用批次+流域
    return row.reportId || `${row.batchNo || ''}-${row.lybm || ''}`;
  }

  function openReport(row: ReportRecent) {
    if (!row.batchNo) {
      message.warning('这条记录没有批次号，请刷新后再预览');
      return;
    }
    activeReport.value = row;
    drawerOpen.value = true;
  }

  async function exportReport(row: ReportRecent) {
    if (!row.batchNo && !row.reportId) {
      message.warning('这条记录缺少批次或报告任务，无法导出');
      return;
    }
    try {
      const blob = await downloadReport(row.batchNo, row.lybm || undefined, undefined, row.reportId || undefined);
      const url = window.URL.createObjectURL(new Blob([blob as BlobPart]));
      const link = document.createElement('a');
      link.href = url;
      link.download = `山洪灾害风险隐患调查评价报告_${row.lymc || row.lybm}.docx`;
      link.click();
      window.URL.revokeObjectURL(url);
    } catch (e: any) {
      const text = await e?.response?.data?.text?.();
      message.error(text || '导出失败');
    }
  }
  const bases = computed(() => knowledge.value?.bases || []);
  const reportStatus = computed(() => report.value?.byStatus || []);

  function statusCount(name: string) {
    return reportStatus.value.find((item) => item.name === name)?.value || 0;
  }

  const kpis = computed(() => {
    const m = map.value;
    const r = report.value;
    const k = knowledge.value;
    if (isWork.value) {
      return [
        {
          label: '已生成报告',
          value: n(r?.reportCount),
          foot: '七章都已生成的流域',
          color: '#2563eb',
          icon: 'ant-design:file-done-outlined',
          path: '/super/airag/shreport/ShReportAssistant',
        },
        {
          label: '有正文的流域',
          value: n(r?.watershedCount),
          foot: '至少写过一章',
          color: '#0891b2',
          icon: 'ant-design:cluster-outlined',
        },
        {
          label: '章节',
          value: n(r?.chapterCount),
          foot: `已通过 ${n(statusCount('已通过'))}`,
          color: '#10b981',
          icon: 'ant-design:book-outlined',
        },
        {
          label: '待审核 / 失败',
          value: `${n(statusCount('待审核'))} / ${n(statusCount('失败'))}`,
          foot: '按章节计',
          color: '#f59e0b',
          icon: 'ant-design:audit-outlined',
        },
      ];
    }
    return [
      {
        label: '知识库文档',
        value: n(k?.docCount),
        foot: `${n(k?.baseCount)} 个知识库`,
        color: '#7c3aed',
        icon: 'ant-design:book-outlined',
        path: '/super/airag/aiknowledge/AiKnowledgeBaseList',
      },
      {
        label: '小流域',
        value: n(m?.watershedCount),
        foot: `调查对象 ${n(m?.surveyObjectCount)}`,
        color: '#0891b2',
        icon: 'ant-design:partition-outlined',
      },
      {
        label: '隐患点',
        value: n(m?.hazardCount),
        foot: `识别 ${n(risk.value.total)} 次`,
        color: '#f97316',
        icon: 'ant-design:warning-outlined',
        path: '/super/airag/shreport/ShMapDataAdmin?view=aiRisk',
      },
      {
        label: '防治对象',
        value: n(m?.preventionCount),
        foot: '有空间位置的对象',
        color: '#10b981',
        icon: 'ant-design:safety-outlined',
      },
      {
        label: '断面',
        value: n(m?.sectionCount),
        foot: `测点 ${n((m?.crossPointCount || 0) + (m?.longPointCount || 0))}`,
        color: '#2563eb',
        icon: 'ant-design:line-chart-outlined',
      },
      {
        label: '已生成报告',
        value: n(r?.reportCount),
        foot: '到工作台查看进度',
        color: '#6366f1',
        icon: 'ant-design:file-done-outlined',
        path: '/dashboard/workbench',
      },
    ];
  });

  const hazardTypes = computed(() => topItems(map.value?.hazardByType));
  const preventionTypes = computed(() => topItems(map.value?.preventionByType));
  const sectionTypes = computed(() => topItems(map.value?.sectionByType, 6));

  function n(v?: number) {
    return Number(v || 0).toLocaleString('zh-CN');
  }

  function topItems(map: Record<string, number> | undefined, limit = 8): NameValue[] {
    const items = Object.entries(map || {}).map(([name, value]) => ({ name: name || '未知', value: Number(value) || 0 }));
    items.sort((a, b) => b.value - a.value);
    if (items.length <= limit) {
      return items;
    }
    const head = items.slice(0, limit);
    const rest = items.slice(limit).reduce((sum, item) => sum + item.value, 0);
    if (rest > 0) {
      head.push({ name: '其他', value: rest });
    }
    return head;
  }

  function go(path: string) {
    router.push(path);
  }

  async function load() {
    loading.value = true;
    try {
      data.value = await getAiBoardOverview();
    } finally {
      loading.value = false;
    }
  }

  onMounted(load);
</script>

<style lang="less" scoped>
  .ai-board {
    --glass-bg: linear-gradient(145deg, rgba(255, 255, 255, 0.78), rgba(255, 255, 255, 0.46));
    --glass-border: rgba(255, 255, 255, 0.9);
    --glass-line: rgba(148, 163, 184, 0.17);
    --glass-shadow: 0 22px 46px -30px rgba(37, 99, 235, 0.42), 0 2px 8px rgba(15, 23, 42, 0.04),
      inset 0 1px 0 rgba(255, 255, 255, 0.95);
    --ink: #0f172a;
    --muted: #64748b;
    --ease: cubic-bezier(0.2, 0, 0, 1);

    position: relative;
    isolation: isolate;
    min-height: 100%;
    padding: 24px 24px 32px;
    overflow: hidden;
    color: var(--ink);
    background: radial-gradient(920px 460px at 4% -8%, rgba(59, 130, 246, 0.2), transparent 62%),
      radial-gradient(760px 440px at 96% 4%, rgba(168, 85, 247, 0.14), transparent 64%),
      radial-gradient(680px 420px at 55% 104%, rgba(6, 182, 212, 0.15), transparent 64%),
      linear-gradient(140deg, #f4f8ff 0%, #eef4ff 48%, #f6f4ff 100%);

    // 细网格纹理
    &::before {
      position: absolute;
      inset: 0;
      z-index: 0;
      pointer-events: none;
      content: '';
      background-image: linear-gradient(rgba(37, 99, 235, 0.045) 1px, transparent 1px),
        linear-gradient(90deg, rgba(37, 99, 235, 0.045) 1px, transparent 1px);
      background-size: 32px 32px;
      mask-image: linear-gradient(to bottom, rgba(0, 0, 0, 0.75), transparent 72%);
      -webkit-mask-image: linear-gradient(to bottom, rgba(0, 0, 0, 0.75), transparent 72%);
    }

    > * {
      position: relative;
      z-index: 1;
    }

    .head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 20px;
      margin-bottom: 20px;
    }
    .head-main {
      display: flex;
      align-items: center;
      gap: 14px;
      min-width: 0;
    }
    .hero-mark {
      display: flex;
      flex: none;
      align-items: center;
      justify-content: center;
      width: 48px;
      height: 48px;
      color: #fff;
      background: linear-gradient(135deg, #1d4ed8 0%, #3b82f6 48%, #8b5cf6 100%);
      border-radius: 16px;
      box-shadow: 0 12px 26px -12px rgba(37, 99, 235, 0.65), inset 0 1px 0 rgba(255, 255, 255, 0.4);
    }
    .eyebrow {
      margin-bottom: 4px;
      color: #2563eb;
      font-size: 10px;
      font-weight: 700;
      letter-spacing: 0.18em;
      line-height: 1.2;
    }
    .title {
      margin: 0;
      color: var(--ink);
      font-size: 26px;
      font-weight: 700;
      letter-spacing: -0.02em;
      line-height: 1.18;
      background: linear-gradient(120deg, #0f172a 18%, #1d4ed8 82%);
      -webkit-background-clip: text;
      background-clip: text;
      -webkit-text-fill-color: transparent;
    }
    .sub {
      margin-top: 5px;
      color: var(--muted);
      font-size: 13px;
    }
    .head-actions {
      display: flex;
      flex: none;
      align-items: center;
      gap: 10px;
    }
    .live-chip {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      height: 34px;
      padding: 0 12px;
      color: #475569;
      font-size: 12px;
      font-weight: 500;
      background: rgba(255, 255, 255, 0.58);
      border: 1px solid rgba(255, 255, 255, 0.9);
      border-radius: 999px;
      box-shadow: 0 8px 18px -14px rgba(37, 99, 235, 0.4);
      backdrop-filter: blur(14px) saturate(1.4);
      -webkit-backdrop-filter: blur(14px) saturate(1.4);

      &::before {
        width: 7px;
        height: 7px;
        content: '';
        background: #22c55e;
        border-radius: 50%;
        box-shadow: 0 0 0 4px rgba(34, 197, 94, 0.14);
        animation: aiBoardPulse 2s ease-in-out infinite;
      }
    }
    .refresh-btn {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      height: 36px;
      padding: 0 16px;
      color: #1e3a8a;
      font-weight: 600;
      background: rgba(255, 255, 255, 0.7);
      border: 1px solid rgba(255, 255, 255, 0.92);
      border-radius: 12px;
      box-shadow: 0 10px 20px -14px rgba(37, 99, 235, 0.55), inset 0 1px 0 rgba(255, 255, 255, 0.9);
      backdrop-filter: blur(14px) saturate(1.4);
      -webkit-backdrop-filter: blur(14px) saturate(1.4);
      transition: color 0.2s ease, background-color 0.2s ease, border-color 0.2s ease, transform 0.2s var(--ease);

      &:hover {
        color: #1d4ed8;
        background: rgba(255, 255, 255, 0.96);
        border-color: rgba(147, 197, 253, 0.9);
        transform: translateY(-1px);
      }

      &.ant-btn-loading .refresh-icon {
        display: none;
      }
    }
    .refresh-icon {
      display: inline-flex;
    }
    .section {
      margin-top: 16px;
    }

    .kpi {
      position: relative;
      min-height: 136px;
      padding: 16px 14px 14px;
      overflow: hidden;
      cursor: default;
      background: var(--glass-bg);
      border: 1px solid var(--glass-border);
      border-radius: 20px;
      box-shadow: var(--glass-shadow);
      backdrop-filter: blur(22px) saturate(1.45);
      -webkit-backdrop-filter: blur(22px) saturate(1.45);
      transition: transform 0.25s var(--ease), box-shadow 0.25s var(--ease), border-color 0.25s ease,
        background 0.25s ease;

      &.is-link {
        cursor: pointer;
      }

      &:hover {
        background: linear-gradient(145deg, rgba(255, 255, 255, 0.9), rgba(255, 255, 255, 0.58));
        border-color: rgba(147, 197, 253, 0.92);
        box-shadow: 0 26px 48px -30px rgba(37, 99, 235, 0.55), 0 4px 12px rgba(15, 23, 42, 0.05),
          inset 0 1px 0 rgba(255, 255, 255, 0.98);
        transform: translateY(-4px);
      }

      .kpi-accent {
        position: absolute;
        top: 0;
        right: 14px;
        left: 14px;
        height: 3px;
        content: '';
        background: linear-gradient(90deg, var(--kpi-color), rgba(255, 255, 255, 0));
        border-radius: 0 0 4px 4px;
        opacity: 0.9;
      }

      .kpi-orb {
        position: absolute;
        right: -34px;
        bottom: -46px;
        width: 130px;
        height: 130px;
        pointer-events: none;
        background: radial-gradient(circle, var(--kpi-color), transparent 68%);
        border-radius: 50%;
        opacity: 0.14;
        filter: blur(2px);
        transition: opacity 0.25s ease, transform 0.25s var(--ease);
      }

      &:hover .kpi-orb {
        opacity: 0.2;
        transform: scale(1.1);
      }
    }
    .kpi-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      min-width: 0;
    }
    .kpi-icon {
      display: flex;
      flex: none;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      color: #fff;
      background-color: var(--kpi-color);
      background-image: linear-gradient(140deg, rgba(255, 255, 255, 0.32), rgba(255, 255, 255, 0) 58%);
      border-radius: 10px;
      box-shadow: 0 8px 16px -10px var(--kpi-color);
    }
    .kpi-label {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      color: #475569;
      font-size: 13px;
      font-weight: 600;
      line-height: 1.35;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .kpi-value {
      margin-top: 12px;
      color: var(--ink);
      font-size: 30px;
      font-variant-numeric: tabular-nums;
      font-weight: 700;
      letter-spacing: -0.02em;
      line-height: 1.15;
    }
    .kpi-foot {
      margin-top: 6px;
      color: #7c8aa1;
      font-size: 12px;
      line-height: 1.4;
    }

    .glass-card {
      background: var(--glass-bg);
      border: 1px solid var(--glass-border);
      border-radius: 20px;
      box-shadow: var(--glass-shadow);
      backdrop-filter: blur(22px) saturate(1.45);
      -webkit-backdrop-filter: blur(22px) saturate(1.45);
      transition: transform 0.25s var(--ease), box-shadow 0.25s var(--ease), border-color 0.25s ease;

      &:hover {
        border-color: rgba(147, 197, 253, 0.88);
        box-shadow: 0 26px 48px -30px rgba(37, 99, 235, 0.48), 0 4px 12px rgba(15, 23, 42, 0.04),
          inset 0 1px 0 rgba(255, 255, 255, 0.98);
        transform: translateY(-2px);
      }

      :deep(.ant-card-head) {
        min-height: 54px;
        padding: 0 20px;
        color: var(--ink);
        background: transparent;
        border-bottom: 1px solid var(--glass-line);
      }

      :deep(.ant-card-head-title) {
        padding: 16px 0;
        color: var(--ink);
        font-size: 15px;
        font-weight: 600;
        letter-spacing: 0.01em;

        &::before {
          display: inline-block;
          width: 8px;
          height: 8px;
          margin-right: 8px;
          content: '';
          vertical-align: 1px;
          background: linear-gradient(135deg, #2563eb, #8b5cf6);
          border-radius: 50%;
          box-shadow: 0 0 0 4px rgba(59, 130, 246, 0.1);
        }
      }

      :deep(.ant-card-extra) {
        padding: 16px 0;
      }

      :deep(.ant-card-body) {
        padding: 16px 20px 20px;
      }
    }

    .chart-card {
      :deep(.ant-card-body) {
        padding: 10px 14px 14px;
      }
    }

    .table-card {
      :deep(.ant-table) {
        color: #334155;
        font-size: 13px;
        background: transparent;
      }

      :deep(.ant-table-container) {
        overflow: hidden;
        border-radius: 14px;
      }

      :deep(.ant-table-thead > tr > th) {
        padding: 10px 12px;
        color: #475569;
        font-size: 12px;
        font-weight: 600;
        background: rgba(239, 246, 255, 0.72);
        border-bottom: 1px solid var(--glass-line);

        &::before {
          display: none;
        }
      }

      :deep(.ant-table-tbody > tr > td) {
        padding: 10px 12px;
        color: #334155;
        background: transparent;
        border-bottom: 1px solid rgba(148, 163, 184, 0.12);
      }

      :deep(.ant-table-tbody > tr:last-child > td) {
        border-bottom: 0;
      }

      :deep(.ant-table-tbody > tr.ant-table-row:hover > td),
      :deep(.ant-table-tbody > tr > td.ant-table-cell-row-hover) {
        background: rgba(239, 246, 255, 0.72) !important;
      }

      :deep(.ant-table-placeholder > td) {
        background: transparent !important;
      }

      :deep(.ant-table-cell a) {
        color: #2563eb;
        font-weight: 500;
        transition: color 0.2s ease;

        &:hover {
          color: #1d4ed8;
        }
      }

      :deep(.ant-pagination) {
        margin: 14px 0 0 !important;
      }

      :deep(.ant-pagination .ant-pagination-item-active) {
        background: #2563eb;
        border-color: #2563eb;

        a {
          color: #fff;
        }
      }
    }

    .report-tools {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 10px 12px;
      margin-bottom: 14px;
    }
    .report-search {
      width: 240px;
      max-width: 100%;

      :deep(.ant-input-affix-wrapper) {
        padding: 6px 12px;
        background: rgba(255, 255, 255, 0.72);
        border-color: rgba(148, 163, 184, 0.26);
        border-radius: 12px;
        box-shadow: none;
        transition: border-color 0.2s ease, box-shadow 0.2s ease, background-color 0.2s ease;
      }

      :deep(.ant-input-affix-wrapper:hover),
      :deep(.ant-input-affix-wrapper-focused) {
        background: rgba(255, 255, 255, 0.92);
        border-color: rgba(59, 130, 246, 0.55);
        box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.1);
      }

      :deep(.ant-input) {
        color: #334155;
        background: transparent;
      }
    }
    .report-link {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      color: #2563eb;
      font-size: 13px;
      font-weight: 600;
      white-space: nowrap;
      transition: color 0.2s ease;

      span {
        transition: transform 0.2s var(--ease);
      }

      &:hover {
        color: #1d4ed8;

        span {
          transform: translateX(3px);
        }
      }
    }

    .entries {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 12px;
    }
    .entry {
      display: flex;
      align-items: center;
      gap: 12px;
      width: 100%;
      padding: 14px;
      color: inherit;
      font: inherit;
      text-align: left;
      cursor: pointer;
      background: linear-gradient(135deg, rgba(255, 255, 255, 0.72), rgba(255, 255, 255, 0.38));
      border: 1px solid rgba(255, 255, 255, 0.88);
      border-radius: 16px;
      box-shadow: 0 2px 8px rgba(15, 23, 42, 0.03);
      transition: transform 0.22s var(--ease), border-color 0.22s ease, box-shadow 0.22s ease,
        background-color 0.22s ease;

      &:hover {
        background: rgba(255, 255, 255, 0.86);
        border-color: rgba(147, 197, 253, 0.86);
        box-shadow: 0 16px 28px -20px rgba(37, 99, 235, 0.55);
        transform: translateY(-3px);
      }
    }
    .entry-icon {
      display: flex;
      flex: none;
      align-items: center;
      justify-content: center;
      width: 40px;
      height: 40px;
      color: #fff;
      background-color: var(--entry-color);
      background-image: linear-gradient(140deg, rgba(255, 255, 255, 0.3), rgba(255, 255, 255, 0) 58%);
      border-radius: 12px;
      box-shadow: 0 10px 18px -12px var(--entry-color);
    }
    .entry-content {
      display: flex;
      flex: 1;
      flex-direction: column;
      gap: 3px;
      min-width: 0;
    }
    .entry-title {
      color: var(--ink);
      font-size: 14px;
      font-weight: 600;
    }
    .entry-desc {
      overflow: hidden;
      color: var(--muted);
      font-size: 12px;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .entry-arrow {
      flex: none;
      color: #94a3b8;
      transition: color 0.22s ease, transform 0.22s var(--ease);
    }
    .entry:hover .entry-arrow {
      color: var(--entry-color);
      transform: translateX(3px);
    }

    .risk-line {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 14px;
      margin-top: 14px;
      padding: 12px 14px;
      color: #475569;
      font-size: 13px;
      background: linear-gradient(120deg, rgba(239, 246, 255, 0.82), rgba(245, 243, 255, 0.58));
      border: 1px solid rgba(191, 219, 254, 0.62);
      border-radius: 14px;
    }
    .risk-summary strong {
      color: var(--ink);
      font-size: 15px;
    }
    .risk-stat {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      font-size: 12px;
      font-weight: 500;

      &::before {
        width: 6px;
        height: 6px;
        content: '';
        border-radius: 50%;
      }
    }
    .risk-ok {
      color: #047857;

      &::before {
        background: #10b981;
      }
    }
    .risk-fail {
      color: #be123c;

      &::before {
        background: #f43f5e;
      }
    }
    .risk-link {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      margin-left: auto;
      color: #2563eb;
      font-size: 13px;
      font-weight: 600;
      white-space: nowrap;
      transition: color 0.2s ease;

      &:hover {
        color: #1d4ed8;
      }
    }

    @keyframes aiBoardPulse {
      0%,
      100% {
        box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.14);
      }
      50% {
        box-shadow: 0 0 0 6px rgba(34, 197, 94, 0.04);
      }
    }

    @media (max-width: 768px) {
      padding: 16px 12px 24px;

      .head {
        flex-direction: column;
        align-items: flex-start;
        gap: 12px;
      }
      .head-actions {
        justify-content: space-between;
        width: 100%;
      }
      .hero-mark {
        width: 42px;
        height: 42px;
        border-radius: 13px;
      }
      .title {
        font-size: 22px;
      }
      .kpi {
        min-height: 120px;
        padding: 15px 14px 13px;
        border-radius: 16px;
      }
      .kpi-value {
        font-size: 25px;
      }
      .glass-card {
        border-radius: 16px;

        :deep(.ant-card-head) {
          padding: 0 14px;
        }

        :deep(.ant-card-body) {
          padding: 14px;
        }
      }
      .entries {
        grid-template-columns: 1fr;
      }
      .report-search {
        width: 100%;
      }
      .report-link {
        justify-content: flex-end;
      }
      .risk-link {
        margin-left: 0;
      }
      .risk-line {
        gap: 8px 12px;
      }
    }

    @media (max-width: 480px) {
      padding: 12px 10px 20px;

      .head-main {
        gap: 10px;
      }
      .live-chip {
        display: none;
      }
      .head-actions {
        justify-content: flex-end;
      }
      .kpi-top {
        gap: 8px;
      }
      .kpi-icon {
        width: 30px;
        height: 30px;
        border-radius: 9px;
      }
      .kpi-label {
        font-size: 12px;
      }
      .kpi-value {
        margin-top: 10px;
        font-size: 22px;
      }
      .kpi-foot {
        font-size: 11px;
      }
      .entry {
        padding: 12px;
        border-radius: 14px;
      }
    }

    @media (prefers-reduced-motion: reduce) {
      .kpi,
      .glass-card,
      .entry,
      .entry-arrow,
      .refresh-btn {
        transition: none;
      }
      .live-chip::before {
        animation: none;
      }
    }
  }
</style>
