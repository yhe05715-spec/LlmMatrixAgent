<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ArrowRight, Search } from 'lucide-vue-next'
import EvaluationCenter from '../components/EvaluationCenter.vue'
import HarnessTimeline from '../components/HarnessTimeline.vue'
import DeveloperTableRows from '../components/DeveloperTableRows.vue'
import DeveloperRelationshipGraph from '../components/DeveloperRelationshipGraph.vue'
import { diagnosticRelations, type RecordFilter } from '../diagnosticRelationships'
import { diagnosticFieldLabel } from '../diagnosticFieldLabels'
import { developer, errorMessage, type DiagnosticCall, type DiagnosticRow, type DiagnosticTable } from '../api/admin'

const tabs = [
  ['trace', 'Agent 执行'], ['evaluation', '评测中心'], ['job', '入库追踪'], ['session', '会话记忆'],
  ['schema', '数据模型'], ['models', '模型调用'],
] as const
type Tab = typeof tabs[number][0]
const tab = ref<Tab>('trace')
const evaluationLoaded = ref(false)
const fromEvaluation = ref(false)
function showEvaluationTrace(traceId: string) {
  open('trace', traceId)
  fromEvaluation.value = true
}
const id = ref('')
const loadedId = ref('')
const busy = ref(false)
const notice = ref('')
const trace = ref<Awaited<ReturnType<typeof developer.trace>>>()
const job = ref<Awaited<ReturnType<typeof developer.job>>>()
const session = ref<Awaited<ReturnType<typeof developer.session>>>()
const schema = ref<DiagnosticTable[]>([])
const models = ref<Awaited<ReturnType<typeof developer.models>>>()
const recent = ref<Awaited<ReturnType<typeof developer.recent>>>({ runs: [], jobs: [] })
const comparison = ref<typeof trace.value>()
const compareId = ref('')
const compareError = ref('')
const returnTrace = ref('')
const alternatives = computed(() => recent.value.runs.filter(r => r.app === 'general-assistant' && r.trace_id !== trace.value?.id))
async function compare() {
  const key = compareId.value
  comparison.value = undefined
  compareError.value = ''
  if (!key) return
  try {
    const data = await developer.trace(key)
    if (key === compareId.value) comparison.value = data
  } catch (error) {
    if (key === compareId.value) compareError.value = errorMessage(error)
  }
}
function inspectRecord(name: string, value: string) {
  returnTrace.value = loadedId.value
  term.value = ''
  followRecord(name, [{ field: name === 'harness_run' ? 'run_id' : 'id', value }])
  open('schema')
}
const tableName = ref('harness_run')
const tableMode = ref<'structure' | 'rows' | 'graph'>('structure')
const recordFilters = ref<RecordFilter[]>([])
const relations = computed(() => diagnosticRelations(schema.value))
const recordViewKey = computed(() => tableName.value + JSON.stringify(recordFilters.value))
const term = ref('')
const selected = ref<DiagnosticRow>()
const selectedModel = ref('')
const inputPrice = ref<number | ''>('')
const outputPrice = ref<number | ''>('')
let sequence = 0

const stageGuide: Record<string, [string, string, string[]]> = {
  accepted: ['接收问题', 'SupportChatController', ['harness_run']],
  context: ['上下文构建', 'HarnessContext.resolve', ['harness_thread']],
  plan: ['检索计划', 'MaRetrievalPlan.queries', ['application_knowledge_base']],
  retrieve: ['检索与向量化', 'SearchService.retrieve', ['knowledge_chunk', 'model_call_log']],
  rank: ['候选筛选', 'EvidencePolicy.select', ['knowledge_chunk']],
  check: ['证据复核', 'SearchService.valid', ['knowledge_document_version']],
  generate: ['模型生成', 'SpringAiGenerationClient.generate', ['model_call_log']],
  cite: ['引用核验', 'EvidencePolicy.verifyDraft', ['knowledge_chunk']],
  complete: ['提交结果', 'HarnessStore', ['harness_run', 'harness_thread']],
  PENDING: ['版本入队', 'IngestionService.upload', ['knowledge_document_version', 'knowledge_ingestion_job']],
  PARSING: ['解析 Markdown', 'MarkdownSplitter.split', ['knowledge_document_version']],
  EMBEDDING: ['批量向量化', 'IngestionWorker.embed', ['model_call_log']],
  PUBLISHING: ['准备发布', 'IngestionService.publish', ['knowledge_document', 'knowledge_chunk']],
  SUCCEEDED: ['发布完成', 'IngestionService.publish', ['knowledge_document', 'knowledge_ingestion_job']],
  FAILED: ['处理失败', 'IngestionService.fail', ['knowledge_ingestion_job']],
  SUPERSEDED: ['任务已被替代', 'IngestionService.publish', ['knowledge_ingestion_job']],
}
const table = computed(() => schema.value.find(item => item.name === tableName.value))
const relatedTables = computed(() => {
  if (!table.value) return []
  return [...new Set([
    ...table.value.keys.flatMap(key => key.target ? [key.target] : []),
    ...schema.value.filter(item => item.keys.some(key => key.target === table.value?.name)).map(item => item.name),
  ])]
})
const filtered = computed(() => {
  const query = term.value.trim().toLowerCase()
  return schema.value.filter(item => item.name.includes(query) || item.columns.some(column => column.name.includes(query)
    || diagnosticFieldLabel(item.name, column.name).includes(query)))
})
const calls = computed<DiagnosticCall[]>(() => {
  if (tab.value === 'trace') return trace.value?.calls ?? []
  if (tab.value === 'job') return job.value?.calls ?? []
  if (tab.value === 'models') return models.value?.calls ?? []
  return []
})
const stageInfo = computed(() => selected.value
  ? stageGuide[String(selected.value.stage ?? selected.value.status)]
  : undefined)
const cost = computed(() => {
  if (!selectedModel.value || inputPrice.value === '' || outputPrice.value === ''
      || !Number.isFinite(inputPrice.value) || !Number.isFinite(outputPrice.value)
      || inputPrice.value < 0 || outputPrice.value < 0) return undefined
  return models.value?.totals.filter(row => row.model === selectedModel.value).reduce(
    (sum, row) => sum + (Number(row.input_tokens ?? 0) * Number(inputPrice.value)
      + Number(row.output_tokens ?? 0) * Number(outputPrice.value)) / 1_000_000, 0)
})

function rows(value: unknown): DiagnosticRow[] {
  return Array.isArray(value) ? value : []
}

function pretty(value: unknown) {
  return JSON.stringify(value, null, 2)
}

function display(value: unknown): string {
  if (value === undefined || value === null) return '—'
  if (typeof value === 'boolean') return value ? '是' : '否'
  return String(value)
}

async function fetchData(target: Tab, value = '') {
  const request = ++sequence
  busy.value = true
  notice.value = ''
  selected.value = undefined
  const normalized = value.trim()
  try {
    if (target === 'schema') {
      const data = await developer.schema()
      if (sequence === request) schema.value = data
    } else if (target === 'models') {
      const data = await developer.models()
      if (sequence === request) models.value = data
    } else {
      if (target === 'trace') {
        trace.value = undefined
        comparison.value = undefined
        compareId.value = compareError.value = returnTrace.value = ''
      }
      if (target === 'job') job.value = undefined
      if (target === 'session') session.value = undefined
      if (!normalized) {
        const data = await developer.recent()
        if (sequence === request) recent.value = data
      } else {
        if (!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(normalized)) {
          notice.value = '请输入完整的 UUID。'
          return
        }
        loadedId.value = normalized
        if (target === 'trace') {
          const data = await developer.trace(normalized)
          if (sequence === request) {
            trace.value = data
            selected.value = data.runs.flatMap(run => rows(run.stages))[0]
          }
        } else if (target === 'job') {
          const data = await developer.job(normalized)
          if (sequence === request) {
            job.value = data
            selected.value = data.stages.at(-1)
          }
        } else {
          const data = await developer.session(normalized)
          if (sequence === request) session.value = data
        }
      }
    }
  } catch (error) {
    if (sequence === request) notice.value = errorMessage(error)
  } finally {
    if (sequence === request) busy.value = false
  }
}

function open(target: Tab, value = '') {
  const nextHash = target === 'evaluation' ? '#/developer/evaluations' : '#/developer'
  if (location.hash.startsWith('#/developer') && location.hash !== nextHash)
    history.replaceState(history.state, '', nextHash)
  tab.value = target
  if (target !== 'schema') fromEvaluation.value = false
  id.value = value
  loadedId.value = ''
  if (target === 'evaluation') {
    ++sequence
    busy.value = false
    notice.value = ''
    evaluationLoaded.value = true
    return
  }
  void fetchData(target, value)
}

function selectTable(name: string) {
  tableName.value = name
  recordFilters.value = []
}

function showTable(name: string, mode: 'structure' | 'rows') {
  selectTable(name)
  tableMode.value = mode
}

function followRecord(name: string, filters: RecordFilter[]) {
  tableName.value = name
  tableMode.value = 'rows'
  recordFilters.value = filters
}

function openTable(name: string) {
  showTable(name, 'structure')
  term.value = ''
  open('schema')
}

function syncDeveloperRoute() {
  if (location.hash === '#/developer/evaluations') open('evaluation')
  else if (location.hash === '#/developer') open('trace')
}
onMounted(() => {
  syncDeveloperRoute()
  window.addEventListener('hashchange',syncDeveloperRoute)
})
onUnmounted(() => window.removeEventListener('hashchange',syncDeveloperRoute))
</script>

<template>
  <header class="page-heading">
    <h1>开发者中心</h1>
    <p>查看本机已记录的执行、入库和模型调用，从运行数据定位源码。</p>
  </header>
  <nav class="developer-tabs" aria-label="开发者中心">
    <button v-for="[key, label] in tabs" :key="key" class="button secondary" type="button"
      :aria-pressed="tab === key" @click="open(key)">{{ label }}</button>
  </nav>

  <EvaluationCenter v-if="evaluationLoaded" v-show="tab === 'evaluation'" @trace="showEvaluationTrace" />
  <button v-if="fromEvaluation && tab === 'trace'" class="button secondary" type="button"
    @click="open('evaluation')">← 返回评测中心</button>

  <form v-if="tab === 'trace' || tab === 'job' || tab === 'session'" class="panel developer-lookup" @submit.prevent="fetchData(tab, id)">
    <label for="diagnostic-id">{{ tab === 'trace' ? '关联号' : tab === 'job' ? '入库任务编号' : '会话编号' }}</label>
    <input id="diagnostic-id" v-model="id" placeholder="粘贴完整 UUID" autocomplete="off">
    <button type="submit" class="button primary" :disabled="busy"><Search :size="16" /> 查询</button>
    <button type="button" class="button secondary" @click="open(tab)">返回最近记录</button>
  </form>

  <p v-if="busy" role="status">正在读取本机记录…</p>
  <p v-if="notice" role="alert" class="feedback error">{{ notice }}</p>

  <section v-if="!busy && !notice && !loadedId && (tab === 'trace' || tab === 'job' || tab === 'session')" class="panel developer-block">
    <h2>{{ tab === 'job' ? '最近任务' : '最近执行' }}</h2>
    <p v-if="tab === 'session'" class="muted-copy">可输入会话编号，也可以先打开一次执行，再进入关联会话。</p>
    <ul class="developer-records">
      <li v-for="(row, index) in tab === 'job' ? recent.jobs : recent.runs" :key="index">
        <button class="button secondary" type="button" @click="tab === 'job' ? open('job', String(row.id)) : open('trace', String(row.trace_id))">
          <span>{{ row.runtime === 'dsh' ? 'DeepSeek Harness' : row.runtime === 'java' ? 'Java' : row.app }} · {{ display(row.status ?? row.state) }}</span>
          <span v-if="row.started_at">{{ new Date(String(row.started_at)).toLocaleString() }}</span>
          <code>{{ row.id ?? row.trace_id }}</code><ArrowRight :size="14" />
        </button>
      </li>
    </ul>
    <p v-if="!(tab === 'job' ? recent.jobs : recent.runs).length" class="muted-copy">暂无记录。</p>
  </section>

  <button v-if="tab === 'schema' && returnTrace" class="button secondary" @click="fromEvaluation ? showEvaluationTrace(returnTrace) : open('trace',returnTrace)">← 返回执行详情</button>
  <template v-if="tab === 'trace' && trace">
    <section v-for="run in trace.runs" :key="String(run.turn_id)" class="panel developer-block">
      <template v-if="run.app === 'general-assistant'">
        <h2>Agent Loop</h2>
        <p class="muted-copy">选择另一条执行并排查看。下方调用明细仅属于主记录。</p>
        <select v-model="compareId" aria-label="对照执行" style="max-width:100%;margin-bottom:16px" @change="compare">
          <option value="">选择最近的对照执行</option>
          <option v-for="r in alternatives" :key="String(r.trace_id)" :value="r.trace_id">
            {{ r.runtime }} · {{ new Date(String(r.started_at)).toLocaleString() }} · {{ String(r.trace_id).slice(0,8) }}
          </option>
        </select>
        <p v-if="compareError" role="alert">{{ compareError }}</p>
        <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,350px),1fr));gap:14px">
          <HarnessTimeline :run="run" :trace-id="trace.id" @record="inspectRecord" />
          <HarnessTimeline v-for="other in comparison?.runs" :key="String(other.run_id)" :run="other" :trace-id="compareId" @record="inspectRecord" />
        </div>
        <button v-if="run.thread_id" class="button secondary" @click="open('session', String(run.thread_id))">查看会话记忆</button>
      </template>
      <template v-else>
      <h2>执行记录</h2>
      <p>{{ display(run.state) }} · {{ display(run.answer_status) }} · 会话版本 {{ display(run.revision) }}</p>
      <p class="muted-copy">轮次 <code>{{ run.turn_id }}</code></p>
      <button v-if="run.thread_id" class="button secondary" type="button" @click="open('session', String(run.thread_id))">
        查看会话记忆 <ArrowRight :size="14" />
      </button>
      <div v-if="rows(run.stages).length" class="developer-timeline">
        <ol>
          <li v-for="(step, index) in rows(run.stages)" :key="index">
            <button class="button secondary" type="button" :aria-pressed="selected === step" @click="selected = step">
              {{ stageGuide[String(step.stage)]?.[0] ?? step.stage }} · {{ display(step.elapsedMs) }} ms
            </button>
          </li>
        </ol>
        <div v-if="selected">
          <h3>{{ stageInfo?.[0] ?? '阶段详情' }}</h3>
          <pre>{{ pretty(selected) }}</pre>
          <p v-if="stageInfo"><code>{{ stageInfo[1] }}</code></p>
          <button v-for="name in stageInfo?.[2] ?? []" :key="name" type="button" class="button secondary compact"
            @click="openTable(name)">{{ name }}</button>
        </div>
      </div>
      <p v-else class="developer-note">这个执行目前只有状态或凭据。运行中的阶段在完成提交后显示，旧记录可能已经清理。</p>
      <div v-for="tool in rows(run.tools)" :key="String(tool.call_id)" class="muted-copy">
        <code>{{ tool.tool_name }}</code> · {{ tool.status }} · {{ tool.latency_ms }} ms
      </div>
      </template>
      <details v-if="run.memory_diff"><summary>本轮记忆前后对比</summary><pre>{{ pretty(run.memory_diff) }}</pre></details>
      <details v-if="rows(run.citations).length"><summary>引用的切片与版本</summary><pre>{{ pretty(run.citations) }}</pre></details>
    </section>
    <p v-if="!trace.runs.length" class="panel developer-block">找到了模型调用记录。这个关联号下没有 Harness 执行。</p>
  </template>

  <template v-if="tab === 'job' && job">
    <section class="panel developer-block">
      <h2>任务与文档版本</h2>
      <dl class="developer-kv">
        <div v-for="(value, key) in job.job" :key="key"><dt>{{ key }}</dt><dd>{{ display(value) }}</dd></div>
      </dl>
      <div v-if="job.stages.length" class="developer-timeline">
        <ol><li v-for="(stage, index) in job.stages" :key="index">
          <button class="button secondary" type="button" :aria-pressed="selected === stage" @click="selected = stage">
            {{ stageGuide[String(stage.status)]?.[0] ?? stage.status }}
          </button>
        </li></ol>
        <div v-if="selected"><h3>{{ stageInfo?.[0] }}</h3><pre>{{ pretty(selected) }}</pre>
          <p v-if="stageInfo"><code>{{ stageInfo[1] }}</code></p>
          <button v-for="name in stageInfo?.[2] ?? []" :key="name" type="button" class="button secondary compact"
            @click="openTable(name)">{{ name }}</button>
        </div>
      </div>
      <p v-else class="developer-note">这条任务只有当前状态。阶段事件从 V5 数据迁移后开始记录。</p>
    </section>
  </template>

  <template v-if="tab === 'session' && session">
    <section class="panel developer-block">
      <h2>当前会话记忆</h2>
      <p>版本 {{ display(session.session.revision) }} · 待澄清 {{ display(session.session.pending) }}</p>
      <p class="muted-copy">显示当前结构化槽位与来源轮次。历史轮次可从下面进入。</p>
      <pre>{{ pretty(session.session.slots) }}</pre>
      <ul class="developer-records">
        <li v-for="run in session.runs" :key="String(run.turn_id)">
          <button class="button secondary" type="button" @click="open('trace', String(run.trace_id))">
            {{ run.state }} · 版本 {{ display(run.revision) }} <code>{{ run.trace_id }}</code>
          </button>
        </li>
      </ul>
    </section>
  </template>

  <div v-if="tab === 'schema' && schema.length" class="developer-schema">
    <section class="panel developer-block">
      <label for="developer-search">按表名或字段搜索</label>
      <input id="developer-search" v-model="term" type="search">
      <ul class="developer-records"><li v-for="item in filtered" :key="item.name">
        <button class="button secondary" type="button" :aria-pressed="tableName === item.name" @click="selectTable(item.name)">{{ item.name }}</button>
      </li></ul>
      <p v-if="!filtered.length" class="muted-copy">没有匹配的表。</p>
    </section>
    <article v-if="table" class="panel developer-block">
      <h2>{{ table.name }}</h2>
      <div class="developer-tabs" role="group" aria-label="数据模型视图">
        <button type="button" class="button secondary compact" :aria-pressed="tableMode === 'structure'" @click="tableMode = 'structure'">表结构</button>
        <button type="button" class="button secondary compact" :aria-pressed="tableMode === 'rows'"
          :disabled="!table.dataAvailable" @click="tableMode = 'rows'">表数据</button>
        <button type="button" class="button secondary compact" :aria-pressed="tableMode === 'graph'" @click="tableMode = 'graph'">关系图</button>
      </div>
      <DeveloperRelationshipGraph v-if="tableMode === 'graph'" :tables="schema" :relations="relations" :selected="table.name"
        @select="selectTable" @structure="showTable($event, 'structure')" @rows="showTable($event, 'rows')" />
      <DeveloperTableRows v-else-if="tableMode === 'rows' && table.dataAvailable" :key="recordViewKey" :table="table.name"
        :filters="recordFilters" :relations="relations.filter(edge => edge.source === table?.name && schema.some(item => item.name === edge.target && item.dataAvailable))"
        @follow="followRecord" @clear-filters="recordFilters = []" />
      <template v-else>
      <div class="table-wrap"><table><thead><tr><th>字段名</th><th>中文说明</th><th>类型</th><th>允许空值</th></tr></thead>
        <tbody><tr v-for="column in table.columns" :key="column.name"><td><code>{{ column.name }}</code></td><td class="developer-field-label">{{ diagnosticFieldLabel(table.name, column.name) }}</td><td>{{ column.type }}</td><td>{{ display(!column.notNull) }}</td></tr></tbody>
      </table></div>
      <h3>数据库约束</h3>
      <ul><li v-for="key in table.keys" :key="key.definition"><code>{{ key.definition }}</code></li></ul>
      <h3>外键相连的表</h3>
      <button v-for="name in relatedTables" :key="name" class="button secondary compact" type="button" @click="selectTable(name)">{{ name }}</button>
      <p v-if="!relatedTables.length" class="muted-copy">无直接外键。</p>
      </template>
    </article>
  </div>

  <section v-if="tab === 'models' && models" class="panel developer-block">
    <h2>最近 {{ models.days }} 天模型用量</h2>
    <div class="table-wrap"><table><thead><tr><th>模型</th><th>用途</th><th>调用</th><th>未成功</th><th>输入 Token</th><th>输出 Token</th><th>平均耗时 ms</th></tr></thead>
      <tbody><tr v-for="row in models.totals" :key="String(row.model) + String(row.purpose)">
        <td>{{ row.model }}</td><td>{{ row.purpose }}</td><td>{{ row.calls }}</td><td>{{ row.unsuccessful }}</td>
        <td>{{ display(row.input_tokens) }}（{{ row.missing_input }} 条缺计量）</td>
        <td>{{ display(row.output_tokens) }}（{{ row.missing_output }} 条缺计量）</td><td>{{ display(row.avg_latency_ms) }}</td>
      </tr></tbody>
    </table></div>
    <div class="developer-prices">
      <label>估算模型 <select v-model="selectedModel"><option value="">选择模型</option>
        <option v-for="name in [...new Set(models.totals.map(row => String(row.model)))]" :key="name">{{ name }}</option>
      </select></label>
      <label>每百万输入 Token 单价 <input v-model.number="inputPrice" type="number" min="0" step="any"></label>
      <label>每百万输出 Token 单价 <input v-model.number="outputPrice" type="number" min="0" step="any"></label>
    </div>
    <p v-if="cost !== undefined" class="developer-note">已记录用量估算 {{ cost.toFixed(6) }}，单位与输入价格一致。未计量的调用不计入。</p>
  </section>

  <section v-if="calls.length" class="panel developer-block">
    <h2>模型调用记录</h2>
    <div class="table-wrap"><table><thead><tr><th>关联号</th><th>用途</th><th>模型</th><th>状态</th><th>耗时 ms</th><th>输入</th><th>输出</th></tr></thead>
      <tbody><tr v-for="(call, index) in calls" :key="index">
        <td><button v-if="tab === 'models'" type="button" class="button secondary compact" @click="open('trace', call.trace_id)">{{ call.trace_id }}</button>
          <code v-else>{{ call.trace_id }}</code></td>
        <td>{{ call.purpose }}</td><td>{{ call.model }}</td><td>{{ call.status }}</td><td>{{ call.latency_ms }}</td>
        <td>{{ display(call.input_tokens) }}</td><td>{{ display(call.output_tokens) }}</td>
      </tr></tbody>
    </table></div>
  </section>
</template>
