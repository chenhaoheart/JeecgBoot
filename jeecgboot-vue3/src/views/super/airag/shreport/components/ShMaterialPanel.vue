<template>
  <div class="mat-panel">
    <div v-if="!boundWatershed?.lybm" class="mat-empty">
      <div class="empty-icon"><FolderOpenOutlined /></div>
      <div class="empty-title">还没有绑定流域</div>
      <div class="empty-desc">在对话里告诉助手要生成哪个流域的报告，绑定成功后即可上传资料。</div>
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
  import { onMounted, onUnmounted, ref, watch } from 'vue';
  import type { Component } from 'vue';
  import { message } from 'ant-design-vue';
  import {
    DeleteOutlined,
    EyeOutlined,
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
    deleteMaterial,
    IMaterial,
    listMaterials,
    materialAccept,
    previewMaterialBlob,
    reparseMaterial,
    updateMaterial,
    uploadMaterial,
  } from '../ShReportAssistant.api';
  import { useReportSession } from '../useReportSession';

  defineOptions({ name: 'ShMaterialPanel' });

  const { conversationId, boundWatershed, batchNo } = useReportSession();
  const rows = ref<IMaterial[]>([]);
  const loading = ref(false);
  const uploading = ref(false);
  const reparsing = ref<number | null>(null);
  let timer: ReturnType<typeof setInterval> | null = null;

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
  }

  async function onUpload(req: any) {
    if (!boundWatershed.value?.lybm) {
      message.warning('请先绑定流域');
      req.onError?.(new Error('未绑定流域'));
      return;
    }
    uploading.value = true;
    try {
      await uploadMaterial(req.file, conversationId.value);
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
      window.open(url, '_blank');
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
    () => reload()
  );

  onMounted(() => {
    reload();
    timer = setInterval(() => {
      if (rows.value.some((r) => r.parseStatus === 'pending' || r.parseStatus === 'parsing')) {
        reload();
      }
    }, 2500);
  });
  onUnmounted(() => {
    if (timer) clearInterval(timer);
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
