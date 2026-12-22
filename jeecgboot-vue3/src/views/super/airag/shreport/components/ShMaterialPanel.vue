<template>
  <div class="mat-panel">
    <!-- 资料独立报告任务头部：报告名可编辑、模式徽标、新建/切换任务、可选关联流域 -->
    <div class="mat-task-bar">
      <div class="mt-row">
        <span class="mws-label">当前资料报告</span>
        <a-input
          v-model:value="taskNameInput"
          class="mt-name"
          size="small"
          placeholder="报告名称（可编辑，如：北川河020小流域）"
          allow-clear
          @pressEnter="saveTaskMeta"
        />
        <a-button size="small" class="mt-save" :loading="savingMeta" @click="saveTaskMeta">保存</a-button>
        <span class="mt-mode" :class="reportMode === 'hybrid' ? 'hybrid' : 'material'">
          {{ reportMode === 'hybrid' ? `已关联流域：${boundWatershed?.lymc || boundWatershed?.lybm || ''}（可选）` : '资料独立模式' }}
        </span>
        <span v-if="reportId" class="mt-id" :title="reportId">任务 {{ reportId }}</span>
      </div>
      <div class="mt-row mt-meta">
        <span class="mt-field">
          区县
          <a-input v-model:value="countyInput" class="mt-mini" size="small" placeholder="如：大通" @blur="saveTaskMeta" />
        </span>
        <span class="mt-field">
          年度
          <a-input v-model:value="yearInput" class="mt-mini" size="small" placeholder="如：2025" @blur="saveTaskMeta" />
        </span>
        <a-button size="small" class="mt-new" @click="onCreateTask">新建资料报告</a-button>
        <a-select
          v-if="reportTasks.length > 1"
          :value="reportId || undefined"
          class="mt-switch"
          size="small"
          placeholder="切换资料报告"
          :options="taskOptions"
          @change="onSwitchTask"
        />
        <a-auto-complete
          v-model:value="wsLinkInput"
          :options="wsOptions"
          class="mws-input"
          size="small"
          placeholder="可选关联一张图流域（如：北川河020小流域）"
          allow-clear
        />
        <a-button size="small" :loading="linking" @click="onLinkWatershed">关联流域</a-button>
        <a-button v-if="reportMode === 'hybrid'" size="small" @click="onUnlinkWatershed">取消关联</a-button>
      </div>
      <div v-if="!reportId" class="mt-hint">未创建资料报告任务：首次上传资料会自动创建任务，无需先绑定流域。</div>
    </div>

    <div class="mat-toolbar">
      <a-upload :accept="materialAccept" :show-upload-list="false" :multiple="true" :custom-request="onUpload">
        <a-button type="primary" class="mat-upload" :loading="uploading">
          <template #icon><UploadOutlined /></template>
          上传资料
        </a-button>
      </a-upload>
      <a-button class="mat-refresh" :loading="loading" @click="reload">
        <template #icon><ReloadOutlined /></template>
        刷新
      </a-button>
      <span class="mat-hint">Excel / PDF / Word / 图片，单文件 ≤ 50MB；上传后自动解析并识别报告名</span>
      <span v-if="rows.length" class="mat-count">共 {{ rows.length }} 份</span>
      <a-button class="mat-analyze" :loading="analyzing" :disabled="!rows.some((r) => r.parseStatus === 'ready')" @click="runAnalyze">
        <template #icon><ExperimentOutlined /></template>
        分析资料
      </a-button>
      <a-button
        type="primary"
        class="mat-generate"
        :loading="unifiedChatState.generating"
        :disabled="!readyCount || unifiedChatState.generating"
        @click="generateFromMaterials"
      >
        <template #icon><RobotOutlined /></template>
        根据资料生成报告
      </a-button>
    </div>

    <div v-if="analysis?.coverage" class="mat-analysis">
      <div class="ma-head">
        <span class="ma-title">资料覆盖度</span>
        <span class="ma-sum">{{ analysis.coverage.summary }}</span>
      </div>
      <div class="ma-chapters">
        <span
          v-for="c in analysis.coverage.chapters || []"
          :key="c.chapterNo"
          class="ma-ch"
          :class="{ gap: !c.evidenceCount && !c.tableCount }"
          :title="coverageTitle(c)"
        >
          {{ c.chapterNo }}章 · {{ c.evidenceCount }}条<template v-if="c.tableCount"> · 表{{ c.tableCount }}张</template>
        </span>
      </div>
      <div v-if="analysis.coverage.conflicts?.length" class="ma-conflict">
        发现 {{ analysis.coverage.conflicts.length }} 处资料与实测数据包疑似冲突，写作时按「以此为准 / 数据包优先」规则处理。
      </div>
    </div>

    <div v-if="!rows.length && !loading" class="mat-empty">
      <div class="empty-icon"><InboxOutlined /></div>
      <div class="empty-title">还没有上传资料</div>
      <div class="empty-desc">
        直接上传报告用表 Excel、历史山洪调查 Word、PDF 或图片即可；Agent 会自动识别报告名称/流域名称/区县/年度并解析资料，无需先绑定一张图流域。
      </div>
    </div>

    <div v-else class="mat-grid">
      <div v-for="row in rows" :key="row.id" class="mat-card">
        <div class="mat-head">
          <div class="mat-file-ic" :class="fileKind(row.fileName)">
            <component :is="fileIcon(row.fileName)" />
          </div>
          <div class="mat-file-main">
            <div class="mat-name" :title="row.fileName">{{ row.fileName }}</div>
            <div class="mat-meta">
              <span v-if="sizeText(row.fileSize)" class="mat-size">{{ sizeText(row.fileSize) }}</span>
              <span class="mat-st" :class="row.parseStatus">{{ statusText(row.parseStatus) }}</span>
            </div>
          </div>
        </div>

        <div v-if="row.failReason" class="mat-fail">{{ row.failReason }}</div>
        <div v-if="row.contentSummary" class="mat-sum" :title="row.contentSummary">{{ row.contentSummary }}</div>

        <div class="mat-tags">
          <a-select v-model:value="row.category" size="small" class="mat-category" @change="saveRow(row)">
            <a-select-option value="基础数据">基础数据</a-select-option>
            <a-select-option value="历史山洪调查">历史山洪调查</a-select-option>
            <a-select-option value="现场照片图纸">现场照片图纸</a-select-option>
            <a-select-option value="其他">其他</a-select-option>
          </a-select>
          <span class="mat-tag-label">章节</span>
          <a-checkbox-group :value="chaptersOf(row)" @change="(v) => onChapters(row, v)">
            <a-checkbox v-for="n in 7" :key="n" :value="String(n)">{{ n }}</a-checkbox>
          </a-checkbox-group>
          <a-checkbox :checked="!!row.dataOverride" @change="(e) => onOverride(row, e.target.checked)">以此为准</a-checkbox>
        </div>

        <div class="mat-actions">
          <a-button size="small" type="text" @click="preview(row)">
            <template #icon><EyeOutlined /></template>
            预览
          </a-button>
          <a-button size="small" type="text" :loading="reparsing === row.id" @click="reparse(row)">
            <template #icon><RedoOutlined /></template>
            重新解析
          </a-button>
          <a-button size="small" type="text" danger @click="remove(row)">
            <template #icon><DeleteOutlined /></template>
            删除
          </a-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
  import type { Component } from 'vue';
  import { message, Modal } from 'ant-design-vue';
  import {
    DeleteOutlined,
    ExperimentOutlined,
    EyeOutlined,
    RobotOutlined,
    FileExcelOutlined,
    FileImageOutlined,
    FilePdfOutlined,
    FileTextOutlined,
    FileWordOutlined,
    InboxOutlined,
    RedoOutlined,
    ReloadOutlined,
    UploadOutlined,
  } from '@ant-design/icons-vue';
  import {
    analyzeMaterials,
    deleteMaterial,
    getMaterialAnalysis,
    IMaterial,
    IMaterialAnalysis,
    listMaterials,
    materialAccept,
    previewMaterialBlob,
    reparseMaterial,
    updateMaterial,
    uploadMaterial,
  } from '../ShReportAssistant.api';
  import { useReportSession } from '../useReportSession';
  import { onReportEvent } from '../reportEventBus';
  import { sendUnifiedRouteAction, unifiedChatState } from '../unifiedChatBridge';

  defineOptions({ name: 'ShMaterialPanel' });

  const {
    conversationId,
    boundWatershed,
    batchNo,
    reportId,
    reportName,
    reportMode,
    activeBatchNo,
    reportTask,
    reportTasks,
    watersheds,
    loadCurrentReportTask,
    loadReportTasks,
    ensureMaterialTask,
    createMaterialTask,
    switchReportTaskById,
    updateMaterialTask,
    linkTaskWatershed,
    unlinkTaskWatershed,
  } = useReportSession();

  const taskNameInput = ref(reportName.value || '');
  const countyInput = ref('');
  const yearInput = ref('');
  const wsLinkInput = ref('');
  const savingMeta = ref(false);
  const linking = ref(false);
  const wsOptions = computed(() =>
    (watersheds.value || []).map((w: any) => ({
      value: w.wsnm || w.wscd,
      label: `${w.wsnm || w.wscd}（${w.wscd}）`,
    }))
  );
  const taskOptions = computed(() =>
    (reportTasks.value || []).map((t) => ({
      value: t.reportId,
      label: `${t.reportName || t.reportId}（${t.reportId}）`,
    }))
  );
  const rows = ref<IMaterial[]>([]);
  const loading = ref(false);
  const uploading = ref(false);
  const analyzing = ref(false);
  const reparsing = ref<number | null>(null);
  const analysis = ref<IMaterialAnalysis | null>(null);
  const readyCount = computed(() => rows.value.filter((r) => r.parseStatus === 'ready').length);
  let timer: ReturnType<typeof setInterval> | null = null;
  let stopBus: (() => void) | null = null;

  /** 按扩展名区分文件类型，给卡片一个可辨识的图标底色 */
  function fileKind(name?: string) {
    const ext = (name || '').split('.').pop()?.toLowerCase() || '';
    if (['xls', 'xlsx', 'csv'].includes(ext)) {
      return 'excel';
    }
    if (ext === 'pdf') {
      return 'pdf';
    }
    if (['doc', 'docx'].includes(ext)) {
      return 'word';
    }
    if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp'].includes(ext)) {
      return 'image';
    }
    return 'file';
  }

  const FILE_ICONS: Record<string, Component> = {
    excel: FileExcelOutlined,
    pdf: FilePdfOutlined,
    word: FileWordOutlined,
    image: FileImageOutlined,
    file: FileTextOutlined,
  };

  function fileIcon(name?: string) {
    return FILE_ICONS[fileKind(name)];
  }

  function coverageTitle(c: any) {
    const tables = (c.tables || []).map((t: any) => t.title || t.key).join('、');
    return [c.gapText, tables, (c.files || []).join('、')].filter(Boolean).join('\n');
  }

  async function reload() {
    const rid = reportId.value || undefined;
    const lybm = !rid ? boundWatershed.value?.lybm : undefined;
    if (!rid && !lybm) {
      rows.value = [];
      analysis.value = null;
      return;
    }
    loading.value = true;
    try {
      rows.value = (await listMaterials(conversationId.value, lybm, batchNo.value, rid)) || [];
    } catch {
      message.error('资料列表加载失败');
    } finally {
      loading.value = false;
    }
    // 资料解析完成后后端会自动识别报告名/区县/年度，回填当前任务
    if (rid && !unifiedChatState.reportName && typeof loadCurrentReportTask === 'function') {
      try {
        await loadCurrentReportTask();
      } catch {
        // 忽略任务名称回填失败
      }
    }
    await reloadAnalysis();
  }

  async function reloadAnalysis() {
    const rid = reportId.value || undefined;
    const lybm = !rid ? boundWatershed.value?.lybm : undefined;
    if (!rid && !lybm) {
      analysis.value = null;
      return;
    }
    try {
      analysis.value = await getMaterialAnalysis(conversationId.value, lybm, batchNo.value, rid);
    } catch {
      // 分析快照失败不阻塞资料面板
    }
  }

  async function ensureConversationId() {
    if (conversationId.value) {
      return conversationId.value;
    }
    const { ensureUnifiedConversation } = await import('../unifiedChatBridge');
    return ensureUnifiedConversation();
  }

  async function runAnalyze() {
    if (!reportId.value && !boundWatershed.value?.lybm) {
      try {
        await ensureMaterialTask(taskNameInput.value.trim() || undefined);
      } catch (e: any) {
        message.warning(e?.message || '请先上传资料创建资料报告任务');
        return;
      }
    }
    analyzing.value = true;
    try {
      const lybm = reportId.value ? undefined : boundWatershed.value?.lybm;
      const lymc = reportId.value ? reportName.value : boundWatershed.value?.lymc;
      const res = await analyzeMaterials({
        conversationId: conversationId.value,
        reportId: reportId.value || undefined,
        lybm,
        lymc,
        batchNo: reportId.value ? activeBatchNo.value || batchNo.value : batchNo.value,
        modelId: unifiedChatState.modelId || undefined,
        thought: unifiedChatState.thoughtLevel || undefined,
      });
      analysis.value = res;
      message.success('资料分析完成');
      await reload();
    } catch (e: any) {
      message.error(e?.message || '资料分析失败');
    } finally {
      analyzing.value = false;
    }
  }

  function confirmAsync(opts: { title: string; content: string; okText?: string; cancelText?: string }): Promise<boolean> {
    return new Promise((resolve) => {
      Modal.confirm({
        title: opts.title,
        content: opts.content,
        okText: opts.okText || '确定',
        cancelText: opts.cancelText || '取消',
        onOk: () => resolve(true),
        onCancel: () => resolve(false),
      });
    });
  }

  async function generateFromMaterials() {
    if (!readyCount.value) {
      message.warning('请先上传资料并等待解析完成');
      return;
    }
    // 旧流域模式（已绑定流域且无资料任务）保持兼容；其余走资料独立报告任务
    let useTask = !!reportId.value;
    if (!useTask && !(boundWatershed.value?.lybm && reportMode.value === 'watershed')) {
      try {
        await ensureMaterialTask(taskNameInput.value.trim() || undefined);
        useTask = true;
      } catch (e: any) {
        message.error(e?.message || '无法创建资料报告任务');
        return;
      }
    }
    const displayName = useTask
      ? reportName.value || taskNameInput.value.trim() || '资料报告'
      : boundWatershed.value?.lymc || '当前流域';
    const ok = await confirmAsync({
      title: useTask ? '确认生成资料报告' : '确认报告流域',
      content: useTask
        ? `将根据《${displayName}》已上传的资料生成 7 章报告，事实全部来自上传资料，缺失数据写「暂无调查数据」。`
        : `将根据当前绑定流域「${boundWatershed.value?.lymc}」的资料生成报告。如果资料不属于该流域，请先新建资料报告任务后上传。`,
      okText: '开始生成',
      cancelText: '取消',
    });
    if (!ok) {
      return;
    }
    if (rows.value.some((r) => r.parseStatus === 'pending' || r.parseStatus === 'parsing')) {
      message.info('部分资料仍在解析中，本次只使用已解析资料');
    }
    try {
      let cid = await ensureConversationId();
      message.success('已开始根据资料生成报告，正在分析资料与覆盖度…');
      const routeArgs: Record<string, any> = { action: 'generate_from_materials' };
      if (useTask) {
        routeArgs.reportId = reportId.value;
        routeArgs.reportName = displayName;
        routeArgs.batchNo = activeBatchNo.value || batchNo.value || undefined;
        if (reportMode.value === 'hybrid' && boundWatershed.value?.lybm) {
          routeArgs.watershedCode = boundWatershed.value.lybm;
          routeArgs.watershed = boundWatershed.value.lymc;
        }
      } else {
        routeArgs.watershed = boundWatershed.value?.lymc;
        routeArgs.watershedCode = boundWatershed.value?.lybm;
      }
      sendUnifiedRouteAction(cid, 'flood_report_agent', routeArgs, `根据上传的资料生成${displayName}的报告`).catch((e: any) => {
        message.error(e?.message || '启动资料报告生成失败');
      });
    } catch (e: any) {
      message.error(e?.message || '启动资料报告生成失败');
    }
  }

  async function onUpload(req: any) {
    uploading.value = true;
    try {
      const cid = await ensureConversationId();
      let rid = reportId.value || undefined;
      let lybm = rid ? undefined : boundWatershed.value?.lybm;
      let lymc = rid ? undefined : boundWatershed.value?.lymc;
      // 旧流域模式（已绑定流域且无资料任务）沿用旧路径；否则自动创建/使用资料报告任务
      if (!rid && !(lybm && reportMode.value === 'watershed')) {
        await ensureMaterialTask(taskNameInput.value.trim() || undefined);
        rid = reportId.value || undefined;
        lybm = undefined;
        lymc = undefined;
      }
      const res: any = await uploadMaterial(req.file, cid, rid, lybm, lymc, rid ? activeBatchNo.value || batchNo.value : batchNo.value);
      req.onSuccess?.({});
      if (res?.reportName) {
        unifiedChatState.reportName = res.reportName;
        taskNameInput.value = res.reportName;
      }
      message.success('已上传，正在解析');
      await reload();
    } catch (e: any) {
      req.onError?.(e);
      message.error(e?.message || '上传失败');
    } finally {
      uploading.value = false;
    }
  }

  function chaptersOf(row: IMaterial) {
    return String(row.chapterNos || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
  }

  async function saveRow(row: IMaterial) {
    await updateMaterial({
      id: row.id,
      conversationId: conversationId.value,
      reportId: reportId.value || undefined,
      category: row.category,
      chapterNos: row.chapterNos,
      dataOverride: !!row.dataOverride,
    });
  }

  async function onChapters(row: IMaterial, vals: any) {
    row.chapterNos = (vals as string[]).sort().join(',');
    await saveRow(row);
  }

  async function onOverride(row: IMaterial, on: boolean) {
    row.dataOverride = on ? 1 : 0;
    await saveRow(row);
  }

  async function reparse(row: IMaterial) {
    reparsing.value = row.id;
    try {
      await reparseMaterial(row.id, conversationId.value, reportId.value || undefined);
      message.success('已提交重新解析');
      await reload();
    } catch {
      message.error('重新解析失败');
    } finally {
      reparsing.value = null;
    }
  }

  async function remove(row: IMaterial) {
    await deleteMaterial(row.id, conversationId.value, reportId.value || undefined);
    await reload();
  }

  async function preview(row: IMaterial) {
    try {
      const blob = (await previewMaterialBlob(row.id, conversationId.value, reportId.value || undefined)) as Blob;
      const url = URL.createObjectURL(blob);
      const ext = (row.ext || '').toLowerCase();
      // Office 文档浏览器无法内联预览，直接用 <a download> 打开/下载；
      // 该方式在内置浏览器中也可靠，避免 window.open 被拦截导致“无反应”。
      const inlineExt = ['pdf', 'txt', 'md', 'jpg', 'jpeg', 'png', 'webp', 'bmp', 'gif'];
      const link = document.createElement('a');
      link.href = url;
      link.download = row.fileName || `material.${ext || 'bin'}`;
      if (inlineExt.includes(ext)) {
        // 图片/PDF/文本尝试新标签预览
        link.target = '_blank';
        link.removeAttribute('download');
      }
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch {
      message.error('预览失败');
    }
  }

  async function saveTaskMeta() {
    const name = (taskNameInput.value || '').trim();
    const county = (countyInput.value || '').trim();
    const yearText = (yearInput.value || '').trim();
    if (!reportId.value) {
      if (name) {
        try {
          await ensureMaterialTask(name);
          message.success('已创建资料报告任务');
        } catch (e: any) {
          message.error(e?.message || '创建任务失败');
        }
      }
      return;
    }
    const patch: any = {};
    if (name && name !== (reportName.value || '')) {
      patch.reportName = name;
    }
    if (county && county !== (reportTask.value?.countyName || '')) {
      patch.countyName = county;
    }
    if (yearText && !Number.isNaN(Number(yearText)) && Number(yearText) !== reportTask.value?.surveyYear) {
      patch.surveyYear = Number(yearText);
    }
    if (!Object.keys(patch).length) {
      return;
    }
    savingMeta.value = true;
    try {
      const task = await updateMaterialTask(patch);
      taskNameInput.value = task?.reportName || name;
      countyInput.value = task?.countyName || county;
      yearInput.value = task?.surveyYear ? String(task.surveyYear) : yearText;
      message.success('已保存报告信息');
    } catch (e: any) {
      message.error(e?.message || '保存失败');
    } finally {
      savingMeta.value = false;
    }
  }

  async function onCreateTask() {
    const ok = await confirmAsync({
      title: '新建资料报告',
      content: '将新建一个独立的资料报告任务，当前任务的资料与章节仍保留，可随时切换回来。',
      okText: '新建',
      cancelText: '取消',
    });
    if (!ok) {
      return;
    }
    try {
      await createMaterialTask();
      taskNameInput.value = reportName.value || '';
      countyInput.value = '';
      yearInput.value = '';
      message.success('已新建资料报告任务');
      await loadReportTasks();
      await reload();
    } catch (e: any) {
      message.error(e?.message || '新建任务失败');
    }
  }

  async function onSwitchTask(rid: string) {
    if (!rid || rid === reportId.value) {
      return;
    }
    try {
      await switchReportTaskById(rid);
      taskNameInput.value = reportName.value || '';
      countyInput.value = reportTask.value?.countyName || '';
      yearInput.value = reportTask.value?.surveyYear ? String(reportTask.value.surveyYear) : '';
      message.success('已切换资料报告任务');
      await loadReportTasks();
      await reload();
    } catch (e: any) {
      message.error(e?.message || '切换任务失败');
    }
  }

  async function onLinkWatershed() {
    const input = (wsLinkInput.value || '').trim();
    if (!input && !boundWatershed.value?.lybm) {
      message.warning('请输入或选择要关联的一张图流域');
      return;
    }
    try {
      if (!reportId.value) {
        await ensureMaterialTask(taskNameInput.value.trim() || undefined);
      }
      linking.value = true;
      await linkTaskWatershed(input || boundWatershed.value!.lybm);
      wsLinkInput.value = '';
      message.success('已关联一张图流域（hybrid 模式）');
      await reload();
    } catch (e: any) {
      message.error(e?.message || '关联流域失败');
    } finally {
      linking.value = false;
    }
  }

  async function onUnlinkWatershed() {
    try {
      await unlinkTaskWatershed();
      message.success('已取消关联，恢复资料独立模式');
      await reload();
    } catch (e: any) {
      message.error(e?.message || '取消关联失败');
    }
  }

  function statusText(s?: string) {
    if (s === 'ready') return '已解析';
    if (s === 'parsing') return '解析中';
    if (s === 'failed') return '失败';
    return '等待解析';
  }

  function sizeText(n?: number) {
    if (!n) return '';
    if (n < 1024) return n + ' B';
    if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB';
    return (n / 1024 / 1024).toFixed(1) + ' MB';
  }

  watch(
    () => [reportId.value, conversationId.value, boundWatershed.value?.lybm],
    () => {
      reload();
    }
  );

  watch(
    () => [reportTask.value, reportName.value],
    () => {
      const task = reportTask.value;
      if (task) {
        taskNameInput.value = task.reportName || reportName.value || '';
        countyInput.value = task.countyName || '';
        yearInput.value = task.surveyYear ? String(task.surveyYear) : '';
      } else {
        taskNameInput.value = reportName.value || '';
      }
    },
    { immediate: true }
  );

  onMounted(async () => {
    try {
      if (conversationId.value && !reportId.value && typeof loadCurrentReportTask === 'function') {
        await loadCurrentReportTask();
      }
      if (conversationId.value && typeof loadReportTasks === 'function') {
        await loadReportTasks();
      }
    } catch {
      // 忽略任务恢复失败
    }
    await reload();
    stopBus = onReportEvent((evt) => {
      if (!evt) {
        return;
      }
      if (evt.type === 'materialAnalysis' && evt.payload) {
        analysis.value = { ...(analysis.value || {}), coverage: evt.payload };
      } else if (evt.type === 'refresh') {
        reload();
      } else if (evt.type === 'task' && evt.payload) {
        const t = evt.payload;
        taskNameInput.value = t.reportName || taskNameInput.value;
      }
    });
    timer = setInterval(() => {
      if (rows.value.some((r) => r.parseStatus === 'pending' || r.parseStatus === 'parsing')) {
        reload();
      }
    }, 2500);
  });
  onUnmounted(() => {
    if (timer) clearInterval(timer);
    if (stopBus) stopBus();
  });
</script>

<style lang="less" scoped>
  .mat-panel {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-height: 0;
    padding: 12px 16px 18px;
  }

  .mat-task-bar {
    display: flex;
    flex: 0 0 auto;
    flex-direction: column;
    gap: 8px;
    padding: 10px 12px;
    margin-bottom: 10px;
    background: rgba(255, 255, 255, 0.86);
    border: 1px solid rgba(23, 43, 99, 0.08);
    border-radius: 12px;

    .mt-row {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      align-items: center;
    }

    .mws-label {
      font-size: 12px;
      color: #98a2b3;
      white-space: nowrap;
    }

    .mt-name {
      width: 260px;
    }

    .mt-mode {
      padding: 1px 10px;
      font-size: 11px;
      line-height: 20px;
      border-radius: 999px;
      white-space: nowrap;

      &.material {
        color: #0f766e;
        background: #ecfdf5;
        border: 1px solid #a7f3d0;
      }

      &.hybrid {
        color: #1d4ed8;
        background: #eff6ff;
        border: 1px solid #bfdbfe;
      }
    }

    .mt-id {
      font-size: 11px;
      color: #98a2b3;
      white-space: nowrap;
    }

    .mt-field {
      display: inline-flex;
      gap: 4px;
      align-items: center;
      font-size: 12px;
      color: #667085;
    }

    .mt-mini {
      width: 90px;
    }

    .mt-switch {
      width: 240px;
    }

    .mws-input {
      width: 260px;
    }

    .mt-hint {
      font-size: 11px;
      color: #98a2b3;
    }
  }

  .mat-toolbar {
    display: flex;
    flex: 0 0 auto;
    flex-wrap: wrap;
    gap: 10px;
    align-items: center;
    padding: 10px 14px;
    margin-bottom: 14px;
    background: linear-gradient(120deg, rgba(255, 255, 255, 0.92), rgba(239, 246, 255, 0.82));
    border: 1px solid rgba(23, 43, 99, 0.08);
    border-radius: 14px;
    box-shadow: 0 10px 28px -26px rgba(16, 33, 61, 0.5);

    .mat-upload {
      border: 0;
      border-radius: 9px;
      background: linear-gradient(135deg, @primary-color 0%, #2f86f6 100%);
      box-shadow: 0 6px 14px -10px fade(@primary-color, 80%);
    }

    .mat-refresh {
      border-radius: 9px;
    }

    .mat-analyze {
      border-radius: 9px;
    }

    .mat-generate {
      border: 0;
      border-radius: 9px;
      background: linear-gradient(135deg, #0f766e 0%, #14b8a6 100%);
      box-shadow: 0 6px 14px -10px rgba(20, 184, 166, 0.8);

      &.ant-btn-disabled,
      &[disabled],
      &.is-disabled {
        opacity: 1;
        color: #475467;
        background: #e4e7ec;
        box-shadow: none;
        cursor: not-allowed;
      }
    }

    .mat-hint {
      font-size: 12px;
      color: #98a2b3;
    }

    .mat-count {
      margin-left: auto;
      padding: 2px 10px;
      font-size: 12px;
      color: @primary-color;
      background: fade(@primary-color, 8%);
      border-radius: 999px;
      white-space: nowrap;
    }
  }

  .mat-analysis {
    flex: 0 0 auto;
    padding: 10px 14px;
    margin-bottom: 12px;
    background: rgba(255, 255, 255, 0.82);
    border: 1px solid rgba(23, 43, 99, 0.08);
    border-radius: 12px;

    .ma-head {
      display: flex;
      gap: 10px;
      align-items: baseline;
    }

    .ma-title {
      flex: 0 0 auto;
      font-size: 13px;
      font-weight: 600;
      color: rgba(0, 0, 0, 0.85);
    }

    .ma-sum {
      font-size: 12px;
      line-height: 1.6;
      color: #667085;
    }

    .ma-chapters {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-top: 8px;
    }

    .ma-ch {
      padding: 1px 8px;
      font-size: 11px;
      line-height: 20px;
      color: #0f766e;
      background: #ecfdf5;
      border: 1px solid #a7f3d0;
      border-radius: 999px;

      &.gap {
        color: #b45309;
        background: #fffbeb;
        border-color: #fde68a;
      }
    }

    .ma-conflict {
      margin-top: 8px;
      font-size: 12px;
      color: #b45309;
    }
  }

  .mat-empty {
    display: flex;
    flex: 1;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    padding: 40px 20px;

    .empty-icon {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 64px;
      height: 64px;
      margin-bottom: 16px;
      font-size: 28px;
      color: @primary-color;
      background: linear-gradient(135deg, fade(@primary-color, 12%), fade(@primary-color, 4%));
      border: 1px solid fade(@primary-color, 18%);
      border-radius: 20px;
      box-shadow: 0 12px 30px -18px fade(@primary-color, 80%);
    }

    .empty-title {
      margin-bottom: 6px;
      font-size: 15px;
      font-weight: 600;
      color: rgba(0, 0, 0, 0.85);
    }

    .empty-desc {
      max-width: 460px;
      font-size: 12px;
      line-height: 1.7;
      color: #98a2b3;
      text-align: center;
    }
  }

  .mat-grid {
    display: grid;
    flex: 1;
    grid-template-columns: repeat(auto-fill, minmax(380px, 1fr));
    gap: 12px;
    align-content: start;
    min-height: 0;
    overflow-y: auto;
    padding-bottom: 4px;
  }

  .mat-card {
    display: flex;
    flex-direction: column;
    padding: 12px 14px;
    background: rgba(255, 255, 255, 0.88);
    border: 1px solid rgba(23, 43, 99, 0.08);
    border-radius: 14px;
    box-shadow: 0 1px 2px rgba(16, 33, 61, 0.03);
    transition:
      transform 0.18s ease,
      box-shadow 0.18s ease,
      border-color 0.18s ease;

    &:hover {
      border-color: fade(@primary-color, 28%);
      box-shadow: 0 12px 28px -20px rgba(16, 33, 61, 0.45);
      transform: translateY(-1px);
    }
  }

  .mat-head {
    display: flex;
    gap: 10px;
    align-items: center;
  }

  .mat-file-ic {
    display: flex;
    flex: 0 0 38px;
    align-items: center;
    justify-content: center;
    width: 38px;
    height: 38px;
    font-size: 18px;
    border-radius: 10px;
    background: fade(@primary-color, 7%);
    color: @primary-color;

    &.excel {
      color: #217346;
      background: rgba(33, 115, 70, 0.1);
    }

    &.pdf {
      color: #d4380d;
      background: rgba(212, 56, 13, 0.1);
    }

    &.word {
      color: #1d4ed8;
      background: rgba(29, 78, 216, 0.1);
    }

    &.image {
      color: #7c3aed;
      background: rgba(124, 58, 237, 0.1);
    }
  }

  .mat-file-main {
    flex: 1;
    min-width: 0;
  }

  .mat-name {
    overflow: hidden;
    font-size: 13px;
    font-weight: 500;
    color: rgba(0, 0, 0, 0.85);
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  .mat-meta {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-top: 3px;
  }

  .mat-size {
    font-size: 11px;
    color: #98a2b3;
  }

  .mat-st {
    display: inline-flex;
    align-items: center;
    padding: 0 8px;
    font-size: 11px;
    line-height: 18px;
    border-radius: 999px;
    background: #f2f4f7;
    color: #667085;

    &.ready {
      color: #389e0d;
      background: #f6ffed;
    }

    &.parsing,
    &.pending {
      color: #d46b08;
      background: #fff7e6;
    }

    &.failed {
      color: #cf1322;
      background: #fff1f0;
    }
  }

  .mat-fail {
    margin-top: 8px;
    font-size: 12px;
    color: #cf1322;
  }

  .mat-sum {
    display: -webkit-box;
    margin-top: 8px;
    overflow: hidden;
    font-size: 12px;
    line-height: 18px;
    color: #667085;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
  }

  .mat-tags {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    padding-top: 10px;
    margin-top: 10px;
    border-top: 1px dashed rgba(23, 43, 99, 0.08);

    .mat-category {
      width: 130px;
    }

    .mat-tag-label {
      font-size: 12px;
      color: #98a2b3;
    }
  }

  .mat-actions {
    display: flex;
    gap: 2px;
    align-items: center;
    justify-content: flex-end;
    margin-top: 8px;

    .ant-btn {
      border-radius: 8px;
    }
  }
</style>