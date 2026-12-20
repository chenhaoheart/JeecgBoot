<template>
  <div class="layer-ctrl" :class="{ collapsed }">
    <div class="lc-head">
      <span>图层</span>
      <button type="button" class="lc-toggle" :title="collapsed ? '展开图层' : '收起图层'" @click="collapsed = !collapsed">
        <UpOutlined v-if="!collapsed" />
        <DownOutlined v-else />
      </button>
    </div>
    <div v-show="!collapsed" class="lc-body" :style="{ height: bodyHeight + 'px' }">
      <div v-for="g in groups" :key="g.title" class="lc-group">
        <div class="lc-row group">
          <a-switch
            size="small"
            class="layer-switch"
            :class="{ 'is-partial': g.indeterminate }"
            :checked="g.checked"
            @change="(checked: any) => emit('toggleGroup', g.keys, !!checked)"
          />
          <span class="g-title" @click="toggleGroupCollapse(g.title)">{{ g.title }}</span>
          <span class="n">{{ g.onCount }}/{{ g.keys.length }}</span>
          <span class="chev" :class="{ open: !collapsedGroups[g.title] }" @click="toggleGroupCollapse(g.title)">
            <DownOutlined />
          </span>
        </div>
        <template v-if="!collapsedGroups[g.title]">
          <label v-for="ly in g.items" :key="ly.key" class="lc-row member">
            <a-checkbox :checked="visible[ly.key]" @change="(e: any) => emit('toggle', ly.key, e.target.checked)" />
            <span class="dot" :style="{ background: ly.color }"></span>
            <span>{{ ly.label }}</span>
            <span class="n">{{ ly.count }}</span>
          </label>
        </template>
      </div>

      <div v-if="legendGroups.length" class="lc-title sub">图例筛选</div>
      <div v-for="lg in legendGroups" :key="lg.title" class="lc-legend-group">
        <div class="lc-legend-title" @click="toggleLegendCollapse(lg.title)">
          <span class="legend-switch" @click.stop>
            <a-switch
              size="small"
              class="layer-switch"
              :class="{ 'is-partial': lg.indeterminate }"
              :checked="lg.checked"
              @change="(checked: any) => emit('toggleTypeGroup', lg.layer, lg.values, !!checked)"
            />
          </span>
          <span class="legend-name">{{ lg.title }}</span>
          <span class="n">{{ lg.onCount }}/{{ lg.items.length }}</span>
          <span class="chev" :class="{ open: !collapsedLegend[lg.title] }">
            <DownOutlined />
          </span>
        </div>
        <template v-if="!collapsedLegend[lg.title]">
          <label v-for="it in lg.items" :key="it.layer + it.value" class="lc-row legend">
            <a-checkbox :checked="isOn(it.layer, it.value)" @change="() => emit('toggleType', it.layer, it.value)" />
            <span class="dot" :style="{ background: it.color }"></span>
            <span>{{ it.value }}</span>
            <span class="n">{{ it.count }}</span>
          </label>
        </template>
      </div>
    </div>
    <div v-if="!collapsed" class="lc-resize" title="拖动调整高度" @mousedown="onResizeStart"></div>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onBeforeUnmount, ref } from 'vue';
  import { DownOutlined, UpOutlined } from '@ant-design/icons-vue';
  import { HAZARD_TYPE_COLORS, PREVENTION_TYPE_COLORS, SECTION_TYPE_COLORS, typeColor } from '../mapStyles';

  defineOptions({ name: 'ShOneMapLayerControl' });

  const props = defineProps<{
    visible: {
      watershed: boolean;
      section: boolean;
      prevention: boolean;
      hazard: boolean;
      river: boolean;
      water: boolean;
      danger: boolean;
      admin: boolean;
      village: boolean;
    };
    sectionTypes: Record<string, number>;
    preventionTypes: Record<string, number>;
    hazardTypes: Record<string, number>;
    categoryFilters: Record<string, string[]>;
    watershedCount: number;
    sectionCount: number;
    preventionCount: number;
    hazardCount: number;
    riverCount?: number;
    waterCount?: number;
    dangerCount?: number;
    adminCount?: number;
    villageCount?: number;
  }>();

  const emit = defineEmits<{
    (e: 'toggle', key: string, on: boolean): void;
    (e: 'toggleGroup', keys: string[], on: boolean): void;
    (e: 'toggleType', layer: 'section' | 'prevention' | 'hazard', value: string): void;
    (e: 'toggleTypeGroup', layer: 'section' | 'prevention' | 'hazard', values: string[], on: boolean): void;
  }>();

  const collapsed = ref(false);
  const bodyHeight = ref(220);

  /** 分组折叠状态（点击组标题/箭头收起展开，勾选框独立控制显隐） */
  const collapsedGroups = ref<Record<string, boolean>>({});
  const collapsedLegend = ref<Record<string, boolean>>({});
  function toggleGroupCollapse(title: string) {
    collapsedGroups.value[title] = !collapsedGroups.value[title];
  }
  function toggleLegendCollapse(title: string) {
    collapsedLegend.value[title] = !collapsedLegend.value[title];
  }

  const layers = computed(() => [
    { key: 'watershed' as const, label: '小流域', color: '#2563eb', count: props.watershedCount },
    { key: 'section' as const, label: '断面平面位置', color: '#e11d48', count: props.sectionCount },
    { key: 'prevention' as const, label: '防治对象', color: '#10b981', count: props.preventionCount },
    { key: 'hazard' as const, label: '隐患要素', color: '#ef4444', count: props.hazardCount },
    { key: 'river' as const, label: '河流线', color: '#1d7bd0', count: props.riverCount || 0 },
    { key: 'water' as const, label: '水面', color: '#7cc3ea', count: props.waterCount || 0 },
    { key: 'danger' as const, label: '危险区', color: '#f97316', count: props.dangerCount || 0 },
    { key: 'admin' as const, label: '政区点', color: '#94a3b8', count: props.adminCount || 0 },
    { key: 'village' as const, label: '沿河村落', color: '#0d9488', count: props.villageCount || 0 },
  ]);

  /** 图层大类分组：大类勾选框一键控制组内显隐 */
  const GROUP_DEFS: { title: string; keys: string[] }[] = [
    { title: '流域业务', keys: ['watershed', 'section', 'prevention', 'hazard'] },
    { title: '河流水系', keys: ['river', 'water'] },
    { title: '危险区', keys: ['danger'] },
    { title: '政区村落', keys: ['admin', 'village'] },
  ];

  const groups = computed(() => {
    const byKey = new Map(layers.value.map((l) => [l.key, l]));
    return GROUP_DEFS.map((g) => {
      const items = g.keys.map((k) => byKey.get(k)!).filter(Boolean);
      const onCount = g.keys.filter((k) => props.visible[k as keyof typeof props.visible]).length;
      return {
        title: g.title,
        keys: g.keys,
        items,
        onCount,
        checked: onCount === g.keys.length,
        indeterminate: onCount > 0 && onCount < g.keys.length,
      };
    });
  });

  /** 图例筛选按图层分组：断面 / 防治对象 / 隐患要素（图层隐藏时整组不显示） */
  const legendGroups = computed(() => {
    const build = (
      title: string,
      layer: 'section' | 'prevention' | 'hazard',
      types: Record<string, number>,
      fallback: string
    ) => {
      if (!props.visible[layer]) {
        return null;
      }
      const entries = Object.entries(types || {});
      if (!entries.length) {
        return null;
      }
      const items = entries.map(([value, count]) => ({
        layer,
        value,
        color: typeColor(layer, value, fallback),
        count,
      }));
      const values = items.map((item) => item.value);
      const onCount = values.filter((value) => isOn(layer, value)).length;
      return {
        title,
        layer,
        values,
        items,
        onCount,
        checked: onCount === values.length,
        indeterminate: onCount > 0 && onCount < values.length,
      };
    };
    return [
      build('断面', 'section', props.sectionTypes, SECTION_TYPE_COLORS['横断面']),
      build('防治对象', 'prevention', props.preventionTypes, PREVENTION_TYPE_COLORS['其他']),
      build('隐患要素', 'hazard', props.hazardTypes, HAZARD_TYPE_COLORS['跨沟道路']),
    ].filter(Boolean) as {
      title: string;
      layer: 'section' | 'prevention' | 'hazard';
      values: string[];
      items: { layer: 'section' | 'prevention' | 'hazard'; value: string; color: string; count: number }[];
      onCount: number;
      checked: boolean;
      indeterminate: boolean;
    }[];
  });

  const legendItems = computed(() => legendGroups.value.flatMap((g) => g.items));

  function isOn(layer: string, value: string) {
    const cur = props.categoryFilters[layer];
    return !cur || cur.includes(value);
  }

  let dragging = false;
  let startY = 0;
  let startH = 0;

  function onResizeStart(e: MouseEvent) {
    e.preventDefault();
    dragging = true;
    startY = e.clientY;
    startH = bodyHeight.value;
    window.addEventListener('mousemove', onResizeMove);
    window.addEventListener('mouseup', onResizeEnd);
  }

  function onResizeMove(e: MouseEvent) {
    if (!dragging) {
      return;
    }
    bodyHeight.value = Math.min(480, Math.max(96, startH + e.clientY - startY));
  }

  function onResizeEnd() {
    dragging = false;
    window.removeEventListener('mousemove', onResizeMove);
    window.removeEventListener('mouseup', onResizeEnd);
  }

  onBeforeUnmount(onResizeEnd);
</script>

<style lang="less" scoped>
  .layer-ctrl {
    display: flex;
    flex-direction: column;
    min-height: 0;
    font-size: 12px;
    color: #334155;

    &.collapsed {
      .lc-head {
        border-bottom: 0;
      }
    }

    .lc-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 12px;
      font-weight: 600;
      color: #0f172a;
      border-bottom: 1px solid #eef1f6;
    }

    .lc-toggle {
      border: 0;
      background: transparent;
      padding: 0 2px;
      color: #64748b;
      cursor: pointer;
      line-height: 1;
    }

    .lc-body {
      overflow: auto;
      padding: 8px 12px 4px;
    }

    .lc-title.sub {
      margin: 8px 0 6px;
      font-weight: 500;
      color: #64748b;
    }

    .lc-legend-group {
      margin-bottom: 6px;

      .lc-legend-title {
        display: flex;
        align-items: center;
        gap: 6px;
        margin: 6px 0 3px;
        font-weight: 600;
        color: #0f172a;
        cursor: pointer;
        user-select: none;

        .legend-switch {
          display: inline-flex;
          flex: none;
          align-items: center;
        }

        .legend-name {
          flex: 1 1 auto;
          min-width: 0;
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }

        .n {
          flex: none;
          color: #64748b;
          font-size: 11px;
          font-weight: 400;
          white-space: nowrap;
        }

        &:hover {
          color: #2563eb;
        }

        .chev {
          flex: none;
          color: #94a3b8;
          transition: transform 0.2s;
          line-height: 1;

          &.open {
            transform: rotate(180deg);
          }
        }
      }

      .lc-row.legend {
        padding-left: 8px;
        margin-bottom: 4px;
      }
    }

    .lc-group {
      margin-bottom: 6px;

      .lc-row.group {
        font-weight: 600;
        color: #0f172a;
        margin-bottom: 3px;

        .g-title {
          flex: 1 1 auto;
          cursor: pointer;
          user-select: none;

          &:hover {
            color: #2563eb;
          }
        }

        .n {
          color: #64748b;
          font-weight: 400;
        }

        .chev {
          flex: 0 0 auto;
          color: #94a3b8;
          cursor: pointer;
          transition: transform 0.2s;
          line-height: 1;

          &.open {
            transform: rotate(180deg);
          }
        }
      }

      .lc-row.member {
        padding-left: 22px;
      }
    }

    .layer-switch {
      flex: none;
      min-width: 26px;

      &.is-partial {
        background-color: #f59e0b !important;
      }
    }

    .lc-row {
      display: flex;
      align-items: center;
      gap: 6px;
      margin-bottom: 6px;
      cursor: pointer;

      .dot {
        width: 8px;
        height: 8px;
        border-radius: 50%;
        flex: 0 0 auto;
      }

      .n {
        margin-left: auto;
        color: #64748b;
      }
    }

    .lc-resize {
      flex: 0 0 8px;
      cursor: ns-resize;
      background: linear-gradient(to bottom, transparent, rgba(148, 163, 184, 0.35));
      border-radius: 0 0 10px 10px;

      &:hover {
        background: linear-gradient(to bottom, transparent, rgba(37, 99, 235, 0.35));
      }
    }
  }
</style>
