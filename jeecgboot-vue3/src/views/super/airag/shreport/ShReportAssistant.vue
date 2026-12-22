<template>
  <PageWrapper dense content-full-height fixed-height>
    <div class="report-workbench">
      <ReportToolbar :graph-open="graphOpen" @update:graph-open="onToggleGraph" @go-chapter="chapterTab = 'chapters'" />
      <div class="wb-body">
        <!-- 主体全宽：章节审核 / 流域资料 -->
        <ChapterPanel v-model:tab="chapterTab" class="wb-main" />
      </div>
    </div>

    <GraphFloat
      :open="graphOpen"
      :minimized="graphMinimized"
      :running="graphRunning"
      :batch-no="batchNo"
      :live-event="graphEvent"
      :chapters="chapters"
      :flow-type="graphFlowType"
      @close="onToggleGraph(false)"
      @minimize="graphMinimized = !graphMinimized"
    />

    <OutlineConfirm :open="outlineOpen" :outline="outlineData" @confirm="onOutlineConfirm" @cancel="outlineOpen = false" />
  </PageWrapper>
</template>

<script lang="ts" setup>
  import { computed, nextTick, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { message } from 'ant-design-vue';
  import { PageWrapper } from '/@/components/Page';
  import ChapterPanel from './components/ChapterPanel.vue';
  import GraphFloat from './components/GraphFloat.vue';
  import OutlineConfirm from './components/OutlineConfirm.vue';
  import ReportToolbar from './components/ReportToolbar.vue';
  import { IOutlineChapter } from './ShReportAssistant.api';
  import { useReportSession } from './useReportSession';
  import { onReportEvent } from './reportEventBus';
  import { sendUnifiedRouteAction, unifiedChatState } from './unifiedChatBridge';

  // 组件名必须与路由名一致，供 keep-alive 缓存（切换页签后返回不丢失会话）
  defineOptions({ name: 'super-airag-shreport-ShReportAssistant' });

  const {
    batchNo,
    chapters,
    refreshChapters,
    setProgress,
    conversationId,
    reportId,
    consumePendingGenerate,
    init,
  } = useReportSession();
  const route = useRoute();
  const router = useRouter();

  /** 主体页签：章节审核 / 流域资料 */
  const chapterTab = ref<'chapters' | 'materials'>('chapters');

  const graphEvent = ref<Record<string, any> | null>(null);
  const graphFlowType = ref<'chapter' | 'material'>('chapter');
  const graphOpen = ref(false);
  const graphMinimized = ref(false);
  /** 用户主动关掉后，这一轮不再自动弹出，下一轮生成再打开 */
  const graphDismissed = ref(false);

  const graphRunning = computed(() => {
    const ev = graphEvent.value;
    if (ev?.phase === 'enter') {
      return ev.node !== 'end';
    }
    return chapters.value.some((c) => String(c.status).includes('生成中'));
  });

  function onToggleGraph(open: boolean) {
    graphOpen.value = open;
    if (open) {
      graphDismissed.value = false;
      graphMinimized.value = false;
    } else {
      graphDismissed.value = true;
      graphMinimized.value = false;
    }
  }

  function onGraph(p: Record<string, any>) {
    graphEvent.value = p;
    if (p?.runType === 'material_agent') {
      graphFlowType.value = 'material';
    } else if (p?.node && ['write', 'qc', 'rewrite', 'prepare'].includes(String(p.node)) && p?.runType !== 'material_agent') {
      graphFlowType.value = 'chapter';
    }
    if (p?.phase === 'enter' && (p.node === 'prepare' || p.node === 'start')) {
      graphDismissed.value = false;
    }
    if (!graphDismissed.value && p?.phase === 'enter' && p.node !== 'end') {
      graphOpen.value = true;
    }
  }

  watch(
    chapters,
    () => {
      const live = chapters.value.some((c) => String(c.status).includes('生成中'));
      if (live && !graphDismissed.value) {
        graphOpen.value = true;
      }
    },
    { deep: true }
  );

  // 大纲两阶段（兼容工作台弹窗：通用对话框内也会渲染 REPORT_OUTLINE 确认卡片）
  const outlineOpen = ref(false);
  const outlineData = ref<IOutlineChapter[]>([]);

  function onOutline(outline: IOutlineChapter[]) {
    outlineData.value = outline || [];
    outlineOpen.value = true;
  }

  /** SSE 章节级进度（事件总线在主对话框收到事件后广播） */
  function onProgress(p: { chapterNo: number; status: string; batchNo: string }) {
    if (!p?.batchNo || p.batchNo === batchNo.value) {
      setProgress(p.chapterNo, p.status);
    }
  }

  async function onOutlineConfirm(outline: IOutlineChapter[]) {
    outlineOpen.value = false;
    if (!conversationId.value) {
      message.warning('当前没有可用会话，请先在 AI 对话中发起');
      return;
    }
    try {
      await sendUnifiedRouteAction(
        conversationId.value,
        'flood_report_agent',
        {
          action: 'confirm_outline',
          outline,
          reportId: reportId.value || undefined,
          reportName: unifiedChatState.reportName || undefined,
          watershed: unifiedChatState.lymc || undefined,
          watershedCode: unifiedChatState.lybm || undefined,
          batchNo: unifiedChatState.batchNo || undefined,
        },
        '确认大纲'
      );
    } catch (e: any) {
      message.error(e?.message || '确认大纲失败，请在 AI 对话中重试');
    }
  }

  /** 一张图独立页确认后：?lybm=&lymc=&action=generate */
  async function applyMapQuery() {
    const q = route.query;
    if (q.action !== 'generate' || !q.lybm) {
      return;
    }
    const lybm = String(q.lybm);
    const lymc = String(q.lymc || q.lybm);
    await router.replace({ path: route.path, query: {} });
    await init();
    await consumePendingGenerate(lybm, lymc);
    await nextTick();
    try {
      await sendUnifiedRouteAction(
        conversationId.value,
        'flood_report_agent',
        {
          action: 'generate',
          watershed: lymc,
          watershedCode: lybm,
          batchNo: unifiedChatState.batchNo || undefined,
        },
        `帮我生成${lymc}的整份报告`
      );
    } catch (e: any) {
      message.error(e?.message || '报告任务没能启动，请在 AI 对话框里重试');
    }
  }

  watch(
    () => [conversationId.value, route.query.action, route.query.lybm],
    () => {
      applyMapQuery();
    }
  );

  const stopBus = onReportEvent((evt) => {
    if (!evt) {
      return;
    }
    if (evt.type === 'graph' && evt.payload) {
      onGraph(evt.payload);
    } else if (evt.type === 'outline' && evt.payload) {
      onOutline(evt.payload.outline || []);
    } else if (evt.type === 'progress' && evt.payload) {
      onProgress(evt.payload);
    } else if (evt.type === 'refresh') {
      refreshChapters({ silent: true });
    } else if (evt.type === 'task') {
      refreshChapters({ silent: true });
    } else if (evt.type === 'error' && evt.payload?.message) {
      message.error(evt.payload.message);
    }
  });

  onMounted(async () => {
    await init();
    await applyMapQuery();
  });

  onActivated(async () => {
    await init();
    if (conversationId.value) {
      await refreshChapters({ silent: true });
    }
  });

  onBeforeUnmount(() => {
    stopBus();
  });
</script>

<style lang="less" scoped>
  .report-workbench {
    position: relative;
    display: flex;
    flex-direction: column;
    height: 100%;
    min-height: 460px;
    padding: 10px 14px 14px;
    overflow: hidden;
    background:
      radial-gradient(900px 420px at 12% -10%, rgba(96, 165, 250, 0.18), transparent 60%),
      radial-gradient(760px 380px at 92% 8%, rgba(45, 212, 191, 0.12), transparent 62%),
      linear-gradient(165deg, #f4f8ff 0%, #eef4ff 46%, #f7fbff 100%);

    /* 背景上的两点柔光，让渐变不显得平 */
    &::before,
    &::after {
      position: absolute;
      z-index: 0;
      border-radius: 50%;
      content: '';
      filter: blur(60px);
      pointer-events: none;
    }

    &::before {
      top: -120px;
      left: 18%;
      width: 420px;
      height: 260px;
      background: rgba(59, 130, 246, 0.14);
    }

    &::after {
      right: 6%;
      bottom: -140px;
      width: 460px;
      height: 300px;
      background: rgba(14, 165, 233, 0.12);
    }

    .wb-body {
      position: relative;
      z-index: 1;
      display: flex;
      flex: 1;
      min-height: 0;
      overflow: hidden;
      border: 1px solid rgba(255, 255, 255, 0.72);
      border-radius: 18px;
      background: rgba(255, 255, 255, 0.66);
      backdrop-filter: blur(18px) saturate(1.2);
      box-shadow:
        0 1px 2px rgba(16, 33, 61, 0.04),
        0 18px 44px -24px rgba(16, 33, 61, 0.28);

      .wb-main {
        flex: 1;
        min-width: 0;
      }
    }
  }
</style>