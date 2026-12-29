<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { AlertCircle, ArrowUpRight, BookOpen, CheckCircle2, Clock3, FileText, Link2, Plus, RefreshCw } from 'lucide-vue-next'
import { admin, canRefreshUrl, errorMessage, externalSourceLink, isRunning, isSampleSource, type KnowledgeBase, type KnowledgeDocument } from '../api/admin'
import PageStepper from '../components/PageStepper.vue'
import StatusPill from '../components/StatusPill.vue'

const props = defineProps<{ base: KnowledgeBase; page: number; revision: number; actionPending: boolean }>()
const emit = defineEmits<{
  'update:page': [page: number]
  open: [id: string]
  upload: []
  import: [document?: KnowledgeDocument]
  update: [document: KnowledgeDocument]
  retry: [document: KnowledgeDocument]
  offline: [document: KnowledgeDocument]
  settled: []
}>()
const items = ref<KnowledgeDocument[]>([])
const total = ref<number>()
const loading = ref(false)
const error = ref('')
const pageSize = 10
let request = 0
let timer: ReturnType<typeof setInterval>
const activeCount = computed(() => items.value.filter(document => document.state === 'ACTIVE').length)
const runningCount = computed(() => items.value.filter(document => isRunning(document.latestJob.status)).length)
const pageScope = computed(() => (total.value ?? 0) > pageSize ? '本页' : '')
const writable = computed(() => props.base.status === 'ENABLED')
const stats = computed(() => [
  { label: '全部文档', value: total.value, icon: BookOpen, tone: 'indigo' },
  { label: pageScope.value + '已生效', value: total.value === undefined ? undefined : activeCount.value, icon: CheckCircle2, tone: 'green' },
  { label: pageScope.value + '处理中', value: total.value === undefined ? undefined : runningCount.value, icon: Clock3, tone: 'amber' },
])

function setPage(next: number) {
  emit('update:page', next)
}

async function load(quiet = false) {
  const current = ++request
  if (!quiet) loading.value = true
  try {
    const result = await admin.documents(props.base.id, props.page, pageSize)
    if (current !== request) return
    const maxPage = Math.max(1, Math.ceil(result.total / pageSize))
    if (props.page > maxPage) {
      setPage(maxPage)
      return
    }
    total.value = result.total
    const previousJobs = new Map(items.value.map(document => [document.latestJob.jobId, document.latestJob.status]))
    items.value = result.items.filter(document => document.baseId === props.base.id)
    if (quiet && items.value.some(document => {
      const previous = previousJobs.get(document.latestJob.jobId)
      return previous && isRunning(previous) && !isRunning(document.latestJob.status)
    })) emit('settled')
    error.value = ''
  } catch (failure) {
    if (current === request) error.value = errorMessage(failure)
  } finally {
    if (current === request) loading.value = false
  }
}

watch(() => [props.page, props.revision], () => load())
onMounted(() => {
  void load()
  timer = setInterval(() => {
    if (!document.hidden && !loading.value && runningCount.value > 0) void load(true)
  }, 2100)
})
onUnmounted(() => {
  clearInterval(timer)
  ++request
})
</script>

<template>
  <div v-if="!writable" class="inline-note view-notice"><AlertCircle :size="18" /><span>当前可查看文档与任务，启用知识库后可导入、更新和重试。</span></div>
  <div class="stats">
    <div v-for="stat in stats" :key="stat.tone" class="panel stat">
      <span class="stat-icon" :class="stat.tone"><component :is="stat.icon" :size="21" /></span>
      <div><span>{{ stat.label }}</span><strong>{{ stat.value ?? '—' }}</strong></div>
    </div>
  </div>
  <section class="panel list-panel" aria-label="库内文档">
    <div class="panel-heading">
      <div class="panel-title"><FileText :size="20" /><h2>库内文档</h2><span v-if="total !== undefined" class="count">{{ total }}</span></div>
      <div class="panel-actions">
        <button class="button secondary compact" type="button" :disabled="loading" @click="load()"><RefreshCw :size="15" :class="{ spinning: loading }" /> 刷新</button>
        <template v-if="writable">
          <button class="button secondary compact" type="button" @click="emit('import')"><Link2 :size="16" /> 导入官网单页</button>
          <button class="button primary compact" type="button" @click="emit('upload')"><Plus :size="17" /> 上传 Markdown</button>
        </template>
      </div>
    </div>
    <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="19" /><span>{{ error }}</span></div>
    <div v-if="loading && total === undefined && !error" class="state-center" role="status"><span class="spinner"></span> 正在读取文档</div>
    <template v-else-if="items.length">
      <div class="table-wrap">
        <table>
          <thead><tr><th scope="col">文档</th><th scope="col">适用范围</th><th scope="col">生效版本</th><th scope="col">最新任务</th><th scope="col">操作</th></tr></thead>
          <tbody>
            <tr v-for="document in items" :key="document.documentId">
              <td>
                <div class="document-title"><span class="file-icon"><FileText :size="16" /></span><button type="button" @click="emit('open', document.documentId)">{{ document.title }}</button></div>
                <a v-if="externalSourceLink(document.sourceUrl)" class="document-source" :href="externalSourceLink(document.sourceUrl)" target="_blank" rel="noopener noreferrer" :title="document.sourceUrl">查看来源 <ArrowUpRight :size="13" /></a>
                <template v-else-if="isSampleSource(document.sourceUrl)">
                  <button v-if="document.activeVersionId" type="button" class="document-source"
                    @click="emit('open', document.documentId)">查看样例原文</button>
                  <span v-else class="document-source sample-source">样例 · 无生效原文</span>
                </template>
              </td>
              <td>{{ [document.platform, document.appliesTo].filter(value => value && value !== 'ALL').join(' · ') || '通用' }}</td>
              <td><StatusPill :status="document.state" /><div v-if="document.activeVersionId" class="version-cell mono" :title="document.activeVersionId">{{ document.activeVersionId }}</div></td>
              <td><StatusPill :status="document.latestJob.status" /><div v-if="document.latestJob.errorCode" class="version-cell">{{ document.latestJob.errorCode }}</div></td>
              <td class="row-actions">
                <button type="button" @click="emit('open', document.documentId)">详情</button>
                <template v-if="writable">
                  <button type="button" @click="emit('update', document)">{{ document.state === 'OFFLINE' ? '重新上传' : '更新' }}</button>
                  <button v-if="canRefreshUrl(document)" type="button" @click="emit('import', document)">{{ document.state === 'OFFLINE' ? '重新导入官网' : '刷新官网' }}</button>
                  <button v-if="document.latestJob.status === 'FAILED'" type="button" :disabled="actionPending" @click="emit('retry', document)">重试</button>
                  <button v-if="document.state !== 'OFFLINE'" type="button" class="muted-action" :disabled="actionPending" @click="emit('offline', document)">下架</button>
                </template>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PageStepper :page="page" :size="pageSize" :total="total ?? 0" :pending="loading" @change="setPage" />
    </template>
    <div v-else-if="!error" class="empty-state">
      <div class="empty-illustration"><FileText :size="32" /></div>
      <h3>知识库还没有文档</h3>
      <p v-if="writable">上传 Markdown 或导入已获授权的 EngageLab MA 官方文档。</p>
    </div>
    <div v-else class="empty-state error-state">
      <div class="empty-illustration"><AlertCircle :size="28" /></div>
      <h3>文档列表暂不可用</h3>
      <button class="button secondary compact" type="button" @click="load()"><RefreshCw :size="15" /> 重新加载</button>
    </div>
  </section>
</template>
