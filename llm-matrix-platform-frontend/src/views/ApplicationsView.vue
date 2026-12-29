<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { AlertCircle, Blocks, Check, CircleHelp, Database, Plus, RefreshCw } from 'lucide-vue-next'
import { admin, AdminError, errorMessage, type Application, type KnowledgeBase } from '../api/admin'
import ApplicationCredentials from '../components/ApplicationCredentials.vue'
import StatusPill from '../components/StatusPill.vue'

const props = defineProps<{ applications: Application[]; bases: KnowledgeBase[]; loading: boolean; loaded: boolean }>()
const emit = defineEmits<{ saved: [application: Application]; refresh: [] }>()
const selectedId = ref('')
const current = computed(() => props.applications.find(app => app.id === selectedId.value) ?? props.applications[0])
const draft = ref<string[]>([])
const pending = ref(false)
const confirmEmpty = ref(false)
const error = ref('')
const creating = ref(false)
const createError = ref('')
const newApp = ref({ code: '', name: '' })
const confirmStatus = ref(false)
const dirty = computed(() => !!current.value && (draft.value.length !== current.value.baseIds.length
  || draft.value.some(id => !current.value?.baseIds.includes(id))))
const effectiveBases = computed(() => props.bases.filter(base => current.value?.effectiveBaseIds.includes(base.id)))

watch(() => [current.value?.id, current.value?.revision], () => {
  draft.value = [...(current.value?.baseIds ?? [])]
}, { immediate: true })

function select(id: string) {
  selectedId.value = id
  error.value = ''
}

function beginCreate() {
  newApp.value = { code: '', name: '' }
  createError.value = ''
  creating.value = true
}

async function createApplication() {
  if (pending.value) return
  pending.value = true
  createError.value = ''
  try {
    const result = await admin.createApplication({ code: newApp.value.code.trim(), name: newApp.value.name.trim() })
    emit('saved', result)
    select(result.id)
    creating.value = false
  } catch (failure) {
    createError.value = errorMessage(failure)
  } finally {
    pending.value = false
  }
}

async function changeStatus() {
  const app = current.value
  if (!app || pending.value) return
  error.value = ''
  pending.value = true
  try {
    const result = await admin.setApplicationStatus(app.id, { revision: app.revision, enabled: !app.enabled })
    emit('saved', result)
  } catch (failure) {
    error.value = errorMessage(failure)
    if (failure instanceof AdminError && failure.status === 409) emit('refresh')
  } finally {
    confirmStatus.value = false
    pending.value = false
  }
}

function requestSave() {
  if (draft.value.length) void save()
  else confirmEmpty.value = true
}

async function save() {
  const application = current.value
  if (!application || pending.value || !dirty.value) return
  pending.value = true
  error.value = ''
  try {
    const result = await admin.replaceBindings(application.id, { revision: application.revision, baseIds: [...draft.value] })
    confirmEmpty.value = false
    emit('saved', result)
  } catch (failure) {
    confirmEmpty.value = false
    error.value = errorMessage(failure)
    if (failure instanceof AdminError && failure.status === 409) {
      draft.value = [...application.baseIds]
      emit('refresh')
    }
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <section class="page-heading catalog-heading">
    <div><h1>应用配置</h1><p>管理调用中台的应用、知识库和独立凭证。</p></div>
    <div class="app-header-actions"><button type="button" class="button primary" :disabled="pending" @click="beginCreate"><Plus :size="17" /> 新建应用</button>
    <button class="button secondary" type="button" :disabled="loading || pending" @click="emit('refresh')">
      <RefreshCw :size="17" :class="{ spinning: loading }" /> 刷新
    </button></div>
  </section>
  <div v-if="loading && !loaded" class="panel state-center" role="status"><span class="spinner"></span> 正在读取应用</div>
  <section v-else-if="current" class="application-layout">
    <nav class="panel application-menu" aria-label="应用">
      <div class="panel-heading"><div class="panel-title"><Blocks :size="17" /><h2>应用</h2></div></div>
      <div class="application-options">
        <button v-for="application in applications" :key="application.id" type="button" class="application-option"
          :disabled="pending" :aria-pressed="current.id === application.id" @click="select(application.id)">
          <span class="file-icon"><Blocks :size="16" /></span>
          <span><strong>{{ application.name }}</strong><code>{{ application.code }}</code></span>
        </button>
      </div>
    </nav>
    <div class="application-content">
      <section class="panel app-summary">
        <div class="panel-heading">
          <div class="panel-title"><Blocks :size="19" /><h2>{{ current.name }}</h2></div>
          <div class="app-header-actions">
            <StatusPill :status="current.enabled ? 'ENABLED' : 'DISABLED'" />
            <button class="button secondary compact" type="button" :disabled="pending" @click="confirmStatus = true">
              {{ current.enabled ? '停用应用' : '启用应用' }}
            </button>
          </div>
        </div>
        <div class="app-effective">
          <div><strong>已绑定 {{ current.baseIds.length }} 个</strong><small>实际可用 {{ current.effectiveBaseIds.length }} 个</small></div>
          <ul v-if="effectiveBases.length" class="scope-tags" aria-label="实际可用知识库">
            <li v-for="base in effectiveBases" :key="base.id"><Check :size="13" /> {{ base.name }}</li>
          </ul>
          <p v-else class="muted-copy">当前没有可检索的知识库。</p>
        </div>
      </section>

      <ApplicationCredentials :key="current.id" :application="current" />

      <form class="panel binding-panel" @submit.prevent="requestSave">
        <div class="panel-heading"><div class="panel-title"><Database :size="19" /><h2>绑定知识库</h2></div><span class="count">已选 {{ draft.length }}</span></div>
        <div class="binding-body">
          <div class="inline-note"><CircleHelp :size="17" /><span>可新增启用的知识库。已绑定的停用库可保留，重新启用后恢复检索。</span></div>
          <div v-if="bases.length" class="binding-list">
            <label v-for="base in bases" :key="base.id" :class="{ unavailable: base.status !== 'ENABLED' && !current.baseIds.includes(base.id) }">
              <input v-model="draft" type="checkbox" :value="base.id"
                :disabled="pending || base.status === 'ARCHIVED' || (base.status === 'DISABLED' && !current.baseIds.includes(base.id))">
              <span><strong>{{ base.name }}</strong><code>{{ base.code }}</code></span>
              <StatusPill :status="base.status" />
            </label>
          </div>
          <p v-else class="muted-copy">请先在「知识库」页面创建库。</p>
          <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="17" /><span>{{ error }}</span></div>
          <div class="binding-actions">
            <button class="button secondary" type="button" :disabled="!dirty || pending" @click="draft = [...current.baseIds]; error = ''">取消修改</button>
            <button class="button primary" type="submit" :disabled="!dirty || pending">{{ pending ? '正在保存…' : '保存绑定' }}</button>
          </div>
        </div>
      </form>
    </div>
  </section>
  <section v-else-if="loaded" class="panel empty-state">
    <div class="empty-illustration"><Blocks :size="29" /></div><h3>暂无应用</h3>
  </section>

  <ElDialog v-if="creating" :model-value="true" title="新建应用" width="min(470px, calc(100% - 24px))"
    :close-on-click-modal="false" :close-on-press-escape="!pending" :show-close="!pending" @close="creating = false">
    <form class="catalog-form" @submit.prevent="createApplication">
      <label>应用名称 <input v-model="newApp.name" required maxlength="80"></label>
      <label>应用编码 <input v-model="newApp.code" required pattern="[a-z][a-z0-9\-]{1,63}" maxlength="64" placeholder="例如 crm-support"></label>
      <p class="muted-copy">应用创建后可绑定知识库，并为服务端签发独立凭证。</p>
      <p v-if="createError" class="feedback error" role="alert">{{ createError }}</p>
      <footer class="dialog-actions"><button type="button" class="button secondary" :disabled="pending" @click="creating = false">取消</button>
        <button type="submit" class="button primary" :disabled="pending">创建应用</button></footer>
    </form>
  </ElDialog>

  <ElDialog v-if="confirmStatus && current" :model-value="true" :title="current.enabled ? '停用应用' : '启用应用'"
    width="min(470px, calc(100% - 24px))" :close-on-click-modal="false"
    :close-on-press-escape="!pending" :show-close="!pending" @close="confirmStatus = false">
    <p class="dialog-copy">{{ current.enabled ? '停用后，新请求将被拒绝。已有绑定及凭证会保留。' : '启用后，尚未撤销的凭证会恢复可用。' }}</p>
    <footer class="dialog-actions"><button type="button" class="button secondary" :disabled="pending" @click="confirmStatus = false">取消</button>
      <button type="button" :class="['button', current.enabled ? 'danger' : 'primary']" :disabled="pending" @click="changeStatus">确认</button></footer>
  </ElDialog>

  <ElDialog v-if="confirmEmpty" :model-value="true" title="清空知识库绑定" width="min(470px, calc(100% - 24px))"
    :close-on-click-modal="false" :close-on-press-escape="!pending" :show-close="!pending" @close="confirmEmpty = false">
    <p class="dialog-copy">确认后，{{ current?.name }} 将失去全部知识库访问权限。后续提问与追问都将按清空后的范围处理。</p>
    <footer class="dialog-actions">
      <button class="button secondary" type="button" :disabled="pending" @click="confirmEmpty = false">返回</button>
      <button class="button danger" type="button" :disabled="pending" @click="save">{{ pending ? '正在保存…' : '确认清空' }}</button>
    </footer>
  </ElDialog>
</template>
