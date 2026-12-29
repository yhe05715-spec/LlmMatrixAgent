<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { AlertCircle, Archive, Blocks, BookOpen, CheckCircle2, ChevronRight, Code2, Database, FileText, FlaskConical, Layers3, Monitor, RefreshCw, Settings2, ShieldCheck } from 'lucide-vue-next'
import { admin, developer, AdminError, errorMessage, type Application, type Job, type KnowledgeBase, type KnowledgeDocument } from './api/admin'
import { baseHref, baseTabs, readRoute, type BaseTab } from './routes'
import CreateBaseDialog from './components/CreateBaseDialog.vue'
import ImportUrlDialog from './components/ImportUrlDialog.vue'
import StatusPill from './components/StatusPill.vue'
import UploadDialog from './components/UploadDialog.vue'
import ApplicationsView from './views/ApplicationsView.vue'
import BasesView from './views/BasesView.vue'
import BaseSettingsView from './views/BaseSettingsView.vue'
import DocumentsView from './views/DocumentsView.vue'
import DocumentDetailView from './views/DocumentDetailView.vue'
import RetrievalView from './views/RetrievalView.vue'
import ToolsView from './views/ToolsView.vue'
import DeveloperView from './views/DeveloperView.vue'

const labels = { tools:'工具与 MCP', bases: '知识库', applications: '应用配置', retrieval: '检索测试', developer: '开发者中心', missing: '页面不存在' }
const nav = [
  { page: 'tools', icon: Settings2 },
  { page: 'bases', icon: BookOpen },
  { page: 'applications', icon: Blocks },
  { page: 'retrieval', icon: FlaskConical },
] as const
const tabs: Record<BaseTab, { label: string; icon: typeof FileText }> = {
  documents: { label: '文档', icon: FileText },
  retrieval: { label: '检索测试', icon: FlaskConical },
  applications: { label: '关联应用', icon: Blocks },
  settings: { label: '设置', icon: Settings2 },
}

const route = ref(readRoute(location.hash))
const baseRoute = computed(() => route.value.page === 'base' ? route.value : undefined)
const bases = ref<KnowledgeBase[]>([])
const applications = ref<Application[]>([])
const base = computed(() => bases.value.find(item => item.id === baseRoute.value?.baseId))
const linkedApplications = computed(() => applications.value.filter(app => base.value && app.baseIds.includes(base.value.id)))
const showApplications = computed(() => route.value.page === 'applications' || baseRoute.value?.tab === 'applications')
const developerEnabled = ref(false)
const basesLoaded = ref(false)
const appsLoaded = ref(false)
const basesLoading = ref(false)
const appsLoading = ref(false)
const baseError = ref('')
const appsError = ref('')
const currentPage = computed(() => route.value.page === 'base'
  ? route.value.documentId ? '文档详情' : tabs[route.value.tab].label
  : labels[route.value.page])

let basesRequest = 0
let appsRequest = 0
let pageVersion = 0
const creating = ref(false)
interface ImportSelection { base: KnowledgeBase; target?: KnowledgeDocument }
const upload = ref<ImportSelection>()
const importUrl = ref<ImportSelection>()
const offline = ref<KnowledgeDocument>()
const actionError = ref('')
const actionPending = ref(false)
const actionNotice = ref('')
const revision = ref(0)
const page = ref(1)

async function loadBases() {
  const request = ++basesRequest
  basesLoading.value = true
  try {
    const result = await admin.bases()
    if (request !== basesRequest) return
    bases.value = result
    basesLoaded.value = true
    baseError.value = ''
  } catch (failure) {
    if (request === basesRequest) baseError.value = errorMessage(failure)
  } finally {
    if (request === basesRequest) basesLoading.value = false
  }
}

async function loadApplications() {
  const request = ++appsRequest
  appsLoading.value = true
  try {
    const result = await admin.applications()
    if (request !== appsRequest) return
    applications.value = result
    appsLoaded.value = true
    appsError.value = ''
  } catch (failure) {
    if (request === appsRequest) appsError.value = errorMessage(failure)
  } finally {
    if (request === appsRequest) appsLoading.value = false
  }
}

function refreshCatalog() {
  void loadBases()
  if (showApplications.value) void loadApplications()
}

function updateRoute() {
  const previousBase = baseRoute.value?.baseId
  route.value = readRoute(location.hash)
  ++pageVersion
  if (previousBase !== baseRoute.value?.baseId) page.value = 1
  creating.value = false
  upload.value = undefined
  importUrl.value = undefined
  offline.value = undefined
  actionError.value = ''
  actionNotice.value = ''
  actionPending.value = false
  refreshCatalog()
}

function saveBase(result: KnowledgeBase, message: string) {
  ++basesRequest
  basesLoading.value = false
  bases.value = [...bases.value.filter(item => item.id !== result.id), result]
    .sort((left, right) => left.code.localeCompare(right.code))
  actionNotice.value = message
}

function created(result: KnowledgeBase) {
  creating.value = false
  saveBase(result, '已创建「' + result.name + '」。')
  void loadBases()
}

function savedApplication(result: Application) {
  ++appsRequest
  appsLoading.value = false
  applications.value = [...applications.value.filter(item => item.id !== result.id), result]
    .sort((left, right) => left.code.localeCompare(right.code))
  actionNotice.value = '已保存应用「' + result.name + '」。'
  refreshCatalog()
}

function showDocument(id: string) {
  if (base.value) location.hash = baseHref(base.value.id, 'documents', id)
}

function openUpload(target?: KnowledgeDocument) {
  if (base.value?.status === 'ENABLED') upload.value = { base: base.value, target }
}

function openImport(target?: KnowledgeDocument) {
  if (base.value?.status === 'ENABLED') importUrl.value = { base: base.value, target }
}

function uploaded(jobs: Job[], baseId: string) {
  if (baseRoute.value?.baseId !== baseId) return
  actionNotice.value = '已收到 ' + jobs.length + ' 个处理任务。'
  page.value = 1
  ++revision.value
  void loadBases()
}

async function runDocumentAction(action: (baseId: string) => Promise<unknown>, success: string) {
  const currentBase = base.value
  if (currentBase?.status !== 'ENABLED' || actionPending.value) return
  const currentPage = pageVersion
  actionPending.value = true
  actionError.value = ''
  actionNotice.value = ''
  try {
    await action(currentBase.id)
    if (currentPage !== pageVersion) return
    offline.value = undefined
    actionNotice.value = success
  } catch (failure) {
    if (currentPage === pageVersion) actionError.value = errorMessage(failure)
    if (failure instanceof AdminError && failure.status === 409) void loadBases()
  } finally {
    if (currentPage === pageVersion) {
      actionPending.value = false
      ++revision.value
      void loadBases()
    }
  }
}

function retry(document: KnowledgeDocument) {
  void runDocumentAction(baseId => admin.retry(baseId, document.latestJob.jobId), '处理任务已重新入队。')
}

function requestOffline(document: KnowledgeDocument) {
  offline.value = document
  actionError.value = ''
  actionNotice.value = ''
}

function confirmOffline() {
  const target = offline.value
  if (target) void runDocumentAction(baseId => admin.offline(baseId, target.documentId), '文档已下架。')
}

onMounted(() => {
  window.addEventListener('hashchange', updateRoute)
  void developer.status().then(result => { developerEnabled.value = result.enabled }).catch(() => {})
  refreshCatalog()
})
onUnmounted(() => {
  window.removeEventListener('hashchange', updateRoute)
  ++basesRequest
  ++appsRequest
  ++pageVersion
})
</script>

<template>
  <div class="admin-shell">
    <aside class="sidebar" aria-label="管理台导航">
      <a class="brand" href="#/bases"><span class="brand-mark"><Layers3 :size="21" /></span><div><strong>LLM Matrix</strong><span>知识管理台</span></div></a>
      <span class="sidebar-label">工作区</span>
      <nav class="nav" aria-label="工作区">
        <a v-for="entry in nav" :key="entry.page" class="nav-item" :href="'#/' + entry.page"
          :aria-current="route.page === entry.page || (entry.page === 'bases' && baseRoute) ? 'page' : undefined">
          <component :is="entry.icon" :size="17" />{{ labels[entry.page] }}
        </a>
        <a v-if="developerEnabled" class="nav-item" href="#/developer"
          :aria-current="route.page === 'developer' ? 'page' : undefined"><Code2 :size="17" />开发者中心</a>
      </nav>
      <footer class="sidebar-foot"><ShieldCheck :size="17" /> 本机管理入口</footer>
    </aside>
    <main class="workspace">
      <header class="topbar">
        <div class="breadcrumbs">
          <a href="#/bases">工作区</a><ChevronRight :size="14" />
          <template v-if="base"><a :href="baseHref(base.id)">{{ base.name }}</a><ChevronRight :size="14" /></template>
          <strong>{{ currentPage }}</strong>
        </div>
        <span class="environment"><Monitor :size="15" /> 本机工作台</span>
      </header>
      <div class="page">
        <div v-if="baseError || (showApplications && appsError)" class="feedback error action-feedback" role="alert">
          <AlertCircle :size="19" /><span>{{ baseError || appsError }}</span>
          <button class="button secondary compact" type="button" @click="refreshCatalog"><RefreshCw :size="15" /> 重新读取</button>
        </div>
        <div v-if="actionError && !offline" class="feedback error action-feedback" role="alert"><AlertCircle :size="19" /><span>{{ actionError }}</span></div>
        <div v-if="actionNotice" class="feedback success action-feedback" role="status"><CheckCircle2 :size="18" /><span>{{ actionNotice }}</span></div>

        <BasesView v-if="route.page === 'bases'" :bases="bases" :loaded="basesLoaded" :loading="basesLoading"
          @create="creating = true" @refresh="loadBases" />
        <ApplicationsView v-else-if="route.page === 'applications'" :applications="applications" :bases="bases"
          :loading="appsLoading || basesLoading" :loaded="appsLoaded && basesLoaded" @saved="savedApplication" @refresh="refreshCatalog" />
        <RetrievalView v-else-if="route.page === 'retrieval'" :bases="bases" />
        <ToolsView v-else-if="route.page === 'tools'" />
        <DeveloperView v-else-if="route.page === 'developer'" />
        <template v-else-if="base && baseRoute">
          <section class="panel base-header">
            <div class="base-heading">
              <span class="base-emblem"><Database :size="25" /></span>
              <div><div class="base-heading-title"><h1>{{ base.name }}</h1><StatusPill :status="base.status" /></div>
                <div class="base-heading-meta"><code>{{ base.code }}</code><span>{{ base.documentCount }} 份生效文档</span><span>{{ base.applicationCount }} 个关联应用</span></div>
                <p v-if="base.description">{{ base.description }}</p>
              </div>
            </div>
            <nav class="base-tabs" aria-label="知识库管理">
              <a v-for="key in baseTabs" :key="key" :href="baseHref(base.id, key)" :aria-current="key === baseRoute.tab ? 'page' : undefined">
                <component :is="tabs[key].icon" :size="17" />{{ tabs[key].label }}
              </a>
            </nav>
          </section>
          <DocumentDetailView v-if="baseRoute.documentId" :key="base.id + '/' + baseRoute.documentId" :base="base" :id="baseRoute.documentId"
            :revision="revision" :action-pending="actionPending" @update="openUpload" @import="openImport" @retry="retry" @offline="requestOffline" @settled="loadBases" />
          <DocumentsView v-else-if="baseRoute.tab === 'documents'" :key="base.id" v-model:page="page" :base="base" :revision="revision"
            :action-pending="actionPending" @open="showDocument"
            @upload="openUpload()" @import="openImport" @update="openUpload" @retry="retry" @offline="requestOffline" @settled="loadBases" />
          <RetrievalView v-else-if="baseRoute.tab === 'retrieval'" :key="'test/' + base.id" :bases="bases" :base="base" />
          <section v-else-if="baseRoute.tab === 'applications'" class="panel">
            <div class="panel-heading">
              <div class="panel-title"><Blocks :size="19" /><h2>关联应用</h2></div>
              <a class="button secondary compact" href="#/applications">配置应用 <ChevronRight :size="15" /></a>
            </div>
            <div v-if="appsLoading && !appsLoaded" class="state-center" role="status"><span class="spinner"></span> 正在读取应用</div>
            <div v-else-if="linkedApplications.length" class="linked-applications">
              <div v-for="app in linkedApplications" :key="app.id">
                <span class="file-icon"><Blocks :size="17" /></span>
                <div><strong>{{ app.name }}</strong><code>{{ app.code }}</code></div>
                <span class="status-pill" :class="app.effectiveBaseIds.includes(base.id) ? 'green' : 'amber'"><i></i>{{ app.effectiveBaseIds.includes(base.id) ? '可检索' : '暂停检索' }}</span>
              </div>
            </div>
            <div v-else-if="appsLoaded" class="empty-state"><div class="empty-illustration"><Blocks :size="28" /></div><h3>该库尚未关联应用</h3></div>
          </section>
          <BaseSettingsView v-else :key="'settings/' + base.id" :base="base" @saved="saveBase" @refresh="loadBases" />
        </template>
        <div v-else-if="baseRoute && basesLoading" class="panel state-center" role="status"><span class="spinner"></span> 正在读取知识库</div>
        <div v-else-if="route.page === 'missing' || basesLoaded" class="panel empty-state">
          <div class="empty-illustration"><BookOpen :size="28" /></div><h3>找不到所请求的页面或知识库</h3>
          <a class="button secondary compact" href="#/bases">返回知识库</a>
        </div>
      </div>
    </main>

    <CreateBaseDialog v-if="creating" @close="creating = false" @created="created" @refresh="loadBases" />
    <UploadDialog v-if="upload" :base="upload.base" :target="upload.target"
      @close="upload = undefined" @submitted="jobs => upload && uploaded(jobs, upload.base.id)" />
    <ImportUrlDialog v-if="importUrl" :base="importUrl.base" :target="importUrl.target"
      @close="importUrl = undefined" @submitted="job => importUrl && uploaded([job], importUrl.base.id)" />
    <ElDialog v-if="offline" :model-value="true" title="下架文档" width="min(470px, calc(100% - 24px))"
      :show-close="!actionPending" :close-on-click-modal="false" :close-on-press-escape="!actionPending"
      @close="offline = undefined; actionError = ''">
      <div class="offline-copy"><span class="offline-icon"><Archive :size="22" /></span><div>
        <strong>{{ offline.title }}</strong><p>确认后，当前版本将停止被召回。需要再次公开时，请重新导入。</p>
      </div></div>
      <div v-if="actionError" class="feedback error" role="alert"><AlertCircle :size="19" /><span>{{ actionError }}</span></div>
      <footer class="dialog-actions">
        <button class="button secondary" type="button" :disabled="actionPending" @click="offline = undefined; actionError = ''">取消</button>
        <button class="button danger" type="button" :disabled="actionPending" @click="confirmOffline">{{ actionPending ? '正在下架…' : '确认下架' }}</button>
      </footer>
    </ElDialog>
  </div>
</template>
