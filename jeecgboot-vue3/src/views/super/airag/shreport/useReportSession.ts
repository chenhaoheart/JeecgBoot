import { computed, ref, watch } from 'vue';
import { message } from 'ant-design-vue';
import { useUserStore } from '/@/store/modules/user';
import {
  bindModel,
  bindWatershed,
  createConversation,
  downloadReport,
  getAgentModels,
  getChapterList,
  getContext,
  getQcIssues,
  getWatersheds,
  IAgentModel,
  IChapter,
  IQcIssue,
  IUsage,
  IWatershed,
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
  const boundWatershed = computed(() => {
    if (!unifiedChatState.lybm) {
      return null;
    }
    return { lybm: unifiedChatState.lybm, lymc: unifiedChatState.lymc || unifiedChatState.lybm };
  });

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

  const canExport = computed(() => !!boundWatershed.value?.lybm && exportableChapters.value.length > 0);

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

  async function downloadWord(bn: string, lybm: string, fileName?: string, chapterNos?: number[]) {
    const blob = await downloadReport(bn || undefined, lybm, chapterNos);
    const url = window.URL.createObjectURL(new Blob([blob as any]));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName || `山洪灾害风险隐患调查评价报告_${bn}.docx`;
    link.click();
    window.URL.revokeObjectURL(url);
  }

  function openExportPicker() {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先选择流域');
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
    if (!boundWatershed.value?.lybm) {
      message.warning('请先选择流域');
      return;
    }
    const nos = chapterNos && chapterNos.length ? chapterNos : exportableChapters.value.map((c) => c.chapterNo);
    if (!nos.length) {
      message.warning('请至少选择一章');
      return;
    }
    exporting.value = true;
    try {
      await downloadWord(batchNo.value || '', boundWatershed.value.lybm, exportFileName(nos), nos);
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

  /** 从统一会话上下文恢复批次/流域/模型/思考模式/用量（切会话/刷新后保持面板联动） */
  async function restoreContext(convId: string) {
    if (!convId) {
      return;
    }
    try {
      const ctx = await getContext(convId);
      if (ctx?.batchNo) {
        unifiedChatState.batchNo = ctx.batchNo;
      }
      if (ctx?.lybm) {
        applyReportContext({ lybm: ctx.lybm, lymc: ctx.lymc || ctx.wsmc || ctx.lybm, batchNo: ctx.batchNo });
      } else {
        // 新会话没有绑定流域时清掉上一个会话残留的流域，避免跨流域串上下文
        unifiedChatState.lybm = '';
        unifiedChatState.lymc = '';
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
    if (!boundWatershed.value?.lybm) {
      issues.value = [];
      return;
    }
    try {
      const rows = await getQcIssues(batchNo.value || undefined, boundWatershed.value.lybm);
      issues.value = (rows || []).map((r: any) => ({
        id: r.id,
        batchNo: r.batchNo ?? r.batch_no,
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
    const lybm = boundWatershed.value?.lybm || undefined;
    if (!batchNo.value && !lybm) {
      chapters.value = [];
      return;
    }
    try {
      // batchNo 已弱化为可选：有则按批次查；没有则后端按 lybm 解析当前有效批次
      const rows = (await getChapterList(batchNo.value || undefined, lybm)) || [];
      chapters.value = rows;
      // 同步后端解析出的当前有效批次，后续编辑/导出可复用；没有章节时保留空/当前值
      const activeBatch = rows.find((r) => r.batchNo)?.batchNo;
      if (activeBatch && activeBatch !== unifiedChatState.batchNo) {
        unifiedChatState.batchNo = activeBatch;
      }
      bindWatershedFromChapters(rows);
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

  async function queryChapters(bn: string, lybm?: string): Promise<number> {
    const batch = (bn || '').trim();
    const code = (lybm || '').trim();
    if (!batch) {
      message.warning('请填写批次号');
      return 0;
    }
    refreshing.value = true;
    try {
      unifiedChatState.batchNo = batch;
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
      unifiedChatState.conversationId = '';
      unifiedChatState.title = '';
      unifiedChatState.batchNo = '';
      unifiedChatState.lybm = '';
      unifiedChatState.lymc = '';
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
        await loadWatersheds();
        await loadChapters({ fallbackAllInBatch: true });
      } else {
        reset();
      }
    }
  );

  watch(
    () => [unifiedChatState.batchNo, unifiedChatState.lybm],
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
        if (!p.batchNo || p.batchNo === batchNo.value || !batchNo.value) {
          setProgress(Number(p.chapterNo), String(p.status || ''));
        }
      } else if (evt.type === 'refresh') {
        const bn = evt.payload?.batchNo;
        if (bn && bn !== batchNo.value) {
          unifiedChatState.batchNo = bn;
        }
        loadChapters({ fallbackAllInBatch: true });
        loadWatersheds();
      } else if (evt.type === 'watershed' && evt.payload) {
        const p = evt.payload;
        applyReportContext({ lybm: p.lybm, lymc: p.lymc, batchNo: p.batchNo || batchNo.value });
        loadWatersheds();
        loadChapters({ fallbackAllInBatch: true });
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