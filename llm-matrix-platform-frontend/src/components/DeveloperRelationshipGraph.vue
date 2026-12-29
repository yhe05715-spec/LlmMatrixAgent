<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { DiagnosticTable } from '../api/admin'
import { diagnosticFieldLabel } from '../diagnosticFieldLabels'
import { tableGroups, tableTitles, type DiagnosticRelation } from '../diagnosticRelationships'

const props = defineProps<{
  tables: DiagnosticTable[]
  relations: DiagnosticRelation[]
  selected: string
}>()
const emit = defineEmits<{
  select: [table: string]
  structure: [table: string]
  rows: [table: string]
}>()
const focused = ref(false)
const selectedRelation = ref('')
const hoveredRelation = ref('')
const tableByName = computed(() => new Map(props.tables.map(table => [table.name, table])))
const adjacent = computed(() => props.relations.filter(edge => edge.source === props.selected || edge.target === props.selected))
const neighbors = computed(() => new Set([props.selected, ...adjacent.value.flatMap(edge => [edge.source, edge.target])]))
const activeEdge = computed(() => adjacent.value.find(edge => edge.id === selectedRelation.value) ?? adjacent.value[0])

watch(() => props.selected, () => {
  if (!adjacent.value.some(edge => edge.id === selectedRelation.value)) selectedRelation.value = ''
  hoveredRelation.value = ''
})

function title(name: string) {
  return Object.hasOwn(tableTitles, name) ? tableTitles[name] : '其他表'
}

function selectTable(name: string) {
  if (name === props.selected && focused.value) return
  emit('select', name)
  focused.value = true
}

function chooseEdge(edge: DiagnosticRelation) {
  if (!neighbors.value.has(edge.source) || !adjacent.value.some(value => value.id === edge.id)) {
    emit('select', edge.source)
  }
  selectedRelation.value = edge.id
}

const lanes = computed(() => {
  if (focused.value) {
    const outbound = new Set(adjacent.value.filter(edge => edge.source === props.selected).map(edge => edge.target))
    return [
      { name: '引用当前表', tables: [...neighbors.value].filter(name => name !== props.selected && !outbound.has(name)) },
      { name: '当前表', tables: [props.selected] },
      { name: '当前表引用', tables: [...outbound].filter(name => name !== props.selected) },
    ]
  }
  const known = new Set<string>(tableGroups.flatMap(group => [...group.tables]))
  const groups: { name: string; tables: string[] }[] = tableGroups.map(group => ({
    name: group.name,
    tables: group.tables.filter(name => tableByName.value.has(name)),
  })).filter(group => group.tables.length)
  const remaining = props.tables.filter(table => !known.has(table.name)).map(table => table.name)
  if (remaining.length) groups.push({ name: '其他表', tables: remaining })
  return groups
})

const laneWidth = 238
const cardWidth = 192
const cardHeight = 64
const rowGap = 94
const layout = computed(() => {
  const nodes = lanes.value.flatMap((lane, column) => lane.tables.map((name, index) => ({
    name, column, x: column * laneWidth + 16, y: index * rowGap + 46,
  })))
  return {
    nodes,
    width: Math.max(1, lanes.value.length) * laneWidth,
    height: Math.max(2, ...lanes.value.map(lane => lane.tables.length)) * rowGap + 32,
  }
})

function edgePath(source: typeof layout.value.nodes[number], target: typeof layout.value.nodes[number], index: number) {
  const offset = (index % 5 - 2) * 5
  const y1 = source.y + cardHeight / 2 + offset
  const y2 = target.y + cardHeight / 2 - offset
  if (source.column === target.column) {
    const start = source.x + cardWidth
    return `M ${start} ${y1} C ${start + 28 + offset} ${y1}, ${start + 28 + offset} ${y2}, ${start + 4} ${y2}`
  }
  const forward = source.column < target.column
  const x1 = source.x + (forward ? cardWidth : 0)
  const x2 = target.x + (forward ? -4 : cardWidth + 4)
  const bend = Math.max(22, Math.min(82, Math.abs(x2 - x1) * .35))
  return forward
    ? `M ${x1} ${y1} C ${x1 + bend} ${y1}, ${x2 - bend} ${y2}, ${x2} ${y2}`
    : `M ${x1} ${y1} C ${x1 - bend} ${y1}, ${x2 + bend} ${y2}, ${x2} ${y2}`
}

const paths = computed(() => {
  const byName = new Map(layout.value.nodes.map(node => [node.name, node]))
  const visible = focused.value ? adjacent.value : props.relations
  return visible.flatMap((edge, index) => {
    const source = byName.get(edge.source)
    const target = byName.get(edge.target)
    if (!source || !target) return []
    return [{ edge, path: edgePath(source, target, index) }]
  }).sort((a, b) => Number(a.edge.id === activeEdge.value?.id) - Number(b.edge.id === activeEdge.value?.id))
})

function keys(name: string) {
  const columns = tableByName.value.get(name)?.keys.find(key => key.kind === 'p')?.sourceColumns
  return columns?.length ? columns.join(' · ') : '查看字段'
}

function whereField(edge: DiagnosticRelation) {
  return edge.sourceColumns.map(column => diagnosticFieldLabel(edge.source, column)).join(' / ')
}
</script>

<template>
  <section aria-label="数据库关系图">
    <div class="developer-graph-toolbar">
      <div class="developer-tabs" role="group" aria-label="关系图范围">
        <button type="button" class="button secondary compact" :aria-pressed="!focused" @click="focused = false">分组总览</button>
        <button type="button" class="button secondary compact" :aria-pressed="focused" @click="focused = true">聚焦当前表</button>
      </div>
      <div class="developer-graph-legend"><span><i></i> PostgreSQL 外键</span><span><i></i> 业务关联</span></div>
    </div>
    <div class="developer-graph-scroll" tabindex="0" aria-label="表关系画布，可横向滚动">
      <div class="developer-graph" :style="{ width: layout.width + 'px', height: layout.height + 'px' }">
        <span v-for="(lane, index) in lanes" :key="lane.name" class="developer-graph-lane"
          :style="{ left: (index * laneWidth + 16) + 'px', width: cardWidth + 'px' }">{{ lane.name }}</span>
        <svg class="developer-graph-edges" :width="layout.width" :height="layout.height" aria-hidden="true">
          <defs>
            <marker id="er-arrow" markerWidth="7" markerHeight="7" refX="6" refY="3.5" orient="auto" viewBox="0 0 7 7">
              <path d="M0 0 L7 3.5 L0 7 Z" fill="context-stroke" />
            </marker>
          </defs>
          <g v-for="{ edge, path } in paths" :key="edge.id"
            :class="['graph-relation', edge.kind, { active: edge.id === (hoveredRelation || activeEdge?.id) }]"
            @mouseenter="hoveredRelation = edge.id" @mouseleave="hoveredRelation = ''"
            @click="chooseEdge(edge)">
            <title>{{ whereField(edge) }} · {{ edge.source }} → {{ edge.target }}</title>
            <path :d="path" class="graph-edge-area" />
            <path :d="path" class="graph-edge-line" marker-end="url(#er-arrow)" />
          </g>
        </svg>
        <button v-for="node in layout.nodes" :key="node.name" type="button"
          :class="['developer-graph-node', { muted: !neighbors.has(node.name) }]" :aria-pressed="node.name === selected"
          :style="{ left: node.x + 'px', top: node.y + 'px', width: cardWidth + 'px', height: cardHeight + 'px' }"
          @click="selectTable(node.name)">
          <strong>{{ title(node.name) }}</strong><code>{{ node.name }}</code><small>PK · {{ keys(node.name) }}</small>
        </button>
      </div>
    </div>
    <div class="developer-relationship-detail">
      <div class="app-header-actions">
        <button type="button" class="button secondary compact" @click="emit('structure', selected)">查看表结构</button>
        <button type="button" class="button secondary compact" :disabled="!tableByName.get(selected)?.dataAvailable"
          @click="emit('rows', selected)">查看表数据</button>
      </div>
      <h3>{{ title(selected) }}的直接关系</h3>
      <p v-if="!adjacent.length" class="muted-copy">当前表没有已记录的直接关系。</p>
      <ul v-else class="developer-records">
        <li v-for="edge in adjacent" :key="edge.id">
          <button class="button secondary compact" type="button" :aria-pressed="activeEdge?.id === edge.id" @click="chooseEdge(edge)">
            {{ edge.kind === 'foreign' ? '外键' : '业务关联' }} · {{ title(edge.source) }} → {{ title(edge.target) }}
            · {{ whereField(edge) }}
          </button>
        </li>
      </ul>
      <div v-if="activeEdge" class="developer-note">
        <strong>{{ whereField(activeEdge) }}</strong>
        <p><code>{{ activeEdge.source }} ({{ activeEdge.sourceColumns.join(', ') }})</code>
          → <code>{{ activeEdge.target }} ({{ activeEdge.targetColumns.join(', ') }})</code></p>
        <p v-if="activeEdge.detail">{{ activeEdge.detail }}</p>
      </div>
    </div>
  </section>
</template>
