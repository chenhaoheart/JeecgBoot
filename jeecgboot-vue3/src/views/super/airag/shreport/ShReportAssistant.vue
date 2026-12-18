<template>
  <PageWrapper dense content-full-height fixed-height>
    <div class="report-workbench">
      <ReportToolbar
        :chat-open="chatOpen"
        :graph-open="graphOpen"
        @update:chat-open="chatOpen = $event"
        @update:graph-open="onToggleGraph"
        @go-chapter="chapterTab = 'chapters'"
      />
      <div class="wb-body">
        <!-- 主体全宽：章节审核 / 流域资料 -->
        <ChapterPanel v-model:tab="chapterTab" class="wb-main" />
      </div>
    </div>

    <!-- 对话改为悬浮窗：可拖拽、缩放、最大化，历史会话收进窗内抽屉 -->
    <ShChatFloat
      ref="chatRef"
      v-model:open="chatOpen"
      @refresh="onRefresh"
      @progress="onProgress"
      @outline="onOutline"
      @graph="onGraph"
    />

    <GraphFloat
      :open="graphOpen"
      :minimized="graphMinimized"
      :running="graphRunning"
      :batch-no="batchNo"
      :live-event="graphEvent"
      :chapters="chapters"
      @close="onToggleGraph(false)"
      @minimize="graphMinimized = !graphMinimized"
    />

    <OutlineConfirm :open="outlineOpen" :outline="outlineData" @confirm="onOutlineConfirm" @cancel="outlineOpen = false" />
  </PageWrapper>
</template>

<script lang="ts" setup>
  import { computed, nextTick, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { PageWrapper } from '/@/components/Page';
  import ChapterPanel from './components/ChapterPanel.vue';
  import GraphFloat from './components/GraphFloat.vue';
  import OutlineConfirm from './components/OutlineConfirm.vue';
  import ReportToolbar from './components/ReportToolbar.vue';
  import ShChatFloat from './components/ShChatFloat.vue';
  import { IOutlineChapter } from './ShReportAssistant.api';
  import { useReportSession } from './useReportSession';

  // 组件名必须与路由名一致，供 keep-alive 缓存（切换页签后返回不丢失会话）
  defineOptions({ name: 'super-airag-shreport-ShReportAssistant' });

  const { batchNo, chapters, refreshChapters, setProgress, conversationId, consumePendingGenerate } = useReportSession();
  const route = useRoute();
  const router = useRouter();

  /** 主体页签：章节审核 / 流域资料 */
  const chapterTab = ref<'chapters' | 'materials'>('chapters');
  /** 悬浮对话框：进入页面默认打开在右下角 */
  const chatOpen = ref(true);

  const chatRef = ref<InstanceType<typeof ShChatFloat>>();
  const graphEvent = ref<Record<string, any> | null>(null);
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

  // 大纲两阶段
  const outlineOpen = ref(false);
  const outlineData = ref<IOutlineChapter[]>([]);

  /**
   * 流程完成后的刷新：对齐会话上下文（批次/流域）再拉章节。
   * 不依赖事件批次号必须和当前一致，避免漏掉刚写完的内容。
   */
  function onRefresh(_evtBatchNo: string) {
    refreshChapters({ silent: true });
  }

  /** SSE 章节级进度：乐观更新卡片状态 */
  function onProgress(p: { chapterNo: number; status: string; batchNo: string }) {
    if (!p.batchNo || p.batchNo === batchNo.value) {
      setProgress(p.chapterNo, p.status);
    }
  }

  function onOutline(outline: IOutlineChapter[]) {
    outlineData.value = outline || [];
    outlineOpen.value = true;
  }

  async function onOutlineConfirm(outline: IOutlineChapter[]) {
    outlineOpen.value = false;
    // 复用悬浮对话里的 SSE 读取链路，进度/刷新/下载等事件与普通对话一致
    await (chatRef.value as any)?.submitOutline(outline);
  }

  /** 一张图独立页确认后：?lybm=&lymc=&action=generate */
  async function applyMapQuery() {
    const q = route.query;
    if (q.action !== 'generate' || !q.lybm) {
      return;
    }
    if (!conversationId.value) {
      return;
    }
    const lybm = String(q.lybm);
    const lymc = String(q.lymc || q.lybm);
    await router.replace({ path: route.path, query: {} });
    await consumePendingGenerate(lybm, lymc);
    await nextTick();
    await (chatRef.value as any)?.sendText(`帮我生成${lymc}的整份报告`);
  }

  watch(
    () => [conversationId.value, route.query.action, route.query.lybm],
    () => {
      applyMapQuery();
    }
  );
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
