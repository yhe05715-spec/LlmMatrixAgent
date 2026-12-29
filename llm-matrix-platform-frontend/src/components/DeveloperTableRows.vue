<script setup lang="ts">
import { diagnosticFieldLabel } from '../diagnosticFieldLabels'
import { relatedRecordFilters, tableTitles, type DiagnosticRelation, type RecordFilter } from '../diagnosticRelationships'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { developer, errorMessage, type DiagnosticRow, type DiagnosticTablePage } from '../api/admin'

const props = defineProps<{ table: string; filters?: RecordFilter[]; relations?: DiagnosticRelation[] }>()
const emit = defineEmits<{ follow: [table: string, filters: RecordFilter[]]; clearFilters: [] }>()
const data = ref<DiagnosticTablePage>()
const selected = ref<DiagnosticRow>()
const busy = ref(false)
const error = ref('')
const pageSize = ref(20)
let request = 0

const recordLinks = computed(() => {
  const row = selected.value
  if (!row) return []
  return (props.relations ?? []).flatMap(edge => {
    const filters = relatedRecordFilters(edge, row)
    return filters.length ? [{ edge, filters, field: edge.sourceColumns.at(-1) }] : []
  })
})

async function load(page: number) {
  const current = ++request
  selected.value = undefined
  busy.value = true
  error.value = ''
  try {
    const result = await developer.tableRows(props.table, page, pageSize.value, props.filters)
    if (request === current) {
      data.value = result
      if (props.filters?.length && result.rows.length === 1) selected.value = result.rows[0]
    }
  } catch (failure) {
    if (request === current) error.value = errorMessage(failure)
  } finally {
    if (request === current) busy.value = false
  }
}

function display(value: unknown) {
  if (value == null) return 'NULL'
  if (typeof value === 'boolean') return value ? 'true' : 'false'
  return String(value)
}

onMounted(() => { void load(1) })
onUnmounted(() => { request++ })
</script>

<template>
  <section aria-label="表数据预览">
    <p class="muted-copy">本机数据库只读预览。敏感字段以摘要展示，字段原名和类型可在「表结构」查看。</p>
    <div v-if="filters?.length" class="developer-note" aria-label="关联筛选">
      <strong>关联筛选</strong>
      <div v-for="filter in filters" :key="filter.field"><code>{{ filter.field }} = {{ filter.value }}</code></div>
      <button type="button" class="button secondary compact" @click="emit('clearFilters')">清除关联筛选</button>
    </div>
    <div class="developer-row-controls">
      <label for="row-page-size">每页行数</label>
      <select id="row-page-size" v-model.number="pageSize" :disabled="busy" @change="load(1)">
        <option :value="10">10</option><option :value="20">20</option><option :value="50">50</option>
      </select>
      <button class="button secondary compact" type="button" :disabled="busy" @click="load(data?.page ?? 1)">刷新数据</button>
      <span v-if="data" aria-live="polite">第 {{ data.page }} 页 · {{ data.rows.length }} 条</span>
    </div>

    <p v-if="busy" role="status">正在读取表数据…</p>
    <p v-if="error" role="alert" class="feedback error">{{ error }}</p>
    <template v-if="data">
      <div v-if="data.rows.length" class="table-wrap developer-row-scroll" tabindex="0" aria-label="数据行，可横向滚动">
        <table :aria-label="table + ' 数据'">
          <thead><tr>
            <th scope="col">记录</th>
            <th v-for="column in data.columns" :key="column.name" scope="col" :title="column.note || diagnosticFieldLabel(table, column.name)">
              <span class="developer-field-label">{{ diagnosticFieldLabel(table, column.name) }}</span>
              <code class="developer-field-name">{{ column.name }}</code>
            </th>
          </tr></thead>
          <tbody>
            <tr v-for="(row, index) in data.rows" :key="index">
              <td><button class="button secondary compact" type="button" :aria-expanded="selected === row"
                :aria-label="'查看第 ' + (index + 1) + ' 条记录'"
                @click="selected = selected === row ? undefined : row">详情</button></td>
              <td v-for="column in data.columns" :key="column.name"><code>{{ display(row[column.name]) }}</code></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="developer-note">{{ data.page !== 1 ? '这一页没有记录，可以返回上一页。' : filters?.length ? '没有匹配的关联记录。' : '这张表当前没有记录。' }}</p>

      <div class="developer-row-controls" aria-label="表数据分页">
        <button class="button secondary compact" type="button" :disabled="busy || data.page === 1" @click="load(data.page - 1)">上一页</button>
        <button class="button secondary compact" type="button" :disabled="busy || !data.hasNext" @click="load(data.page + 1)">下一页</button>
      </div>

      <section v-if="selected" class="developer-note" aria-label="记录详情">
        <h3>记录详情</h3>
        <dl class="developer-kv">
          <div v-for="column in data.columns" :key="column.name">
            <dt><span class="developer-field-label">{{ diagnosticFieldLabel(table, column.name) }}</span>
              <code class="developer-field-name">{{ column.name }}</code></dt>
            <dd><code>{{ display(selected[column.name]) }}</code>
              <template v-for="{ edge, filters: match, field } in recordLinks" :key="edge.id">
                <button v-if="field === column.name" type="button" class="button secondary compact developer-related-record"
                  @click="emit('follow', edge.target, match)">查看关联{{ tableTitles[edge.target] ?? '记录' }}</button>
              </template>
            </dd>
          </div>
        </dl>
      </section>
    </template>
  </section>
</template>
