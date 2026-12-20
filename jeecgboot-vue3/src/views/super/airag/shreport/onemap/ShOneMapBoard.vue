<template>
  <div class="one-map-board">
    <section class="om-map">
      <MapCanvas
        ref="mapRef"
        :config="config"
        :tianditu-key="config?.tiandituKey || ''"
        :map-type="mapType"
        :watershed="geo.watershed"
        :section="geo.section"
        :prevention="geo.prevention"
        :hazard="geo.hazard"
        :river="geo.river"
        :water="geo.water"
        :danger="geo.danger"
        :admin="geo.admin"
        :village="geo.village"
        :visible="visible"
        :category-filters="categoryFilters"
        :selected-wscd="wscd || selected.lybm"
        :fly-to="flyTo"
        :highlight="highlight"
        @select-watershed="onMapWatershed"
        @feature-click="onFeatureClick"
        @section-click="onSectionClick"
        @bounds-change="onBoundsChange"
        @open-detail="onOpenDetail"
      />
      <div v-if="loading" class="map-spin">
        <a-spin />
      </div>
      <div v-if="empty" class="empty-mask">暂无空间数据，请先执行 sh_report_import 数据导入</div>
    </section>

    <div class="om-overlay">
      <aside class="om-float om-left" :class="{ collapsed: leftCollapsed }">
        <button v-if="leftCollapsed" type="button" class="dock-fab" @click="leftCollapsed = false">筛选</button>
        <template v-else>
          <div class="float-card region-card">
            <div class="card-head region-head">
              <div class="region-tabs">
                <button type="button" :class="{ on: filterMode === 'admin' }" @click="filterMode = 'admin'">政区</button>
                <button type="button" :class="{ on: filterMode === 'watershed' }" @click="filterMode = 'watershed'">流域</button>
              </div>
              <a-button
                v-if="filterMode === 'watershed'"
                type="primary"
                size="small"
                :disabled="!selected.lybm"
                @click="openConfirm()"
              >
                生成报告
              </a-button>
              <button type="button" class="icon-btn" title="收起" @click="leftCollapsed = true">
                <DoubleLeftOutlined />
              </button>
            </div>
            <FilterBar
              v-model:filter-mode="filterMode"
              :watersheds="filters.watersheds"
              :counties="filters.counties"
              :towns="filters.towns"
              :wscd="wscd"
              :county-adcd="countyAdcd"
              :town-adcd="townAdcd"
              @update:wscd="onWscd"
              @update:countyAdcd="onCounty"
              @update:townAdcd="onTown"
              @reset="resetFilter"
            />
            <div v-if="filterMode === 'watershed'" class="map-stats">
              流域 {{ stats.watershedCount || 0 }} · 断面 {{ stats.sectionCount || 0 }} · 防治 {{ stats.preventionCount || 0 }} · 隐患
              {{ stats.hazardCount || 0 }}
            </div>
          </div>
        </template>
      </aside>

      <!-- 图层控制：地球按钮与面板表头融合为同一行，点击按钮在表头下方无缝展开/收起面板 -->
      <div class="layer-wrap" :class="{ open: layerPanelVisible }">
        <div class="layer-head">
          <a-button
            size="small"
            :type="layerPanelVisible ? 'primary' : 'default'"
            title="图层控制"
            @click="layerPanelVisible = !layerPanelVisible"
          >
            <GlobalOutlined style="font-size: 14px" />
          </a-button>
          <template v-if="layerPanelVisible">
            <span class="lh-title">图层</span>
            <span class="chev open">
              <DownOutlined />
            </span>
          </template>
        </div>
        <transition name="layer-pop">
          <div v-show="layerPanelVisible" class="layer-body">
            <LayerControl
              :visible="visible"
              :section-types="stats.sectionByType || {}"
              :prevention-types="stats.preventionByType || {}"
              :hazard-types="stats.hazardByType || {}"
              :category-filters="categoryFilters"
              :watershed-count="wsCount"
              :section-count="secCount"
              :prevention-count="poCount"
              :hazard-count="hzCount"
              :river-count="riverCount"
              :water-count="waterCount"
              :danger-count="dangerCount"
              :admin-count="adminCount"
              :village-count="villageCount"
              @toggle="onToggleLayer"
              @toggle-group="onToggleGroup"
              @toggle-type="onToggleType"
              @toggle-type-group="onToggleTypeGroup"
            />
          </div>
        </transition>
      </div>

      <div class="om-map-ctrls">
        <div class="om-toolbar om-maptype">
          <a-radio-group v-model:value="mapType" size="small" button-style="solid">
            <a-radio-button value="img">影像</a-radio-button>
            <a-radio-button value="vec">矢量</a-radio-button>
            <a-radio-button value="ter">地形</a-radio-button>
          </a-radio-group>
        </div>
        <div class="om-zoom">
          <button type="button" title="放大" @click="zoomIn">+</button>
          <button type="button" title="缩小" @click="zoomOut">−</button>
        </div>
      </div>

      <aside class="om-float om-right" :class="{ collapsed: rightCollapsed }">
        <button v-if="rightCollapsed" type="button" class="dock-fab" @click="rightCollapsed = false">列表</button>
        <div v-else class="float-card risk-card">
          <div class="card-head list-head">
            <div class="list-tabs">
              <button type="button" :class="{ on: listTab === 'prevention' }" @click="listTab = 'prevention'">防治对象</button>
              <button type="button" :class="{ on: listTab === 'hazard' }" @click="listTab = 'hazard'">隐患要素</button>
            </div>
            <button type="button" class="icon-btn" title="收起" @click="rightCollapsed = true">
              <DoubleRightOutlined />
            </button>
          </div>
          <RiskSidePanel
            v-model:tab="listTab"
            :wscd="wscd || selected.lybm"
            :adcd="adcd"
            :hazard-types="Object.keys(stats.hazardByType || {})"
            @open="onCardOpen"
          />
        </div>
      </aside>
    </div>

    <SectionProfileDrawer v-model:open="sectionOpen" :pid="sectionPid" :name="sectionName" />
    <FeatureDetailDrawer v-model:open="detailOpen" :tab="detailTab" :item="detailItem" />
    <GenerateConfirm
      :open="confirmOpen"
      :lybm="selected.lybm"
      :lymc="selected.lymc"
      :object-count="selected.objectCount"
      :population="selected.population"
      @confirm="onConfirmGenerate"
      @cancel="confirmOpen = false"
    />
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';
  import { DownOutlined, DoubleLeftOutlined, DoubleRightOutlined, GlobalOutlined } from '@ant-design/icons-vue';
  import FilterBar from './components/FilterBar.vue';
  import LayerControl from './components/LayerControl.vue';
  import MapCanvas from './components/MapCanvas.vue';
  import RiskSidePanel from './components/RiskSidePanel.vue';
  import SectionProfileDrawer from './components/SectionProfileDrawer.vue';
  import FeatureDetailDrawer from './components/FeatureDetailDrawer.vue';
  import GenerateConfirm from './components/GenerateConfirm.vue';
  import { getMapConfig, getMapFilters, getMapGeojson, getMapStats, IGeoJSON, IMapConfig, IMapFilters, IMapStats, MapLayer } from './ShOneMap.api';

  defineOptions({ name: 'ShOneMapBoard' });

  const props = defineProps<{
    boundLybm?: string;
  }>();

  const emit = defineEmits<{
    (e: 'selectWatershed', p: { lybm: string; lymc: string }): void;
    (e: 'generate', p: { lybm: string; lymc: string }): void;
  }>();

  const router = useRouter();

  const config = ref<IMapConfig | null>(null);
  const filters = reactive<IMapFilters>({ watersheds: [], counties: [], towns: [] });
  const stats = reactive<IMapStats>({
    watershedCount: 0,
    sectionCount: 0,
    preventionCount: 0,
    hazardCount: 0,
  });
  const geo = reactive<{
    watershed: IGeoJSON | null;
    section: IGeoJSON | null;
    prevention: IGeoJSON | null;
    hazard: IGeoJSON | null;
    river: IGeoJSON | null;
    water: IGeoJSON | null;
    danger: IGeoJSON | null;
    admin: IGeoJSON | null;
    village: IGeoJSON | null;
  }>({ watershed: null, section: null, prevention: null, hazard: null, river: null, water: null, danger: null, admin: null, village: null });
  const visible = reactive({ watershed: true, section: true, prevention: true, hazard: true, river: true, water: false, danger: false, admin: false, village: true });
  const categoryFilters = reactive<Record<string, string[]>>({});
  const mapType = ref<'img' | 'vec' | 'ter'>('img');
  const mapRef = ref<{ zoomIn: () => void; zoomOut: () => void; openFeaturePopup?: (layer: 'prevention' | 'hazard', id: string | number) => void } | null>(null);
  const leftCollapsed = ref(false);
  /** 图层控制卡片显隐：由顶部工具栏「图层控制」按钮切换 */
  const layerPanelVisible = ref(false);
  const rightCollapsed = ref(false);
  const listTab = ref<'prevention' | 'hazard'>('prevention');
  const filterMode = ref<'admin' | 'watershed'>('watershed');
  const wscd = ref('');
  const countyAdcd = ref('');
  const townAdcd = ref('');
  const loading = ref(false);
  const flyTo = ref<{ lat: number; lng: number; zoom?: number; key: number } | null>(null);
  const highlight = ref<{ lat: number; lng: number } | null>(null);
  const selected = reactive<{ lybm: string; lymc: string; objectCount?: number; population?: number }>({ lybm: '', lymc: '' });
  const confirmOpen = ref(false);
  const sectionOpen = ref(false);
  const sectionPid = ref('');
  const sectionName = ref('');
  const detailOpen = ref(false);
  const detailTab = ref<'prevention' | 'hazard'>('hazard');
  const detailId = ref('');
  const detailItem = computed(() => ({ id: detailId.value }));
  let lastBbox = '';
  let lastFetchedSectionKey = '';
  let lastFetchedHeavyKey = '';
  let bboxTimer: ReturnType<typeof setTimeout> | null = null;

  const adcd = computed(() => townAdcd.value || countyAdcd.value);
  const wsCount = computed(() => geo.watershed?.features?.length || 0);
  const secCount = computed(() => geo.section?.features?.length || 0);
  const poCount = computed(() => geo.prevention?.features?.length || 0);
  const hzCount = computed(() => geo.hazard?.features?.length || 0);
  // 扩展图层按 bbox 分页取，图层控制里的计数用全表总量（stats），避免随视野跳动
  const riverCount = computed(() => stats.riverCount || 0);
  const waterCount = computed(() => stats.waterCount || 0);
  const dangerCount = computed(() => stats.dangerCount || 0);
  const adminCount = computed(() => stats.adminCount || 0);
  const villageCount = computed(() => stats.villageCount || 0);
  const empty = computed(() => !loading.value && !wsCount.value && !poCount.value && !hzCount.value);

  function zoomIn() {
    mapRef.value?.zoomIn();
  }

  function zoomOut() {
    mapRef.value?.zoomOut();
  }

  watch(
    () => props.boundLybm,
    (v) => {
      if (v && v !== wscd.value) {
        const hit = filters.watersheds.find((w) => w.wscd === v);
        wscd.value = v;
        selected.lybm = v;
        selected.lymc = hit?.wsnm || v;
        loadGeo();
      }
    }
  );

  onMounted(async () => {
    loading.value = true;
    try {
      const [cfg, flt, st] = await Promise.all([getMapConfig(), getMapFilters(), getMapStats()]);
      config.value = cfg;
      filters.watersheds = flt?.watersheds || [];
      filters.counties = flt?.counties || [];
      filters.towns = flt?.towns || [];
      Object.assign(stats, st || {});
      initLegend(st);
      if (props.boundLybm) {
        wscd.value = props.boundLybm;
        selected.lybm = props.boundLybm;
        selected.lymc = filters.watersheds.find((w) => w.wscd === props.boundLybm)?.wsnm || props.boundLybm;
      }
      await loadGeo();
    } finally {
      loading.value = false;
    }
  });

  function initLegend(st?: IMapStats) {
    categoryFilters.section = Object.keys(st?.sectionByType || {});
    categoryFilters.prevention = Object.keys(st?.preventionByType || {});
    categoryFilters.hazard = Object.keys(st?.hazardByType || {});
  }

  async function loadGeo() {
    loading.value = true;
    try {
      const params = { wscd: wscd.value || undefined, adcd: adcd.value || undefined };
      const [ws, po, hz] = await Promise.all([
        getMapGeojson('watershed', params),
        getMapGeojson('prevention', params),
        getMapGeojson('hazard', params),
      ]);
      geo.watershed = ws;
      geo.prevention = po;
      geo.hazard = hz;
    } catch {
      geo.watershed = { type: 'FeatureCollection', features: [] };
      geo.prevention = { type: 'FeatureCollection', features: [] };
      geo.hazard = { type: 'FeatureCollection', features: [] };
    } finally {
      loading.value = false;
    }
    lastFetchedSectionKey = '';
    lastFetchedHeavyKey = '';
    await loadSections();
    await loadHeavyLayers();
  }

  /**
   * 断面线按需加载：选中流域按流域取；未选中时按当前视野 bbox 取（全图 7000+ 条一次拉取过大）。
   */
  async function loadSections() {
    if (!visible.section) {
      return;
    }
    const params: { wscd?: string; adcd?: string; bbox?: string } = { adcd: adcd.value || undefined };
    let key: string;
    if (wscd.value) {
      params.wscd = wscd.value;
      key = `wscd:${wscd.value}:${adcd.value || ''}`;
    } else {
      if (!lastBbox) {
        return; // 等待首次视野事件
      }
      params.bbox = lastBbox;
      key = `bbox:${lastBbox}:${adcd.value || ''}`;
    }
    if (key === lastFetchedSectionKey) {
      return;
    }
    lastFetchedSectionKey = key;
    try {
      geo.section = await getMapGeojson('section', params);
    } catch {
      geo.section = { type: 'FeatureCollection', features: [] };
    }
  }

  /**
   * 扩展图层（河流/水面/危险区/政区/沿河村落）按需加载：统一按当前视野 bbox 取，
   * 后端做简化 + GIST 过滤；共用一个去重 key（同参数一次拉全部可见层）。
   * 视野过大（省级概览）时不拉取——数万要素的传输与渲染会拖死页面，放大到流域/县级才加载。
   */
  async function loadHeavyLayers() {
    const heavy: MapLayer[] = ['river', 'water', 'danger', 'admin', 'village'];
    const on = heavy.filter((k) => visible[k]);
    if (!on.length) {
      return;
    }
    if (!lastBbox) {
      return; // 等待首次视野事件
    }
    const box = lastBbox.split(',').map(Number);
    const span = Math.max(box[2] - box[0], box[3] - box[1]);
    if (span > 6) {
      lastFetchedHeavyKey = 'skipped:' + lastBbox;
      return;
    }
    const params: Record<string, string> = { bbox: lastBbox, adcd: adcd.value || '' };
    if (wscd.value) {
      params.wscd = wscd.value;
    }
    const key = `${on.join(',')}|${params.wscd || ''}|${params.adcd}|${lastBbox}`;
    if (key === lastFetchedHeavyKey) {
      return;
    }
    lastFetchedHeavyKey = key;
    await Promise.all(
      on.map(async (k) => {
        try {
          (geo as any)[k] = await getMapGeojson(k, params);
        } catch {
          (geo as any)[k] = { type: 'FeatureCollection', features: [] };
        }
      })
    );
  }

  function onBoundsChange(p: { bbox: string }) {
    lastBbox = p.bbox;
    if ((!visible.section || wscd.value) && !heavyVisible()) {
      return;
    }
    if (bboxTimer) {
      clearTimeout(bboxTimer);
    }
    bboxTimer = setTimeout(() => {
      loadSections();
      loadHeavyLayers();
    }, 300);
  }

  /** 任一扩展图层可见即需要随视野刷新（wscd 选中时 river/water/admin 不受流域过滤，仍随视野刷新） */
  function heavyVisible(): boolean {
    return visible.river || visible.water || visible.danger || visible.admin || visible.village;
  }

  function applySelected(lybm: string, lymc: string, extra?: { objectCount?: number; population?: number }) {
    selected.lybm = lybm;
    selected.lymc = lymc || lybm;
    selected.objectCount = extra?.objectCount;
    selected.population = extra?.population;
    const hit = filters.watersheds.find((w) => w.wscd === lybm);
    if (hit) {
      selected.objectCount = extra?.objectCount ?? hit.objectCount;
      selected.population = extra?.population ?? hit.population;
    }
    emit('selectWatershed', { lybm, lymc: selected.lymc });
  }

  function onWscd(v: string) {
    wscd.value = v;
    if (v) {
      const hit = filters.watersheds.find((w) => w.wscd === v);
      applySelected(v, hit?.wsnm || v, { objectCount: hit?.objectCount, population: hit?.population });
    } else {
      selected.lybm = '';
      selected.lymc = '';
    }
    loadGeo();
  }

  function onCounty(v: string) {
    if (countyAdcd.value === v) {
      return; // 流域点选会连发 county/town/wscd 三个事件，值未变时不重复加载，避免旧响应覆盖新数据
    }
    countyAdcd.value = v;
    townAdcd.value = '';
    loadGeo();
  }

  function onTown(v: string) {
    if (townAdcd.value === v) {
      return;
    }
    townAdcd.value = v;
    loadGeo();
  }

  function resetFilter() {
    wscd.value = '';
    countyAdcd.value = '';
    townAdcd.value = '';
    selected.lybm = '';
    selected.lymc = '';
    loadGeo();
  }

  function onToggleLayer(key: MapLayer, on: boolean) {
    visible[key] = on;
    if (key === 'section' && on) {
      lastFetchedSectionKey = '';
      loadSections();
    }
    if (heavyKeys().includes(key) && on) {
      lastFetchedHeavyKey = ''; // 重新打开时按当前视野刷新
      loadHeavyLayers();
    }
  }

  /** 大类开关：一键切换组内全部图层显隐；开启时对涉及图层触发按需加载 */
  function onToggleGroup(keys: string[], on: boolean) {
    for (const k of keys) {
      visible[k as MapLayer] = on;
    }
    if (on) {
      if (keys.includes('section')) {
        lastFetchedSectionKey = '';
        loadSections();
      }
      if (keys.some((k) => heavyKeys().includes(k))) {
        lastFetchedHeavyKey = '';
        loadHeavyLayers();
      }
    }
  }

  function heavyKeys(): MapLayer[] {
    return ['river', 'water', 'danger', 'admin', 'village'];
  }

  function onToggleType(layer: 'section' | 'prevention' | 'hazard', value: string) {
    const cur = new Set(categoryFilters[layer] || []);
    if (cur.has(value)) {
      cur.delete(value);
    } else {
      cur.add(value);
    }
    categoryFilters[layer] = Array.from(cur);
  }

  function onToggleTypeGroup(layer: 'section' | 'prevention' | 'hazard', values: string[], on: boolean) {
    categoryFilters[layer] = on ? [...values] : [];
  }

  function onMapWatershed(p: { lybm: string; lymc: string; objectCount?: number; population?: number }) {
    if (!p.lybm) {
      return;
    }
    // 流域面覆盖全图，误点空白区域也会命中：这里只做高亮选中并同步右侧列表，
    // 不再自动过滤图层、也不自动弹出「生成报告」确认框（需要时用工具栏按钮主动触发）
    applySelected(p.lybm, p.lymc, p);
  }

  function onFeatureClick(p: { layer: 'prevention' | 'hazard'; props: any }) {
    // 详情由图层自身的弹出窗口展示，这里仅同步选中的小流域
    const lybm = p.props?.wscd;
    if (lybm && !selected.lybm) {
      wscd.value = lybm;
      applySelected(lybm, p.props?.wsnm || lybm);
    }
  }

  function onSectionClick(p: { props: any }) {
    const propsData = p.props || {};
    if (propsData.wscd && !selected.lybm) {
      applySelected(propsData.wscd, propsData.wsnm || propsData.wscd);
    }
    sectionPid.value = String(propsData.pid || '');
    sectionName.value = String(propsData.name || propsData.pid || '断面剖面');
    sectionOpen.value = true;
  }

  /** 地图弹窗「查看详情」：打开要素详情抽屉（含调查成果、现场照片/视频） */
  function onOpenDetail(p: { layer: 'prevention' | 'hazard'; id: string }) {
    detailTab.value = p.layer;
    detailId.value = p.id;
    detailOpen.value = true;
  }

  function firstCoordinate(geometry: any): [number, number] | null {
    if (!geometry?.coordinates) {
      return null;
    }
    let c: any = geometry.coordinates;
    while (Array.isArray(c) && Array.isArray(c[0])) {
      c = c[0];
    }
    if (Array.isArray(c) && c.length >= 2 && typeof c[0] === 'number') {
      return [c[0], c[1]];
    }
    return null;
  }

  function onLocate(_tab: 'prevention' | 'hazard', item: any) {
    const lng = Number(item.lgtd);
    const lat = Number(item.lttd);
    if (Number.isFinite(lng) && Number.isFinite(lat)) {
      flyTo.value = { lat, lng, zoom: 15, key: Date.now() };
      highlight.value = { lat, lng };
      return;
    }
    const pid = String(item.fcd || item.obj_pid || item.pid || item.code || '');
    const fc = _tab === 'prevention' ? geo.prevention : geo.hazard;
    const feat = fc?.features?.find((f: any) => String(f.properties?.pid || '') === pid);
    const coord = firstCoordinate(feat?.geometry);
    if (coord) {
      flyTo.value = { lat: coord[1], lng: coord[0], zoom: 15, key: Date.now() };
      highlight.value = { lat: coord[1], lng: coord[0] };
    }
  }

  /** 列表卡片点击：地图定位到要素并在其上弹出详情窗口 */
  function onCardOpen(tab: 'prevention' | 'hazard', item: any) {
    onLocate(tab, item);
    mapRef.value?.openFeaturePopup?.(tab, item.id);
  }

  function openConfirm() {
    if (!selected.lybm) {
      return;
    }
    confirmOpen.value = true;
  }

  function onConfirmGenerate() {
    confirmOpen.value = false;
    const payload = { lybm: selected.lybm, lymc: selected.lymc };
    emit('generate', payload);
    router.push({
      path: '/super/airag/shreport/ShReportAssistant',
      query: { lybm: payload.lybm, lymc: payload.lymc, action: 'generate' },
    });
  }
</script>

<style lang="less" scoped>
  .one-map-board {
    position: relative;
    width: 100%;
    height: 100%;
    min-height: 0;
    overflow: hidden;
    background: #dbe4ee;

    .om-map {
      position: absolute;
      inset: 0;
      display: flex;
      flex-direction: column;

      :deep(.map-canvas) {
        flex: 1;
        min-height: 0;
        height: 100%;
      }

      .map-spin {
        position: absolute;
        inset: 0;
        z-index: 600;
        display: flex;
        align-items: center;
        justify-content: center;
        background: rgba(255, 255, 255, 0.28);
        pointer-events: none;
      }

      .empty-mask {
        position: absolute;
        inset: 0;
        display: flex;
        align-items: center;
        justify-content: center;
        pointer-events: none;
        color: #64748b;
        font-size: 13px;
      }
    }

    .om-overlay {
      position: absolute;
      inset: 0;
      z-index: 700;
      pointer-events: none;

      /* 隐藏各浮动面板滚动条，保留滚动能力 */
      :deep(::-webkit-scrollbar) {
        width: 0;
        height: 0;
        display: none;
      }

      :deep(*) {
        scrollbar-width: none;
        -ms-overflow-style: none;
      }
    }

    .om-float,
    .om-tools,
    .om-toolbar,
    .om-layer-toggle,
    .om-map-ctrls,
    .dock-fab {
      pointer-events: auto;
    }

    .om-left,
    .om-right {
      pointer-events: none;
    }

    .om-left > *,
    .om-right > * {
      pointer-events: auto;
    }

    .float-card {
      position: relative;
      color: #1e293b;
      background: rgba(255, 255, 255, 0.42);
      backdrop-filter: blur(18px) saturate(1.5);
      -webkit-backdrop-filter: blur(18px) saturate(1.5);
      border: 1px solid rgba(255, 255, 255, 0.5);
      border-radius: 10px;
      box-shadow: 0 8px 20px rgba(15, 23, 42, 0.12);
      overflow: hidden;
    }

    .card-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      min-height: 40px;
      padding: 8px 10px 8px 12px;
      font-size: 13px;
      font-weight: 600;
      color: #0f172a;
      background: rgba(255, 255, 255, 0.18);
      border-bottom: 1px solid rgba(255, 255, 255, 0.34);
      text-shadow: 0 1px 1px rgba(255, 255, 255, 0.55);
    }

    .icon-btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 26px;
      height: 26px;
      padding: 0;
      color: #475569;
      cursor: pointer;
      background: rgba(255, 255, 255, 0.6);
      border: 1px solid rgba(148, 163, 184, 0.2);
      border-radius: 8px;
      line-height: 1;
      transition: color 0.2s ease, background-color 0.2s ease, border-color 0.2s ease;

      &:hover {
        color: #1d4ed8;
        background: rgba(255, 255, 255, 0.94);
        border-color: rgba(147, 197, 253, 0.8);
      }

      &:focus-visible {
        outline: 2px solid #2563eb;
        outline-offset: 2px;
      }
    }

    /* 「筛选」表头与 政区/流域 tab 合并为一行 */
    .card-head.region-head {
      padding: 6px 8px;
      background: rgba(255, 255, 255, 0.14);

      .region-tabs {
        flex: 1;
        display: flex;
        margin-right: 8px;
        padding: 2px;
        background: rgba(255, 255, 255, 0.34);
        border: 1px solid rgba(255, 255, 255, 0.42);
        border-radius: 8px;
        box-shadow: inset 0 1px 2px rgba(15, 23, 42, 0.06);

        button {
          flex: 1;
          border: 0;
          background: transparent;
          padding: 4px 0;
          font-size: 12px;
          font-weight: 500;
          color: #1e293b;
          border-radius: 6px;
          cursor: pointer;
          transition: color 0.2s ease, background-color 0.2s ease, box-shadow 0.2s ease;

          &:hover {
            color: #1d4ed8;
          }

          &.on {
            background: rgba(255, 255, 255, 0.94);
            color: #1d4ed8;
            font-weight: 700;
            box-shadow: 0 2px 6px -2px rgba(37, 99, 235, 0.35), 0 1px 2px rgba(15, 23, 42, 0.1);
          }
        }
      }
    }

    /* 「对象列表」表头与 防治对象/隐患要素 tab 合并为一行 */
    .card-head.list-head {
      padding: 0 8px 0 0;
      background: rgba(255, 255, 255, 0.14);
      border-bottom: 0;

      .list-tabs {
        flex: 1;
        display: flex;
        border-bottom: 1px solid rgba(255, 255, 255, 0.34);

        button {
          flex: 1;
          border: 0;
          background: transparent;
          padding: 10px 0;
          font-size: 13px;
          font-weight: 600;
          color: #1e293b;
          cursor: pointer;
          border-bottom: 2px solid transparent;
          transition: color 0.2s ease, border-color 0.2s ease;

          &:hover {
            color: #1d4ed8;
          }

          &.on {
            color: #1d4ed8;
            font-weight: 700;
            border-bottom-color: #2563eb;
          }
        }
      }
    }

    .dock-fab {
      padding: 8px 10px;
      font-size: 12px;
      font-weight: 600;
      color: #1d4ed8;
      cursor: pointer;
      background: linear-gradient(145deg, rgba(255, 255, 255, 0.92), rgba(240, 247, 255, 0.8));
      border: 1px solid rgba(255, 255, 255, 0.92);
      border-radius: 10px;
      box-shadow: 0 12px 26px -14px rgba(15, 23, 42, 0.45), inset 0 1px 0 rgba(255, 255, 255, 0.95);
      backdrop-filter: blur(20px) saturate(1.5);
      -webkit-backdrop-filter: blur(20px) saturate(1.5);
      transition: color 0.2s ease, background-color 0.2s ease, transform 0.2s ease, box-shadow 0.2s ease;

      &:hover {
        color: #1e40af;
        background: #fff;
        box-shadow: 0 16px 30px -16px rgba(37, 99, 235, 0.5), inset 0 1px 0 rgba(255, 255, 255, 0.98);
        transform: translateY(-1px);
      }
    }

    .om-left {
      position: absolute;
      top: 12px;
      left: 12px;
      bottom: 12px;
      width: 320px;
      display: flex;
      flex-direction: column;
      gap: 10px;

      &.collapsed {
        width: auto;
        bottom: auto;
      }

      .region-card {
        flex: 1;
        min-height: 0;
        display: flex;
        flex-direction: column;

        :deep(.filter-bar) {
          flex: 1;
          min-height: 0;
          padding: 8px 0 0;
        }
      }

      /** 流域统计条：流域 tab 底部 */
      .map-stats {
        flex: 0 0 auto;
        padding: 7px 12px;
        font-size: 12px;
        font-weight: 500;
        color: #1e293b;
        text-shadow: 0 1px 1px rgba(255, 255, 255, 0.55);
        border-top: 1px solid rgba(255, 255, 255, 0.34);
        background: rgba(255, 255, 255, 0.2);
        text-align: center;
        white-space: nowrap;
      }
    }

    /** 图层控制：地球按钮与面板表头融合，面板从表头下方无缝展开 */
    .layer-wrap {
      position: absolute;
      top: 12px;
      left: 344px;
      width: auto;
      z-index: 30;
      pointer-events: auto;
      background: rgba(255, 255, 255, 0.88);
      backdrop-filter: blur(18px) saturate(1.5);
      -webkit-backdrop-filter: blur(18px) saturate(1.5);
      border: 1px solid rgba(255, 255, 255, 0.5);
      border-radius: 10px;
      box-shadow: 0 10px 28px rgba(15, 23, 42, 0.16);
      overflow: hidden;
    }

    .om-left.collapsed ~ .layer-wrap {
      left: 72px;
    }

    .layer-head {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 5px 8px;
    }

    .layer-wrap.open .layer-head {
      border-bottom: 1px solid #eef1f6;
    }

    .lh-title {
      flex: 1 1 auto;
      font-size: 13px;
      font-weight: 600;
      color: #0f172a;
      user-select: none;
    }

    .chev {
      color: #64748b;
      transition: transform 0.2s;
      line-height: 1;

      &.open {
        transform: rotate(180deg);
      }
    }

    .layer-body {
      width: 320px;
      max-height: calc(100vh - 170px);
      overflow: auto;

      /* 面板内嵌时隐藏 LayerControl 自带表头（由融合表头替代），内容区自适应高度 */
      :deep(.lc-head),
      :deep(.lc-resize) {
        display: none;
      }

      :deep(.lc-body) {
        height: auto !important;
        max-height: none;
      }
    }

    .layer-pop-enter-active,
    .layer-pop-leave-active {
      transition: opacity 0.18s ease, transform 0.18s ease;
      transform-origin: top left;
    }

    .layer-pop-enter-from,
    .layer-pop-leave-to {
      opacity: 0;
      transform: translateY(-10px) scale(0.97);
    }

    .layer-pop-enter-active,
    .layer-pop-leave-active {
      transition: opacity 0.18s ease, transform 0.18s ease;
    }

    .layer-pop-enter-from,
    .layer-pop-leave-to {
      opacity: 0;
      transform: translateY(-12px) translateX(8px) scale(0.95);
    }

    .om-left.collapsed ~ .layer-pop {
      left: 72px;
    }

    .om-right {
      position: absolute;
      top: 12px;
      right: 12px;
      bottom: 12px;
      width: 300px;
      display: flex;
      flex-direction: column;

      &.collapsed {
        bottom: auto;
        width: auto;
      }

      .risk-card {
        flex: 1;
        min-height: 0;
        display: flex;
        flex-direction: column;

        :deep(.risk-side) {
          flex: 1;
          min-height: 0;
        }
      }
    }

    .om-tools {
      position: absolute;
      top: 12px;
      left: 344px;
      display: flex;
      align-items: center;
      gap: 8px;
      width: max-content;
      pointer-events: none;
    }

    .om-left.collapsed ~ .om-tools {
      left: 72px;
    }

    .om-toolbar {
      width: max-content;
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 6px 8px;
      background: rgba(255, 255, 255, 0.42);
      backdrop-filter: blur(18px) saturate(1.5);
      -webkit-backdrop-filter: blur(18px) saturate(1.5);
      border: 1px solid rgba(255, 255, 255, 0.5);
      border-radius: 10px;
      box-shadow: 0 8px 20px rgba(15, 23, 42, 0.12);
      pointer-events: auto;

      .stats {
        font-size: 12px;
        color: #64748b;
        white-space: nowrap;
      }
    }

    .om-map-ctrls {
      position: absolute;
      /* 摆放到右侧面板（300px 宽 + 12px 边距）左侧，避免与面板叠压 */
      right: 324px;
      bottom: 12px;
      display: flex;
      align-items: center;
      gap: 8px;
      z-index: 800;
    }

    /* 右侧面板收起后，控件移回右下角 */
    .one-map-board:has(.om-right.collapsed) .om-map-ctrls {
      right: 12px;
    }

    .om-zoom {
      display: flex;
      overflow: hidden;
      background: rgba(255, 255, 255, 0.42);
      backdrop-filter: blur(18px) saturate(1.5);
      -webkit-backdrop-filter: blur(18px) saturate(1.5);
      border: 1px solid rgba(255, 255, 255, 0.5);
      border-radius: 10px;
      box-shadow: 0 8px 20px rgba(15, 23, 42, 0.12);

      button {
        width: 32px;
        height: 32px;
        border: 0;
        border-right: 1px solid #e2e8f0;
        background: transparent;
        color: #334155;
        font-size: 18px;
        line-height: 1;
        cursor: pointer;

        &:last-child {
          border-right: 0;
        }

        &:hover {
          background: #f8fafc;
        }
      }
    }
  }
</style>

<style lang="less">
  // 两侧玻璃面板内部表单、树、列表的文字对比度：子组件用全局样式覆盖，限定在一张图容器内
  .one-map-board {
    .om-left .region-head .ant-btn {
      font-weight: 600;
      border-radius: 8px;

      &:not(:disabled) {
        color: #fff;
        background: linear-gradient(135deg, #2563eb, #4f46e5);
        border-color: transparent;
        box-shadow: 0 6px 14px -8px rgba(37, 99, 235, 0.7);
      }

      &:disabled {
        color: #475569 !important;
        background: rgba(255, 255, 255, 0.66) !important;
        border-color: rgba(148, 163, 184, 0.3) !important;
        opacity: 1 !important;
      }
    }

    .om-left .filter-bar {
      .search-row {
        .ant-input-affix-wrapper,
        .ant-input {
          color: #0f172a;
          background: rgba(255, 255, 255, 0.92);
          border-color: rgba(148, 163, 184, 0.38);
        }

        .ant-input-affix-wrapper:hover,
        .ant-input-affix-wrapper-focused {
          border-color: #93c5fd;
          box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.1);
        }

        .ant-input::placeholder {
          color: #64748b;
        }

        .ant-btn {
          color: #1e293b;
          background: rgba(255, 255, 255, 0.9);
          border-color: rgba(148, 163, 184, 0.38);

          &:hover {
            color: #1d4ed8;
            border-color: #93c5fd;
          }
        }
      }

      .pane {
        background: rgba(255, 255, 255, 0.16);
        border-top: 1px solid rgba(255, 255, 255, 0.34);
      }

      .tree-col {
        .ant-tree {
          color: #1e293b;
          background: transparent;
        }

        .ant-tree-switcher {
          color: #1e293b;
        }

        .ant-tree-node-content-wrapper {
          color: #1e293b;
          border-radius: 6px;
          text-shadow: 0 1px 1px rgba(255, 255, 255, 0.45);
          transition: background-color 0.18s ease, color 0.18s ease;

          &:hover {
            background: rgba(255, 255, 255, 0.32);
          }
        }

        .ant-tree-node-selected {
          color: #1d4ed8 !important;
          font-weight: 600;
          background: rgba(37, 99, 235, 0.14) !important;
        }

        .ant-tree-treenode-selected {
          background: transparent;
        }
      }

      .ws-tile {
        background: rgba(255, 255, 255, 0.8);
        border: 1px solid rgba(255, 255, 255, 0.52);
        box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
        transition: border-color 0.18s ease, background-color 0.18s ease, box-shadow 0.18s ease,
          transform 0.18s ease;

        &:hover {
          background: rgba(255, 255, 255, 0.94);
          border-color: rgba(147, 197, 253, 0.9);
          box-shadow: 0 8px 18px -14px rgba(37, 99, 235, 0.45);
          transform: translateY(-1px);
        }

        &.on {
          background: rgba(219, 234, 254, 0.92);
          border-color: #2563eb;
          box-shadow: 0 8px 18px -14px rgba(37, 99, 235, 0.55), inset 0 0 0 1px rgba(37, 99, 235, 0.12);
        }

        .nm {
          color: #0f172a;
        }

        .meta {
          color: #334155;
        }
      }

      .empty {
        color: #64748b;
      }
    }

    .om-right .risk-side {
      .search {
        .ant-input-affix-wrapper,
        .ant-input {
          color: #0f172a;
          background: rgba(255, 255, 255, 0.92);
          border-color: rgba(148, 163, 184, 0.38);
        }

        .ant-input-affix-wrapper:hover,
        .ant-input-affix-wrapper-focused {
          border-color: #93c5fd;
          box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.1);
        }

        .ant-input::placeholder {
          color: #64748b;
        }

        .ant-select-selector {
          color: #1e293b;
          background: rgba(255, 255, 255, 0.9);
          border-color: rgba(148, 163, 184, 0.38);
        }

        .ant-select-selection-placeholder {
          color: #64748b;
        }

        .ant-select-selection-item {
          color: #1e293b;
        }

        .ant-select-arrow {
          color: #475569;
        }

        .ant-select-clear {
          color: #64748b;
          background: rgba(255, 255, 255, 0.9);
        }
      }

      .empty {
        color: #475569;
      }

      .card {
        background: rgba(255, 255, 255, 0.8);
        border: 1px solid rgba(255, 255, 255, 0.52);
        box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
        transition: border-color 0.18s ease, background-color 0.18s ease, box-shadow 0.18s ease;

        &:hover {
          background: rgba(255, 255, 255, 0.95);
          border-color: rgba(147, 197, 253, 0.9);
          box-shadow: 0 10px 22px -16px rgba(37, 99, 235, 0.5);
        }

        .seq {
          color: #334155;
          background: rgba(226, 232, 240, 0.92);
        }

        .card-title .name {
          color: #0f172a;
          font-weight: 700;
        }

        .card-title .tag {
          color: #fff;
          font-weight: 600;
          background-image: linear-gradient(rgba(15, 23, 42, 0.38), rgba(15, 23, 42, 0.38));
          text-shadow: 0 1px 1px rgba(15, 23, 42, 0.45);
          box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.22);
        }

        .card-meta {
          color: #334155;
          font-weight: 500;
        }
      }

      .pager {
        background: rgba(255, 255, 255, 0.14);
        border-top: 1px solid rgba(255, 255, 255, 0.34);

        .ant-pagination {
          margin: 0;
        }

        .ant-pagination-item {
          background: rgba(255, 255, 255, 0.78);
          border-color: rgba(255, 255, 255, 0.56);

          a {
            color: #334155;
          }
        }

        .ant-pagination-item-active {
          background: rgba(37, 99, 235, 0.12);
          border-color: #2563eb;

          a {
            color: #1d4ed8;
            font-weight: 600;
          }
        }

        .ant-pagination-prev .ant-pagination-item-link,
        .ant-pagination-next .ant-pagination-item-link {
          color: #334155;
        }

        .ant-pagination-disabled .ant-pagination-item-link {
          color: #94a3b8;
        }
      }
    }
  }
</style>
