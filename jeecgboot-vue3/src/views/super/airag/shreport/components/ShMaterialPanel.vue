<template>
  <div class="mat-panel">
    <div class="mat-ws-bar">
      <span class="mws-label">当前流域</span>
      <span class="mws-cur" :class="{ empty: !boundWatershed?.lybm }">{{ boundWatershed?.lymc || '未绑定流域' }}</span>
      <span v-if="boundWatershed?.lybm" class="mws-code">（{{ boundWatershed.lybm }}）</span>
      <a-auto-complete
        v-model:value="wsInput"
        :options="wsOptions"
        class="mws-input"
        placeholder="搜索或输入流域名称，如：北川河020小流域"
        allow-clear
        @select="onWsSelect"
      />
      <a-button size="small" class="mws-btn" @click="applyWatershedInput">切换/绑定</a-button>
      <span class="mws-tip">资料绑定到当前流域；切换流域只切换工作台上下文，同流域已有报告会自动复用</span>
    </div>
    <div v-if="!boundWatershed?.lybm" class="mat-empty">
      <div class="empty-icon"><FolderOpenOutlined /></div>
      <div class="empty-title">还没有绑定流域</div>
      <div class="empty-desc">请在上方选择/输入流域并点击「切换/绑定」，或在对话里告诉助手要生成哪个流域的报告。</div>
    </div>
    <template v-else>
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
        <span class="mat-hint">Excel / PDF / Word / 图片，单文件 ≤ 50MB，解析完成后才会写入章节</span>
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
            :class="{ gap: !c.evidenceCount }"
            :title="c.gapText || (c.files || []).join('、')"
          >
            {{ c.chapterNo }}章 · {{ c.evidenceCount }}条
          </span>
        </div>
        <div v-if="analysis.coverage.conflicts?.length" class="ma-conflict">
          发现 {{ analysis.coverage.conflicts.length }} 处资料与实测数据包疑似冲突，写作时按「以此为准 / 数据包优先」规则处理。
        </div>
      </div>

      <div v-if="!rows.length && !loading" class="mat-empty">
        <div class="empty-icon"><InboxOutlined /></div>
        <div class="empty-title">本流域还没有上传资料</div>
        <div class="empty-desc">上传调查数据、历史山洪记录、现场照片等，AI 写章节时会自动引用。</div>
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
    </template>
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
    FolderOpenOutlined,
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

  const { conversationId, boundWatershed, batchNo, watersheds, rebindWatershed } = useReportSession();
  const wsInput = ref(boundWatershed.value?.lymc || '');
  const wsOptions = computed(() =>
    (watersheds.value || []).map((w: any) => ({
      value: w.wsnm || w.wscd,
      label: `${w.wsnm || w.wscd}（${w.wscd}）`,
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

  async function reload() {
    if (!boundWatershed.value?.lybm) {
      rows.value = [];
      return;
    }
    loading.value = true;
    try {
      rows.value = (await listMaterials(conversationId.value, boundWatershed.value.lybm, batchNo.value)) || [];
    } catch {
      message.error('资料列表加载失败');
    } finally {
      loading.value = false;
    }
    reloadAnalysis();
  }

  async function reloadAnalysis() {
    if (!boundWatershed.value?.lybm) {
      analysis.value = null;
      return;
    }
    try {
      analysis.value = await getMaterialAnalysis(conversationId.value, boundWatershed.value.lybm, batchNo.value);
    } catch {
      // 分析快照失败不阻塞资料面板
    }
  }

  async function runAnalyze() {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先绑定流域');
      return;
    }
    analyzing.value = true;
    try {
      const res = await analyzeMaterials({
        conversationId: conversationId.value,
        lybm: boundWatershed.value.lybm,
        lymc: boundWatershed.value.lymc,
        batchNo: batchNo.value,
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

  /** 去掉流域名中的“流域/小流域”后缀，便于比较 */
  function normWs(s: string) {
    return String(s || '')
      .replace(/[（）()\s]/g, '')
      .replace(/小流域$|流域$/, '');
  }

  function sameWatershed(a?: string, b?: string) {
    const x = normWs(a || '');
    const y = normWs(b || '');
    if (!x || !y) return true;
    return x === y || x.includes(y) || y.includes(x);
  }

  /** 从文件名猜测流域名，如「...（北川河020小流域）0916.xlsx」 */
  function detectWatershedName(fileName?: string) {
    if (!fileName) return '';
    const m =
      fileName.match(/[（(]\s*([^（）()]{2,30}?(?:小流域|流域))\s*[）)]/) ||
      fileName.match(/([\u4e00-\u9fa5A-Za-z0-9]{2,20}?(?:小流域|流域))/);
    return m ? m[1].trim() : '';
  }

  function resolveWatershedTarget(name: string) {
    const key = normWs(name);
    const hit = (watersheds.value || []).find((w: any) => {
      return (
        w.wscd === name ||
        w.wsnm === name ||
        normWs(w.wsnm) === key ||
        normWs(w.wscd) === key
      );
    });
    if (hit) {
      return { lybm: String(hit.wscd), lymc: String(hit.wsnm || hit.wscd) };
    }
    // 数据库里没有该流域时，仍允许用流域名作为本地编码，基于上传资料生成报告
    const code = name.replace(/[\\/:*?"<>|]/g, '_').replace(/\.\./g, '_');
    return { lybm: code, lymc: name };
  }

  function onWsSelect(val: string) {
    wsInput.value = val;
    applyWatershedInput();
  }

  async function applyWatershedInput() {
    const name = (wsInput.value || '').trim();
    if (!name) {
      message.warning('请输入或选择流域名称');
      return;
    }
    const target = resolveWatershedTarget(name);
    if (boundWatershed.value?.lybm === target.lybm && boundWatershed.value?.lymc === target.lymc) {
      message.info('当前已是该流域');
      return;
    }
    const ok = await confirmAsync({
      title: '切换流域',
      content: `将当前工作台切换到「${target.lymc}」；该流域已有报告会自动加载，旧流域资料和章节仍保留。`,
      okText: '切换/绑定',
      cancelText: '取消',
    });
    if (!ok) {
      wsInput.value = boundWatershed.value?.lymc || '';
      return;
    }
    try {
      await rebindWatershed(target);
      wsInput.value = target.lymc;
      message.success(`已切换到「${target.lymc}」`);
      await reload();
    } catch (e: any) {
      message.error(e?.message || '切换流域失败');
    }
  }

  /** 文件名与当前绑定流域不一致时，提示并切换，避免把别流域资料混进当前报告 */
  async function ensureWatershedForFile(file: File): Promise<boolean> {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先在上方绑定流域');
      return false;
    }
    const guess = detectWatershedName(file.name);
    if (!guess || sameWatershed(guess, boundWatershed.value.lymc)) {
      return true;
    }
    const ok = await confirmAsync({
      title: '检测到资料可能属于其他流域',
      content: `文件《${file.name}》疑似属于「${guess}」，当前绑定流域是「${boundWatershed.value.lymc}」。是否切换到「${guess}」后上传？`,
      okText: `切换到「${guess}」并上传`,
      cancelText: '取消上传',
    });
    if (!ok) {
      return false;
    }
    const target = resolveWatershedTarget(guess);
    await rebindWatershed(target);
    wsInput.value = target.lymc;
    await reload();
    return true;
  }

  async function generateFromMaterials() {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先绑定流域');
      return;
    }
    if (!readyCount.value) {
      message.warning('请先上传资料并等待解析完成');
      return;
    }
    const ok = await confirmAsync({
      title: '确认报告流域',
      content: `将根据当前绑定流域「${boundWatershed.value.lymc}」（${boundWatershed.value.lybm}）的资料生成报告。如果资料不属于该流域，请先在上方切换流域。`,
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
      let cid = conversationId.value;
      if (!cid) {
        const { ensureUnifiedConversation } = await import('../unifiedChatBridge');
        cid = await ensureUnifiedConversation();
      }
      const lymc = boundWatershed.value?.lymc || '';
      message.success('已开始根据资料生成报告，正在分析资料与覆盖度…');
      sendUnifiedRouteAction(
        cid,
        'flood_report_agent',
        {
          action: 'generate_from_materials',
          watershed: lymc,
          watershedCode: boundWatershed.value?.lybm,
        },
        `根据上传的资料生成${lymc}的报告`
      ).catch((e: any) => {
        message.error(e?.message || '启动资料报告生成失败');
      });
    } catch (e: any) {
      message.error(e?.message || '启动资料报告生成失败');
    }
  }

  async function onUpload(req: any) {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先绑定流域');
      req.onError?.(new Error('未绑定流域'));
      return;
    }
    uploading.value = true;
    try {
      const allowed = await ensureWatershedForFile(req.file);
      if (!allowed) {
        req.onError?.(new Error('已取消上传'));
        message.info('已取消上传，请先确认/切换当前流域');
        return;
      }
      await uploadMaterial(req.file, conversationId.value, boundWatershed.value.lybm, boundWatershed.value.lymc);
      req.onSuccess?.({});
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
      await reparseMaterial(row.id, conversationId.value);
      message.success('已提交重新解析');
      await reload();
    } catch {
      message.error('重新解析失败');
    } finally {
      reparsing.value = null;
    }
  }

  async function remove(row: IMaterial) {
    await deleteMaterial(row.id, conversationId.value);
    await reload();
  }

  async function preview(row: IMaterial) {
    try {
      const blob = (await previewMaterialBlob(row.id, conversationId.value)) as Blob;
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
    () => [boundWatershed.value?.lybm, conversationId.value],
    () => {
      reload();
      reloadAnalysis();
    }
  );

  watch(
    () => boundWatershed.value?.lymc,
    (v) => {
      wsInput.value = v || '';
    }
  );

  onMounted(() => {
    reload();
    reloadAnalysis();
    stopBus = onReportEvent((evt) => {
      if (!evt) {
        return;
      }
      if (evt.type === 'materialAnalysis' && evt.payload) {
        analysis.value = { ...(analysis.value || {}), coverage: evt.payload };
      } else if (evt.type === 'refresh') {
        reload();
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

  .mat-ws-bar {
    display: flex;
    flex: 0 0 auto;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    padding: 8px 12px;
    margin-bottom: 10px;
    background: rgba(255, 255, 255, 0.86);
    border: 1px solid rgba(23, 43, 99, 0.08);
    border-radius: 12px;

    .mws-label {
      font-size: 12px;
      color: #98a2b3;
      white-space: nowrap;
    }

    .mws-cur {
      font-size: 13px;
      font-weight: 600;
      color: @primary-color;
      white-space: nowrap;

      &.empty {
        color: #d46b08;
      }
    }

    .mws-code {
      font-size: 11px;
      color: #98a2b3;
      white-space: nowrap;
    }

    .mws-input {
      width: 240px;
    }

    .mws-btn {
      border-radius: 8px;
    }

    .mws-tip {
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
      max-width: 400px;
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
