<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { AlertCircle, ArrowUpRight, Braces, CircleHelp, Database, GitMerge, ScanLine, Search, Timer } from 'lucide-vue-next'
import { admin, errorMessage, externalSourceLink, isSampleSource, type KnowledgeBase, type RetrievalMode, type RetrievalResult } from '../api/admin'

const props = defineProps<{ bases: KnowledgeBase[]; base?: KnowledgeBase }>()

const modes = [
  { id: 'HYBRID', label: '混合检索', icon: GitMerge },
  { id: 'VECTOR', label: '向量检索', icon: ScanLine },
  { id: 'IDENTIFIER', label: '标识符检索', icon: Braces },
] as const
const stageLabels: Record<string, string> = {
  embedding: '问题向量化', vector: '向量召回', identifier: '标识符召回', fusion: '排名融合', rrf: '排名融合',
}
const query = ref('')
const topK = ref(5)
const mode = ref<RetrievalMode>('HYBRID')
const testedQuery = ref('')
const testedTopK = ref(5)
const results = ref<Partial<Record<RetrievalMode, RetrievalResult>>>({})
const errors = ref<Partial<Record<RetrievalMode, string>>>({})
const pending = ref<RetrievalMode>()
const selectedIds = ref<string[]>([])
const enabledBases = computed(() => props.bases.filter(base => base.status === 'ENABLED'))
const baseIds = computed(() => props.base
  ? props.base.status === 'ENABLED' ? [props.base.id] : []
  : enabledBases.value.filter(base => selectedIds.value.includes(base.id)).map(base => base.id))
let retrievalRequest = 0

watch(() => baseIds.value.join(','), () => {
  ++retrievalRequest
  results.value = {}
  errors.value = {}
  pending.value = undefined
}, { flush: 'sync' })
onUnmounted(() => { ++retrievalRequest })

const aligned = computed(() => query.value.trim() === testedQuery.value && topK.value === testedTopK.value)
const result = computed(() => aligned.value ? results.value[mode.value] : undefined)
const error = computed(() => aligned.value ? errors.value[mode.value] : undefined)
const tested = computed(() => aligned.value && Object.keys(results.value).length > 0)
const ready = computed(() => baseIds.value.length > 0 && !!query.value.trim()
  && Number.isInteger(topK.value) && topK.value >= 1 && topK.value <= 10)

async function run() {
  if (!ready.value || pending.value) return
  if (!aligned.value) {
    testedQuery.value = query.value.trim()
    testedTopK.value = topK.value
    results.value = {}
    errors.value = {}
  }
  const current = mode.value
  const request = ++retrievalRequest
  pending.value = current
  errors.value[current] = undefined
  delete results.value[current]
  try {
    const response = await admin.retrieval(baseIds.value, testedQuery.value, current, testedTopK.value)
    if (request === retrievalRequest) results.value[current] = response
  } catch (failure) {
    if (request === retrievalRequest) errors.value[current] = errorMessage(failure)
  } finally {
    if (request === retrievalRequest) pending.value = undefined
  }
}

function switchMode(next: RetrievalMode) {
  if (pending.value) return
  mode.value = next
}

function decimal(value: number | undefined) {
  return value == null ? '—' : value.toFixed(4)
}
</script>

<template>
  <section v-if="!base" class="page-heading">
    <h1>检索测试</h1>
    <p>选择一个或多个启用库，用同一道问题比较召回结果。</p>
  </section>
  <form class="panel retrieval-form" @submit.prevent="run">
    <div class="panel-heading"><div class="panel-title"><Search :size="20" /><h2>测试条件</h2></div></div>
    <div class="retrieval-fields">
      <div class="retrieval-scope">
        <fieldset v-if="!base" class="scope-fieldset">
          <legend>检索范围</legend>
          <div v-if="enabledBases.length" class="scope-picker">
            <label v-for="option in enabledBases" :key="option.id"><input v-model="selectedIds" type="checkbox" :value="option.id">{{ option.name }}</label>
            <button class="button secondary compact" type="button"
              @click="selectedIds = baseIds.length === enabledBases.length ? [] : enabledBases.map(option => option.id)">
              {{ baseIds.length === enabledBases.length ? '清空' : '全选' }}
            </button>
          </div>
          <p v-else class="muted-copy">当前没有启用的知识库。</p>
        </fieldset>
        <p v-else class="scope-fixed"><Database :size="16" />{{ base.name }}<span v-if="base.status !== 'ENABLED'"> · 启用后可测试</span></p>
        <p class="muted-copy"><CircleHelp :size="15" /> 管理员可直接测试已启用的库。应用的实际检索范围以「应用配置」为准。</p>
      </div>
      <label class="query-field">测试问题<textarea v-model="query" rows="3" maxlength="2000" placeholder="输入问题或技术标识符" :disabled="!!pending"></textarea></label>
      <label class="topk-field">返回条数<input v-model.number="topK" type="number" min="1" max="10" step="1" :disabled="!!pending"></label>
      <div class="mode-row" aria-label="检索方式">
        <button v-for="item in modes" :key="item.id" class="mode-option" type="button" :aria-pressed="mode === item.id"
          :disabled="!!pending" @click="switchMode(item.id)">
          <component :is="item.icon" :size="17" /> {{ item.label }}
        </button>
      </div>
      <button class="button primary" type="submit" :disabled="!ready || !!pending">
        <Search :size="17" /> {{ pending ? '正在检索…' : '运行检索' }}
      </button>
    </div>
  </form>
  <section v-if="tested" class="comparison" aria-label="同题模式对照">
    <button v-for="item in modes" :key="item.id" type="button" class="panel comparison-cell" :aria-pressed="item.id === mode"
      :disabled="!!pending" @click="switchMode(item.id)">
      <span><component :is="item.icon" :size="16" /> {{ item.label }}</span>
      <strong v-if="results[item.id]">{{ results[item.id]?.items.length }} 条命中 <small>{{ results[item.id]?.latencyMs }} ms</small></strong>
      <strong v-else>{{ errors[item.id] ? '检索失败' : '待测试' }}</strong>
    </button>
  </section>
  <section class="panel results-panel">
    <div class="panel-heading">
      <div class="panel-title"><ScanLine :size="20" /><h2>召回结果</h2></div>
      <span v-if="result" class="result-latency"><Timer :size="15" /> {{ result.latencyMs }} ms</span>
    </div>
    <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="19" /><span>{{ error }}</span><button class="button secondary compact" type="button" @click="run">重试</button></div>
    <div v-else-if="pending" class="state-center" role="status"><span class="spinner"></span> 正在检索生效文档</div>
    <div v-else-if="!result" class="empty-state retrieval-empty">
      <div class="empty-illustration"><Search :size="29" /></div>
      <h3>{{ tested ? '该模式尚未测试' : '准备好测试检索' }}</h3>
      <p>{{ tested ? '运行当前模式，将同题结果加入对照。' : '输入问题或技术标识符，查看命中的片段和各路排名。' }}</p>
    </div>
    <template v-else>
      <div v-if="Object.keys(result.stageMs).length" class="stage-times">
        <span v-for="(time, stage) in result.stageMs" :key="stage">{{ stageLabels[stage] ?? stage }} <strong>{{ time }} ms</strong></span>
      </div>
      <div v-if="!result.items.length" class="empty-state retrieval-empty">
        <div class="empty-illustration"><CircleHelp :size="28" /></div>
        <h3>没有命中片段</h3>
        <p>试试更具体的问题、技术标识符或另一种检索方式。</p>
      </div>
      <ol v-else class="match-list">
        <li v-for="item in result.items" :key="item.chunkId" class="match-card">
          <div class="match-heading">
            <span class="rank">{{ item.rank }}</span>
            <div><h3>{{ item.title }}</h3><p><span class="match-base" :title="item.baseId"><Database :size="12" />{{ item.baseName || item.baseId }}</span>{{ item.section }}</p></div>
            <a v-if="externalSourceLink(item.sourceUrl)" :href="externalSourceLink(item.sourceUrl)" target="_blank" rel="noopener noreferrer" aria-label="打开文档来源"><ArrowUpRight :size="17" /></a>
            <span v-else-if="isSampleSource(item.sourceUrl)" class="sample-source">本地样例</span>
          </div>
          <dl class="match-metrics">
            <div><dt>向量排名</dt><dd>{{ item.vectorRank ?? '—' }}</dd></div>
            <div><dt>标识符排名</dt><dd>{{ item.identifierRank ?? '—' }}</dd></div>
            <div><dt>余弦距离</dt><dd>{{ decimal(item.distance) }}</dd></div>
            <div><dt>融合分</dt><dd>{{ decimal(item.rrf) }}</dd></div>
          </dl>
          <div class="match-text"><pre>{{ item.content }}</pre></div>
          <div class="match-foot">
            <span>版本 <code>{{ item.versionId }}</code></span>
            <span>入选原因 {{ item.reason }}</span>
            <span v-if="item.matchedIds?.length">命中标识符 <code>{{ item.matchedIds.join('、') }}</code></span>
          </div>
        </li>
      </ol>
    </template>
  </section>
</template>
