import { computed, ref, watch } from 'vue';
import { message } from 'ant-design-vue';
import { useUserStore } from '/@/store/modules/user';
import {
  bindModel,
  bindWatershed,
  createConversation,
  createReportTask,
  downloadReport,
  ensureReportTask,
  getAgentModels,
  getChapterList,
  getContext,
  getCurrentReportTask,
  getQcIssues,
  getWatersheds,
  IAgentModel,
  IChapter,
  IQcIssue,
  IReportTask,
  IUsage,
  IWatershed,
  linkReportTaskWatershed,
  listReportTasks,
  switchReportTask,
  unlinkReportTaskWatershed,
  updateReportTask,
} from './ShReportAssistant.api';
import { emitReportEvent, onReportEvent } from './reportEventBus';
import { applyReportContext, normalizeThoughtLevel, unifiedChatState } from './unifiedChatBridge';

export type IChatMsg = any;
export type IKbSource = { docName: string; score?: number };
export type ISession = any;

/**
 * 报告工作台共享上下文（单例）：不再维护本地会话列表/localStorage/PG 合并，
 * 会话 ID 与报告上下文直接来自通用 AI 对话框的统一会话（unifiedChatBridge），
 * 章节/流水线事件通过报告事件总线与统一对话框同步。
 */
function createReportSession() {
  const conversationId = computed({
    get: () => unifiedChatState.conversationId,
    set: (v: string) => {
      unifiedChatState.conversationId = v || '';
    },
  });
  const batchNo = computed({
    get: () => unifiedChatState.batchNo,
    set: (v: string) => {
      unifiedChatState.batchNo = v || '';
    },
  });
  const reportId = computed({
    get: () => unifiedChatState.reportId || '',
    set: (v: string) => {
      unifiedChatState.reportId = v || '';
    },
  });
  const reportName = computed({
    get: () => unifiedChatState.reportName || '',
    set: (v: string) => {
      unifiedChatState.reportName = v || '';
    },
  });
  const reportMode = computed(() => unifiedChatState.reportMode || '');
  const activeBatchNo = computed({
    get: () => unifiedChatState.activeBatchNo || '',
    set: (v: string) => {
      unifiedChatState.activeBatchNo = v || '';
    },
  });
  const reportTask = ref<IReportTask | null>(null);
  const reportTasks = ref<IReportTask[]>([]);
  const boundWatershed = computed(() => {
    if (!unifiedChatState.lybm) {
      return null;
    }
    return { lybm: unifiedChatState.lybm, lymc: unifiedChatState.lymc || unifiedChatState.lybm };
  });
  /** 当前是否资料独立报告任务（material/hybrid） */
  const isMaterialTask = computed(
    () => !!reportId.value || reportMode.value === 'material' || reportMode.value === 'hybrid'
  );

  const modelOptions = ref<IAgentModel[]>([]);
  const currentModelId = computed({
    get: () => unifiedChatState.modelId || undefined,
    set: (v: string | undefined) => {
      unifiedChatState.modelId = v || '';
    },
  });
  const thoughtLevel = computed({
    get: () => unifiedChatState.thoughtLevel || 'off',
    set: (v: string) => {
      unifiedChatState.thoughtLevel = v || 'off';
    },
  });
  const watersheds = ref<IWatershed[]>([]);
  const chapters = ref<IChapter[]>([]);
  const issues = ref<IQcIssue[]>([]);
  const usage = ref<IUsage | null>(null);
  const loading = computed(
    () => unifiedChatState.generating || chapters.value.some((c) => String(c.status).includes('生成中'))
  );

  function applyUsage(u: IUsage | null | undefined) {
    if (u && typeof u === 'object') {
      usage.value = u;
    }
  }

  const issueMap = computed(() => {
    const map: Record<number, IQcIssue[]> = {};
    for (const q of issues.value) {
      (map[q.chapterNo] ||= []).push(q);
    }
    return map;
  });

  function isExportable(ch: IChapter) {
    return !!String(ch.content || '').trim() && ch.status !== '生成中';
  }

  const exportableChapters = computed(() => chapters.value.filter(isExportable));

  const allPassed = computed(
    () => chapters.value.length >= 7 && chapters.value.every((c) => c.status === '已通过')
  );

  const canExport = computed(
    () =>
      !!(reportId.value || boundWatershed.value?.lybm || batchNo.value) && exportableChapters.value.length > 0
  );

  const passedCount = computed(() => chapters.value.filter((c) => c.status === '已通过').length);

  const exporting = ref(false);
  const refreshing = ref(false);
  const exportPickerOpen = ref(false);
  const exportChapterNos = ref<number[]>([]);

  function exportFileName(nos?: number[]) {
    const lymc = currentLymc();
    const bn = batchNo.value ? `_${batchNo.value}` : '';
    if (nos?.length === 1) {
      return `山洪灾害风险隐患调查评价报告_${lymc}_第${nos[0]}章${bn}.docx`;
    }
    if (nos?.length) {
      return `山洪灾害风险隐患调查评价报告_${lymc}_第${nos.join('-')}章${bn}.docx`;
    }
    return `山洪灾害风险隐患调查评价报告_${lymc}${bn}.docx`;
  }

  async function downloadWord(bn: string, lybm: string | undefined, fileName?: string, chapterNos?: number[], rid?: string) {
    const useReportId = rid !== undefined ? rid : reportId.value || undefined;
    const blob = await downloadReport(bn || undefined, lybm || undefined, chapterNos, useReportId);
    const url = window.URL.createObjectURL(new Blob([blob as any]));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName || `山洪灾害风险隐患调查评价报告_${bn || useReportId || lybm}.docx`;
    link.click();
    window.URL.revokeObjectURL(url);
  }

  function openExportPicker() {
    if (!boundWatershed.value?.lybm && !reportId.value && !batchNo.value) {
      message.warning('请先选择流域或创建资料报告');
      return;
    }
    if (!exportableChapters.value.length) {
      message.warning('当前没有可导出的章节内容，请先生成');
      return;
    }
    exportChapterNos.value = exportableChapters.value.map((c) => c.chapterNo);
    exportPickerOpen.value = true;
  }

  async function exportReport(chapterNos?: number[]) {
    if (!boundWatershed.value?.lybm && !reportId.value && !batchNo.value) {
      message.warning('请先选择流域或创建资料报告');
      return;
    }
    const nos = chapterNos && chapterNos.length ? chapterNos : exportableChapters.value.map((c) => c.chapterNo);
    if (!nos.length) {
      message.warning('请至少选择一章');
      return;
    }
    exporting.value = true;
    try {
      await downloadWord(
        batchNo.value || activeBatchNo.value || '',
        boundWatershed.value?.lybm,
        exportFileName(nos),
        nos,
        reportId.value || undefined
      );
      exportPickerOpen.value = false;
    } catch (e: any) {
      const text = await e?.response?.text?.();
      message.error(text || '导出失败');
      throw e;
    } finally {
      exporting.value = false;
    }
  }

  function activeSession() {
    return {
      conversationId: unifiedChatState.conversationId,
      batchNo: unifiedChatState.batchNo,
      title: unifiedChatState.title || '当前对话',
      messages: [],
      updateTime: Date.now(),
      archived: false,
    };
  }

  function formatTime(ts: number) {
    if (!ts) {
      return '';
    }
    const d = new Date(ts);
    const p = (n: number) => String(n).padStart(2, '0');
    return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  }

  /** 从统一会话上下文恢复批次/流域/资料任务/模型/思考模式/用量（切会话/刷新后保持面板联动） */
  async function restoreContext(convId: string) {
    if (!convId) {
      return;
    }
    try {
      const ctx = await getContext(convId);
      if (ctx?.batchNo) {
        unifiedChatState.batchNo = ctx.batchNo;
      }
      if (ctx?.reportId) {
        // 资料独立报告任务上下文
        unifiedChatState.reportId = ctx.reportId;
        unifiedChatState.reportName = ctx.reportName || '';
        unifiedChatState.reportMode =
          ctx.reportMode === 'hybrid' ? 'hybrid' : ctx.reportMode === 'material' ? 'material' : ctx.lybm ? 'hybrid' : 'material';
        unifiedChatState.activeBatchNo = ctx.activeBatchNo || ctx.batchNo || '';
        unifiedChatState.lybm = ctx.lybm || '';
        unifiedChatState.lymc = ctx.lymc || '';
        reportTask.value = {
          reportId: ctx.reportId,
          reportName: ctx.reportName || '',
          mode: unifiedChatState.reportMode,
          reportMode: unifiedChatState.reportMode,
          lybm: ctx.lybm,
          lymc: ctx.lymc,
          activeBatchNo: unifiedChatState.activeBatchNo,
          batchNo: ctx.batchNo || unifiedChatState.activeBatchNo,
          conversationId: convId,
        };
        if (!ctx.lymc) {
          unifiedChatState.lymc = '';
        }
      } else {
        if (ctx?.lybm) {
          applyReportContext({ lybm: ctx.lybm, lymc: ctx.lymc || ctx.wsmc || ctx.lybm, batchNo: ctx.batchNo });
        } else {
          // 新会话没有绑定流域时清掉上一个会话残留的流域，避免跨流域串上下文
          unifiedChatState.lybm = '';
          unifiedChatState.lymc = '';
        }
        // 没有 reportId：清掉旧资料任务字段
        unifiedChatState.reportId = '';
        unifiedChatState.reportName = '';
        unifiedChatState.reportMode = ctx?.lybm ? 'watershed' : '';
        unifiedChatState.activeBatchNo = '';
        reportTask.value = null;
      }
      if (ctx?.thought) {
        unifiedChatState.thoughtLevel = normalizeThoughtLevel(ctx.thought);
      }
      if (ctx?.modelId != null) {
        unifiedChatState.modelId = ctx.modelId || '';
        unifiedChatState.modelLabel = ctx.modelLabel || '';
      }
      applyUsage(ctx?.usage);
    } catch (e) {
      // 上下文恢复失败不阻塞章节面板
    }
  }

  /** 把后端任务响应同步到全局上下文（切换/新建/更新/关联流域后调用） */
  function applyReportTask(task: IReportTask | null | undefined, opts?: { clear?: boolean }) {
    if (!task) {
      return;
    }
    const mode = task.reportMode || task.mode || (task.lybm ? 'hybrid' : 'material');
    const changed = !!unifiedChatState.reportId && unifiedChatState.reportId !== task.reportId;
    reportTask.value = task;
    unifiedChatState.reportId = task.reportId || '';
    unifiedChatState.reportName = task.reportName || '';
    unifiedChatState.reportMode = mode === 'hybrid' ? 'hybrid' : 'material';
    unifiedChatState.activeBatchNo = task.activeBatchNo || task.batchNo || '';
    if (task.activeBatchNo || task.batchNo) {
      unifiedChatState.batchNo = task.activeBatchNo || task.batchNo || '';
    }
    if (mode === 'hybrid' && task.lybm) {
      unifiedChatState.lybm = task.lybm;
      unifiedChatState.lymc = task.lymc || '';
    } else {
      unifiedChatState.lybm = '';
      unifiedChatState.lymc = '';
    }
    if (opts?.clear || changed) {
      chapters.value = [];
      issues.value = [];
    }
    emitReportEvent({ type: 'task', payload: task });
  }

  async function loadReportTasks() {
    if (!conversationId.value || typeof listReportTasks !== 'function') {
      reportTasks.value = [];
      return reportTasks.value;
    }
    try {
      reportTasks.value = (await listReportTasks(conversationId.value)) || [];
    } catch {
      reportTasks.value = [];
    }
    return reportTasks.value;
  }

  async function loadCurrentReportTask() {
    if (!conversationId.value || typeof getCurrentReportTask !== 'function') {
      return null;
    }
    try {
      const task = await getCurrentReportTask(conversationId.value);
      if (task && task.reportId) {
        applyReportTask(task);
        return task;
      }
    } catch {
      // 查询当前任务失败不阻塞工作台
    }
    return null;
  }

  async function ensureConversationForTask() {
    let cid = unifiedChatState.conversationId;
    if (!cid) {
      const { ensureUnifiedConversation } = await import('./unifiedChatBridge');
      cid = await ensureUnifiedConversation();
    }
    return cid;
  }

  async function ensureMaterialTask(name?: string) {
    const cid = await ensureConversationForTask();
    if (typeof ensureReportTask !== 'function') {
      throw new Error('资料报告任务接口不可用');
    }
    const task = await ensureReportTask({ conversationId: cid, reportName: name || undefined });
    applyReportTask(task);
    await loadReportTasks();
    return task;
  }

  async function createMaterialTask(name?: string) {
    const cid = await ensureConversationForTask();
    if (typeof createReportTask !== 'function') {
      throw new Error('资料报告任务接口不可用');
    }
    const task = await createReportTask({ conversationId: cid, reportName: name || undefined });
    applyReportTask(task, { clear: true });
    await loadReportTasks();
    await loadChapters();
    return task;
  }

  async function switchReportTaskById(rid: string) {
    if (!rid) {
      return null;
    }
    const cid = await ensureConversationForTask();
    if (typeof switchReportTask !== 'function') {
      throw new Error('资料报告任务接口不可用');
    }
    const task = await switchReportTask({ conversationId: cid, reportId: rid });
    applyReportTask(task, { clear: true });
    await loadChapters();
    return task;
  }

  async function updateMaterialTask(patch: {
    reportName?: string;
    watershedName?: string;
    countyName?: string;
    surveyYear?: number;
  }) {
    if (!reportId.value || typeof updateReportTask !== 'function') {
      throw new Error('当前没有资料报告任务');
    }
    const task = await updateReportTask({
      reportId: reportId.value,
      conversationId: conversationId.value,
      ...patch,
    });
    applyReportTask(task);
    return task;
  }

  async function linkTaskWatershed(lybmOrName: string, lymc?: string) {
    if (!reportId.value || typeof linkReportTaskWatershed !== 'function') {
      throw new Error('当前没有资料报告任务');
    }
    const task = await linkReportTaskWatershed({ reportId: reportId.value, lybm: lybmOrName, lymc });
    applyReportTask(task);
    return task;
  }

  async function unlinkTaskWatershed() {
    if (!reportId.value || typeof unlinkReportTaskWatershed !== 'function') {
      throw new Error('当前没有资料报告任务');
    }
    const task = await unlinkReportTaskWatershed({ reportId: reportId.value });
    applyReportTask(task);
    return task;
  }

  async function loadModels() {
    try {
      modelOptions.value = (await getAgentModels()) || [];
    } catch {
      modelOptions.value = [];
    }
  }

  async function onModelChange(modelId: string | undefined) {
    if (!conversationId.value) {
      return;
    }
    const m = modelOptions.value.find((x) => x.id === modelId);
    const label = m ? m.name : '';
    try {
      await bindModel(conversationId.value, modelId || '', label);
      unifiedChatState.modelId = modelId || '';
      unifiedChatState.modelLabel = label || '';
    } catch {
      // 失败保持原状态
    }
  }

  async function onThoughtChange(level: string) {
    const next = normalizeThoughtLevel(level);
    if (!conversationId.value) {
      unifiedChatState.thoughtLevel = next;
      return;
    }
    const prev = thoughtLevel.value;
    unifiedChatState.thoughtLevel = next;
    try {
      await bindModel(conversationId.value, undefined, undefined, next);
    } catch {
      unifiedChatState.thoughtLevel = prev;
    }
  }

  function applyWatershed(ws: { lybm: string; lymc: string }, persist: boolean) {
    applyReportContext({ lybm: ws.lybm, lymc: ws.lymc });
    if (persist && conversationId.value) {
      bindWatershed(conversationId.value, ws.lybm, ws.lymc).catch(() => {});
    }
  }

  /**
 * 切换/绑定流域：新建统一会话和批次，避免把新流域资料写进旧流域会话，也避免旧流域章节混入新报告。
 * 旧会话仍保留在历史会话中，可随时切回。
 */
/**
 * 切换/绑定流域：不再强制新建会话，只更新当前会话绑定并清掉旧批次指针；
 * 工作台按 lybm 自动加载该流域当前有效报告批次，旧流域报告保留在数据库中。
 */
async function rebindWatershed(ws: { lybm: string; lymc: string }) {
  let cid = unifiedChatState.conversationId;
  if (!cid) {
    const res = await createConversation();
    cid = res?.conversationId || '';
  }
  if (!cid) {
    throw new Error('无法创建会话');
  }
  await bindWatershed(cid, ws.lybm, ws.lymc);
  const convChanged = unifiedChatState.conversationId !== cid;
  unifiedChatState.batchNo = '';
  if (convChanged) {
    unifiedChatState.conversationId = cid;
  }
  applyReportContext({ lybm: ws.lybm, lymc: ws.lymc, batchNo: '' });
  unifiedChatState.reportId = '';
  unifiedChatState.reportName = '';
  unifiedChatState.reportMode = 'watershed';
  unifiedChatState.activeBatchNo = '';
  reportTask.value = null;
  chapters.value = [];
  issues.value = [];
  await loadWatersheds();
  if (!convChanged) {
    await loadChapters();
  }
  return { conversationId: cid, batchNo: batchNo.value };
}

async function createNewConversation() {
    const res = await createConversation();
    if (res?.conversationId) {
      unifiedChatState.conversationId = res.conversationId;
      unifiedChatState.batchNo = res.batchNo || '';
      unifiedChatState.lybm = '';
      unifiedChatState.lymc = '';
      unifiedChatState.reportId = '';
      unifiedChatState.reportName = '';
      unifiedChatState.reportMode = '';
      unifiedChatState.activeBatchNo = '';
      reportTask.value = null;
      chapters.value = [];
      issues.value = [];
      await restoreContext(res.conversationId);
    }
    return res;
  }

  async function loadWatersheds() {
    try {
      watersheds.value = (await getWatersheds(batchNo.value)) || [];
    } catch {
      watersheds.value = [];
    }
  }

  async function loadQcIssues() {
    const rid = reportId.value || undefined;
    const lybm = boundWatershed.value?.lybm || undefined;
    if (!rid && !lybm && !batchNo.value) {
      issues.value = [];
      return;
    }
    try {
      const rows = await getQcIssues(batchNo.value || undefined, lybm, rid);
      issues.value = (rows || []).map((r: any) => ({
        id: r.id,
        batchNo: r.batchNo ?? r.batch_no,
        reportId: r.reportId ?? r.report_id,
        lybm: r.lybm,
        chapterNo: Number(r.chapterNo ?? r.chapter_no),
        level: r.level,
        type: r.type,
        message: r.message,
      }));
    } catch {
      issues.value = [];
    }
  }

  async function loadChapters(_opts?: { fallbackAllInBatch?: boolean }) {
    const rid = reportId.value || undefined;
    const lybm = boundWatershed.value?.lybm || undefined;
    if (!batchNo.value && !lybm && !rid) {
      chapters.value = [];
      return;
    }
    try {
      // reportId 优先（资料独立任务）；旧流域模式按 batchNo/lybm 解析当前有效批次
      const rows = (await getChapterList(batchNo.value || undefined, lybm, rid)) || [];
      chapters.value = rows;
      // 同步后端解析出的当前有效批次，后续编辑/导出可复用；没有章节时保留空/当前值
      const activeBatch = rows.find((r) => r.batchNo)?.batchNo;
      if (activeBatch && activeBatch !== unifiedChatState.batchNo) {
        unifiedChatState.batchNo = activeBatch;
      }
      if (rid) {
        if (activeBatch && activeBatch !== unifiedChatState.activeBatchNo) {
          unifiedChatState.activeBatchNo = activeBatch;
        }
        const rowName = rows.find((r) => r.lymc)?.lymc;
        if (!unifiedChatState.reportName && rowName) {
          unifiedChatState.reportName = rowName;
        }
      } else {
        bindWatershedFromChapters(rows);
      }
      await loadQcIssues();
      scheduleGenerationPoll();
    } catch (e) {
      console.error(e);
    }
  }

  function bindWatershedFromChapters(rows: IChapter[]) {
    if (boundWatershed.value?.lybm || !rows.length) {
      return;
    }
    const codes = [...new Set(rows.map((r) => r.lybm).filter(Boolean))] as string[];
    if (codes.length !== 1) {
      return;
    }
    const hit = rows.find((r) => r.lybm === codes[0]);
    applyReportContext({ lybm: codes[0], lymc: hit?.lymc || codes[0] });
  }

  async function refreshChapters(opts?: { silent?: boolean }): Promise<number> {
    refreshing.value = true;
    noteGenerationActivity();
    try {
      if (conversationId.value) {
        await restoreContext(conversationId.value);
      }
      await loadChapters({ fallbackAllInBatch: true });
      const n = chapters.value.length;
      if (!opts?.silent) {
        if (n) {
          message.success(`已加载 ${n} 个章节`);
        } else {
          message.info('当前批次暂未查到章节，可用下方查询指定批次或流域');
        }
      }
      return n;
    } finally {
      refreshing.value = false;
    }
  }

  async function queryChapters(bn: string, lybm?: string, rid?: string): Promise<number> {
    const batch = (bn || '').trim();
    const code = (lybm || '').trim();
    const report = (rid || '').trim();
    if (!batch && !report) {
      message.warning('请填写批次号或报告任务 ID');
      return 0;
    }
    refreshing.value = true;
    try {
      if (batch) {
        unifiedChatState.batchNo = batch;
      }
      if (report) {
        unifiedChatState.reportId = report;
        unifiedChatState.reportMode = 'material';
        reportTask.value = { reportId: report, reportName: unifiedChatState.reportName || '', mode: 'material' };
      } else {
        unifiedChatState.reportId = '';
        unifiedChatState.reportName = '';
        unifiedChatState.reportMode = '';
        unifiedChatState.activeBatchNo = '';
        reportTask.value = null;
      }
      if (code) {
        applyReportContext({ lybm: code, lymc: boundWatershed.value?.lymc || code });
      } else {
        unifiedChatState.lybm = '';
        unifiedChatState.lymc = '';
      }
      await loadChapters({ fallbackAllInBatch: true });
      const n = chapters.value.length;
      if (n) {
        message.success(`查到 ${n} 个章节`);
      } else {
        message.info('该批次下没有章节，请核对批次号或稍后再查');
      }
      return n;
    } catch (e) {
      console.error(e);
      message.error('查询章节失败');
      return 0;
    } finally {
      refreshing.value = false;
    }
  }

  function setBatchNo(v: string) {
    if (v && v !== batchNo.value) {
      unifiedChatState.batchNo = v;
    } else if (v === batchNo.value) {
      loadWatersheds();
      loadChapters();
    }
  }

  function setProgress(chapterNo: number, status: string) {
    const ch = chapters.value.find((c) => c.chapterNo === chapterNo);
    if (ch) {
      ch.status = status;
    } else {
      loadChapters({ fallbackAllInBatch: true });
    }
    if (String(status).includes('生成中')) {
      pollStartTs = 0;
    }
    noteGenerationActivity();
  }

  const POLL_INTERVAL = 8000;
  const POLL_MAX_MS = 30 * 60 * 1000;
  let pollTimer: ReturnType<typeof setTimeout> | null = null;
  let pollStartTs = 0;
  let emptyPollUntil = 0;

  function noteGenerationActivity() {
    emptyPollUntil = Date.now() + 2 * 60 * 1000;
    scheduleGenerationPoll();
  }

  function hasGeneratingChapter(): boolean {
    return chapters.value.some((c) => String(c.status).includes('生成中'));
  }

  function shouldPollChapters(): boolean {
    if (hasGeneratingChapter() || unifiedChatState.generating) {
      return true;
    }
    return chapters.value.length === 0 && Date.now() < emptyPollUntil;
  }

  function scheduleGenerationPoll() {
    if (typeof process !== 'undefined' && process.env.JEST_WORKER_ID) {
      return;
    }
    if (pollTimer || !shouldPollChapters()) {
      return;
    }
    if (!pollStartTs) {
      pollStartTs = Date.now();
    }
    if (Date.now() - pollStartTs > POLL_MAX_MS) {
      return;
    }
    pollTimer = setTimeout(async () => {
      pollTimer = null;
      const keep = shouldPollChapters();
      const before = chapterSig();
      await loadChapters({ fallbackAllInBatch: true });
      if (hasGeneratingChapter() && chapterSig() !== before) {
        pollStartTs = Date.now();
      }
      if (keep || shouldPollChapters()) {
        scheduleGenerationPoll();
      } else {
        pollStartTs = 0;
      }
    }, POLL_INTERVAL);
  }

  function chapterSig(): string {
    return chapters.value.map((c) => `${c.chapterNo}:${c.status}:${c.updateTime || ''}`).join('|');
  }

  function currentLymc() {
    if (unifiedChatState.reportName) {
      return unifiedChatState.reportName;
    }
    const lybm = boundWatershed.value?.lybm || '';
    const w = watersheds.value.find((x) => x.wscd === lybm);
    const ch = chapters.value.find((c) => c.lybm === lybm);
    return w?.wsnm || ch?.lymc || boundWatershed.value?.lymc || lybm;
  }

  function reset() {
    chapters.value = [];
    issues.value = [];
    watersheds.value = [];
    usage.value = null;
  }

  // 账号切换自愈：清空上一个用户残留的统一会话/报告上下文
  watch(
    () => {
      const info = useUserStore().getUserInfo;
      return `${info?.username || ''}|${info?.id || ''}`;
    },
    (now, prev) => {
      if (!prev || now === prev) {
        return;
      }
      reset();
      reportTask.value = null;
      reportTasks.value = [];
      unifiedChatState.conversationId = '';
      unifiedChatState.title = '';
      unifiedChatState.batchNo = '';
      unifiedChatState.activeBatchNo = '';
      unifiedChatState.lybm = '';
      unifiedChatState.lymc = '';
      unifiedChatState.reportId = '';
      unifiedChatState.reportName = '';
      unifiedChatState.reportMode = '';
      unifiedChatState.thoughtLevel = 'off';
      unifiedChatState.modelId = '';
      unifiedChatState.modelLabel = '';
    }
  );

  watch(
    () => unifiedChatState.conversationId,
    async (id) => {
      if (id) {
        await restoreContext(id);
        if (!unifiedChatState.reportId) {
          await loadCurrentReportTask();
        }
        await loadWatersheds();
        await loadChapters({ fallbackAllInBatch: true });
      } else {
        reset();
        reportTask.value = null;
        reportTasks.value = [];
        unifiedChatState.reportId = '';
        unifiedChatState.reportName = '';
        unifiedChatState.reportMode = '';
        unifiedChatState.activeBatchNo = '';
      }
    }
  );

  watch(
    () => [unifiedChatState.batchNo, unifiedChatState.lybm, unifiedChatState.reportId],
    () => {
      if (unifiedChatState.conversationId) {
        loadWatersheds();
        loadChapters();
      }
    }
  );

  watch(
    () => unifiedChatState.generating,
    (v) => {
      if (v) {
        noteGenerationActivity();
      }
    }
  );

  let initialized = false;
  let busBound = false;

  function bindReportBus() {
    if (busBound) {
      return;
    }
    busBound = true;
    onReportEvent((evt) => {
      if (!evt) {
        return;
      }
      if (evt.type === 'progress' && evt.payload) {
        const p = evt.payload;
        const batchHit = !p.batchNo || p.batchNo === batchNo.value || p.batchNo === activeBatchNo.value || !batchNo.value;
        const reportHit = !p.reportId || p.reportId === reportId.value;
        if (batchHit && reportHit) {
          setProgress(Number(p.chapterNo), String(p.status || ''));
        }
      } else if (evt.type === 'refresh') {
        const p = evt.payload || {};
        if (p.reportId) {
          applyReportContext({
            reportId: p.reportId,
            reportName: p.reportName,
            reportMode: p.reportMode,
          });
        }
        const bn = p.batchNo;
        if (bn && bn !== batchNo.value) {
          unifiedChatState.batchNo = bn;
        }
        loadChapters({ fallbackAllInBatch: true });
        loadWatersheds();
      } else if (evt.type === 'watershed' && evt.payload) {
        const p = evt.payload;
        applyReportContext({
          lybm: p.lybm,
          lymc: p.lymc,
          batchNo: p.batchNo || batchNo.value,
          reportId: p.reportId,
          reportName: p.reportName,
          reportMode: p.reportMode,
          activeBatchNo: p.activeBatchNo,
        });
        if (p.reportId) {
          reportTask.value = {
            ...(reportTask.value || {}),
            reportId: p.reportId,
            reportName: p.reportName || reportTask.value?.reportName || '',
            mode: p.reportMode,
            reportMode: p.reportMode,
            activeBatchNo: p.activeBatchNo || p.batchNo,
            lybm: p.lybm,
            lymc: p.lymc,
          };
        }
        loadWatersheds();
        loadChapters({ fallbackAllInBatch: true });
      } else if (evt.type === 'reportContext' && evt.payload) {
        const p = evt.payload;
        applyReportContext({
          reportId: p.reportId,
          reportName: p.reportName,
          reportMode: p.reportMode,
          activeBatchNo: p.activeBatchNo,
          batchNo: p.batchNo,
          lybm: p.lybm,
          lymc: p.lymc,
        });
      } else if (evt.type === 'generating' && evt.payload) {
        noteGenerationActivity();
      }
    });
  }

  async function init() {
    bindReportBus();
    if (initialized) {
      return;
    }
    initialized = true;
    loadModels();
    if (!unifiedChatState.conversationId) {
      try {
        const { ensureUnifiedConversation } = await import('./unifiedChatBridge');
        await ensureUnifiedConversation();
      } catch (e) {
        // 没有会话时仍可手动查询批次
      }
    }
    if (unifiedChatState.conversationId) {
      await restoreContext(unifiedChatState.conversationId);
      if (!unifiedChatState.reportId) {
        await loadCurrentReportTask();
      }
      await loadWatersheds();
      await loadChapters({ fallbackAllInBatch: true });
    }
  }

  async function consumePendingGenerate(lybm: string, lymc: string) {
    if (!lybm) {
      return;
    }
    if (!unifiedChatState.conversationId) {
      await init();
    }
    applyWatershed({ lybm, lymc: lymc || lybm }, true);
    await loadChapters({ fallbackAllInBatch: true });
  }

  return {
    conversationId,
    batchNo,
    reportId,
    reportName,
    reportMode,
    activeBatchNo,
    reportTask,
    reportTasks,
    isMaterialTask,
    loadCurrentReportTask,
    loadReportTasks,
    ensureMaterialTask,
    createMaterialTask,
    switchReportTaskById,
    updateMaterialTask,
    linkTaskWatershed,
    unlinkTaskWatershed,
    activeMessages: ref<IChatMsg[]>([]),
    loading,
    boundWatershed,
    modelOptions,
    currentModelId,
    thoughtLevel,
    onThoughtChange,
    onModelChange,
    watersheds,
    chapters,
    issueMap,
    usage,
    applyUsage,
    canExport,
    allPassed,
    exportableChapters,
    passedCount,
    exporting,
    refreshing,
    exportPickerOpen,
    exportChapterNos,
    isExportable,
    openExportPicker,
    exportReport,
    downloadWord,
    init,
    formatTime,
    activeSession,
    applyWatershed,
    rebindWatershed,
    createNewConversation,
    setBatchNo,
    setProgress,
    loadChapters,
    refreshChapters,
    queryChapters,
    currentLymc,
    consumePendingGenerate,
  };
}

let store: ReturnType<typeof createReportSession> | null = null;

export function useReportSession() {
  if (!store) {
    store = createReportSession();
  }
  return store;
}

export { emitReportEvent };