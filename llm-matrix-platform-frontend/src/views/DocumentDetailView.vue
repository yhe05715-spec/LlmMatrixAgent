<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { AlertCircle, ArrowLeft, ArrowUpRight, Code2, FileText, Layers3, Link2, RefreshCw, Timer } from 'lucide-vue-next'
import { admin, canRefreshUrl, errorMessage, isRunning, jobLabels, externalSourceLink, isSampleSource, type Chunk, type DocumentDetail, type KnowledgeBase, type KnowledgeDocument } from '../api/admin'
import { baseHref } from '../routes'
import PageStepper from '../components/PageStepper.vue'
import StatusPill from '../components/StatusPill.vue'

const props = defineProps<{ base: KnowledgeBase; id: string; revision: number; actionPending: boolean }>()
const emit = defineEmits<{
  update: [document: KnowledgeDocument]
  import: [document: KnowledgeDocument]
  retry: [document: KnowledgeDocument]
  offline: [document: KnowledgeDocument]
  settled: []
}>()
const data = ref<DocumentDetail>()
const error = ref('')
const loading = ref(false)
const tab = ref<'raw' | 'chunks'>('raw')
const chunks = ref<Chunk[]>([])
const chunkError = ref('')
const chunkLoading = ref(false)
const chunkCount = ref(0)
const chunkPage = ref(1)
const chunkSize = 10
const link = computed(() => data.value ? externalSourceLink(data.value.document.sourceUrl) : undefined)
const writable = computed(() => props.base.status === 'ENABLED')
const stages = ['PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING', 'SUCCEEDED'] as const
let detailRequest = 0
let chunkRequest = 0
let jobPolling = false
let mounted = false
let timer: ReturnType<typeof setInterval>

async function loadDetail(quiet = false) {
  const request = ++detailRequest
  if (!quiet) loading.value = true
  try {
    const response = await admin.document(props.base.id, props.id)
    if (request !== detailRequest) return
    if (response.document.baseId !== props.base.id) throw new Error('未在当前知识库找到此文档。')
    const previousVersion = data.value?.document.activeVersionId
    data.value = response
    error.value = ''
    if (previousVersion !== response.document.activeVersionId) {
      ++chunkRequest
      chunkPage.value = 1
      chunkCount.value = 0
      chunks.value = []
      chunkLoading.value = false
      if (tab.value === 'chunks' && response.document.activeVersionId) void loadChunks()
    }
  } catch (failure) {
    if (request === detailRequest) error.value = errorMessage(failure)
  } finally {
    if (request === detailRequest) loading.value = false
  }
}

async function loadChunks(page = chunkPage.value) {
  const version = data.value?.document.activeVersionId
  if (!version) return
  const request = ++chunkRequest
  chunkLoading.value = true
  chunkError.value = ''
  try {
    const response = await admin.chunks(props.base.id, props.id, page, chunkSize)
    if (request !== chunkRequest) return
    if (response.items.some(chunk => chunk.versionId !== version || chunk.baseId !== props.base.id)) {
      await loadDetail(true)
      if (request === chunkRequest) chunkError.value = '文档版本正在切换，请重新加载分块。'
      return
    }
    chunks.value = response.items
    chunkCount.value = response.total
    chunkPage.value = page
  } catch (failure) {
    if (request === chunkRequest) chunkError.value = errorMessage(failure)
  } finally {
    if (request === chunkRequest) chunkLoading.value = false
  }
}

function showChunks() {
  tab.value = 'chunks'
  if (!chunks.value.length && !chunkLoading.value) void loadChunks()
}

onMounted(() => {
  mounted = true
  void loadDetail()
  timer = setInterval(async () => {
    const current = data.value?.document.latestJob
    if (!current || !isRunning(current.status) || loading.value || document.hidden || jobPolling) return
    jobPolling = true
    const detailVersion = detailRequest
    try {
      const task = await admin.job(props.base.id, current.jobId)
      if (!mounted || detailVersion !== detailRequest || data.value?.document.latestJob.jobId !== current.jobId) return
      if (!isRunning(task.status)) {
        await loadDetail(true)
        if (mounted) emit('settled')
      } else data.value.document.latestJob = task
    } catch (failure) {
      if (mounted && detailVersion === detailRequest && data.value?.document.latestJob.jobId === current.jobId) error.value = errorMessage(failure)
    } finally {
      jobPolling = false
    }
  }, 2100)
})
watch(() => props.revision, () => loadDetail(true))
onUnmounted(() => {
  mounted = false
  clearInterval(timer)
  ++detailRequest
  ++chunkRequest
})
</script>

<template>
  <div class="detail-view">
    <a class="back-link" :href="baseHref(base.id)"><ArrowLeft :size="17" /> 返回文档列表</a>
    <div v-if="error" class="feedback error" role="alert">
      <AlertCircle :size="19" /><span>{{ error }}</span>
      <button class="button secondary compact" type="button" :disabled="loading" @click="loadDetail()"><RefreshCw :size="15" />重新加载</button>
    </div>
    <div v-if="loading && !data" class="panel state-center" role="status"><span class="spinner"></span> 正在读取文档</div>
    <template v-else-if="data">
      <section class="panel detail-header">
        <div class="detail-title">
          <span class="section-icon"><FileText :size="22" /></span>
          <div><h1>{{ data.document.title }}</h1><p>{{ data.document.documentId }}</p></div>
          <StatusPill :status="data.document.state" />
        </div>
        <div class="detail-actions">
          <button v-if="writable && data.document.latestJob.status === 'FAILED'" class="button secondary compact"
            type="button" :disabled="actionPending" @click="emit('retry', data.document)"><RefreshCw :size="15" /> 重试</button>
          <button v-if="writable && data.document.state !== 'OFFLINE'" class="button secondary compact" type="button" :disabled="actionPending" @click="emit('offline', data.document)">下架</button>
          <button v-if="writable && canRefreshUrl(data.document)" class="button secondary compact" type="button" @click="emit('import', data.document)">
            <Link2 :size="15" /> {{ data.document.state === 'OFFLINE' ? '重新导入官网' : '刷新官网' }}
          </button>
          <button v-if="writable" class="button primary compact" type="button" @click="emit('update', data.document)">
            {{ data.document.state === 'OFFLINE' ? '重新导入' : '上传新版' }}
          </button>
        </div>
        <dl class="detail-metadata">
          <div><dt>生效版本</dt><dd class="mono">{{ data.document.activeVersionId || '—' }}</dd></div>
          <div><dt>适用范围</dt><dd>{{ [data.document.platform, data.document.appliesTo].filter(value => value && value !== 'ALL').join(' · ') || '通用' }}</dd></div>
          <div><dt>来源</dt><dd><a v-if="link" :href="link" target="_blank" rel="noopener noreferrer">{{ data.document.sourceUrl }} <ArrowUpRight :size="14" /></a><span v-else-if="isSampleSource(data.document.sourceUrl)">本地评测样例 <code>{{ data.document.sourceUrl }}</code></span><span v-else>{{ data.document.sourceUrl }}</span></dd></div>
        </dl>
      </section>
      <section class="panel detail-job">
        <div class="panel-heading"><div class="panel-title"><Timer :size="19" /><h2>最新处理任务</h2></div><StatusPill :status="data.document.latestJob.status" /></div>
        <div class="task-progress" v-if="stages.includes(data.document.latestJob.status as typeof stages[number])">
          <span v-for="(stage, index) in stages" :key="stage"
            :class="{ completed: index <= stages.findIndex(value => value === data?.document.latestJob.status) }">
            <i></i>{{ jobLabels[stage] }}
          </span>
        </div>
        <dl class="detail-metadata">
          <div><dt>任务编号</dt><dd class="mono">{{ data.document.latestJob.jobId }}</dd></div>
          <div><dt>任务版本</dt><dd class="mono">{{ data.document.latestJob.versionId }}</dd></div>
          <div v-if="data.document.latestJob.errorCode"><dt>失败原因</dt><dd>{{ data.document.latestJob.errorCode }}</dd></div>
        </dl>
      </section>
      <section v-if="data.document.activeVersionId" class="panel">
        <div class="detail-tabs" aria-label="版本预览">
          <button type="button" :aria-pressed="tab === 'raw'" @click="tab = 'raw'"><Code2 :size="17" /> Markdown 原文</button>
          <button type="button" :aria-pressed="tab === 'chunks'" @click="showChunks"><Layers3 :size="17" /> 章节与分块</button>
        </div>
        <div v-if="tab === 'raw'" class="preview-pane"><pre>{{ data.rawContent || '暂无原文' }}</pre></div>
        <div v-else class="preview-pane">
          <div v-if="chunkError" class="feedback error" role="alert"><AlertCircle :size="18" /><span>{{ chunkError }}</span><button class="button secondary compact" type="button" @click="loadChunks()">重试</button></div>
          <div v-else-if="chunkLoading" class="state-center" role="status"><span class="spinner"></span> 正在读取分块</div>
          <p v-else-if="!chunks.length" class="state-center">当前版本暂无分块。</p>
          <template v-else>
            <details v-for="chunk in chunks" :key="chunk.chunkId" class="chunk-card">
              <summary><span class="chunk-index">{{ chunk.ordinal }}</span><strong>{{ chunk.section }}</strong><span class="mono chunk-id">{{ chunk.chunkId }}</span></summary>
              <div class="chunk-panes">
                <div><h3>片段原文</h3><pre>{{ chunk.content }}</pre></div>
                <div><h3>向量化输入</h3><pre>{{ chunk.embeddingText }}</pre></div>
              </div>
            </details>
            <PageStepper :page="chunkPage" :size="chunkSize" :total="chunkCount" @change="loadChunks" />
          </template>
        </div>
      </section>
    </template>
  </div>
</template>
