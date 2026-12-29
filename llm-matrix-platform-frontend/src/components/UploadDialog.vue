<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import { AlertCircle, Check, FileText, FileUp, Info, Plus, X } from 'lucide-vue-next'
import { admin, errorMessage, secureLink, type Job, type KnowledgeBase, type KnowledgeDocument } from '../api/admin'
import StatusPill from './StatusPill.vue'

const props = defineProps<{ base: KnowledgeBase; target?: KnowledgeDocument }>()
const emit = defineEmits<{ close: []; submitted: [jobs: Job[]] }>()
interface UploadItem {
  id: number
  file: File
  title: string
  sourceUrl: string
  platform: string
  appliesTo: string
  error?: string
  job?: Job
  running?: boolean
}
const items = ref<UploadItem[]>([])
const fileInput = ref<HTMLInputElement>()
const sending = ref(false)
const authorized = ref(false)
const dragging = ref(false)
const reimport = computed(() => props.target?.state === 'OFFLINE')
const heading = computed(() => reimport.value ? '重新导入文档' : props.target ? '更新文档' : '上传 Markdown')
const canSubmit = computed(() => items.value.some(item => !item.job && !validateFile(item.file)) && authorized.value && !sending.value)
const byteLimit = 2 * 1024 * 1024
let nextId = 0

function validateFile(file: File) {
  if (!/\.md$/i.test(file.name)) return '仅支持 .md 文件。'
  if (file.size === 0) return '文件为空。'
  if (file.size > byteLimit) return '文件超过 2 MiB 上限。'
  return undefined
}

function addFiles(files: FileList | null) {
  if (!files || sending.value) return
  const selected = Array.from(files).slice(0, props.target ? 1 : files.length)
  const added = selected.map(file => ({
    id: ++nextId,
    file,
    title: props.target?.title ?? file.name.replace(/\.md$/i, ''),
    sourceUrl: props.target?.sourceUrl ?? '',
    platform: props.target?.platform ?? '',
    appliesTo: props.target?.appliesTo ?? '',
    error: validateFile(file),
  }))
  items.value = props.target ? added : [...items.value, ...added]
}

function selectFiles(event: Event) {
  const input = event.target as HTMLInputElement
  addFiles(input.files)
  input.value = ''
}

function dropFiles(event: DragEvent) {
  dragging.value = false
  addFiles(event.dataTransfer?.files ?? null)
}

async function upload(item: UploadItem): Promise<Job | undefined> {
  const fileError = validateFile(item.file)
  if (fileError) {
    item.error = fileError
    return
  }
  if (!item.title.trim() || item.title.length > 255 || !secureLink(item.sourceUrl.trim())) {
    item.error = '请填写标题（最多 255 字符）和有效的 HTTPS 来源链接。'
    return
  }
  item.error = undefined
  item.running = true
  const body = new FormData()
  body.append('file', item.file)
  body.append('title', item.title.trim())
  body.append('sourceUrl', item.sourceUrl.trim())
  if (item.platform.trim()) body.append('platform', item.platform.trim())
  if (item.appliesTo.trim()) body.append('appliesTo', item.appliesTo.trim())
  if (reimport.value) body.append('reimport', 'true')
  try {
    item.job = await admin.upload(props.base.id, body)
    return item.job
  } catch (error) {
    item.error = errorMessage(error)
  } finally {
    item.running = false
  }
}

async function submit() {
  if (!canSubmit.value) return
  sending.value = true
  const queue = items.value.filter(item => !item.job)
  const submitted: Job[] = []
  let cursor = 0
  async function uploadNext() {
    while (cursor < queue.length) {
      const item = queue[cursor++]
      const job = await upload(item)
      if (job) submitted.push(job)
    }
  }
  try {
    await Promise.all([uploadNext(), uploadNext()])
    if (submitted.length) emit('submitted', submitted)
  } finally {
    sending.value = false
  }
}

function sizeLabel(bytes: number) {
  return bytes >= 1024 ? (bytes / 1024).toFixed(1) + ' KiB' : bytes + ' B'
}
</script>

<template>
  <ElDialog :model-value="true" :title="heading" width="min(740px, calc(100% - 24px))"
    :close-on-click-modal="false" :close-on-press-escape="!sending" :show-close="!sending" @close="emit('close')">
    <form class="upload-form" @submit.prevent="submit">
      <div class="inline-note"><Info :size="18" /><span>目标知识库为「{{ base.name }}」。{{ reimport ? '重新入库成功后自动生效。' : '仅上传已获公开及外发授权的内容，处理成功后自动生效。' }}</span></div>
      <input ref="fileInput" hidden type="file" accept=".md,text/markdown" :multiple="!target" @change="selectFiles">
      <button class="drop-zone" :class="{ dragging }" type="button" :disabled="sending"
        @click="fileInput?.click()" @dragenter.prevent="dragging = true" @dragover.prevent @dragleave.prevent="dragging = false"
        @drop.prevent="dropFiles">
        <span class="drop-icon"><FileUp :size="25" /></span>
        <strong>{{ items.length ? (target ? '更换 Markdown 文件' : '添加更多文件') : '选择文件或拖到这里' }}</strong>
        <small>{{ target ? '单个 Markdown 文件' : '支持多选 Markdown 文件' }} · 每个最多 2 MiB</small>
      </button>
      <div v-if="items.length" class="upload-items">
        <section v-for="item in items" :key="item.id" class="upload-item">
          <header>
            <span class="file-icon"><FileText :size="17" /></span>
            <div><strong>{{ item.file.name }}</strong><small>{{ sizeLabel(item.file.size) }}</small></div>
            <StatusPill v-if="item.job" :status="item.job.status" />
            <span v-else-if="item.running" class="status-pill blue"><i></i>提交中</span>
            <button class="icon-button" type="button" aria-label="移除文件" :disabled="sending"
              @click="items = items.filter(entry => entry.id !== item.id)"><X :size="16" /></button>
          </header>
          <div v-if="!validateFile(item.file)" class="form-grid">
            <label>标题 <span>*</span><input v-model="item.title" maxlength="255" placeholder="文档标题" :disabled="sending || !!item.job"></label>
            <label>来源链接 <span>*</span><input v-model="item.sourceUrl" type="text" inputmode="url"
                placeholder="https://…" :disabled="sending || !!item.job || !!target"></label>
            <label>适用平台<input v-model="item.platform" placeholder="例如 Server、Android" :disabled="sending || !!item.job || !!target"></label>
            <label>适用版本<input v-model="item.appliesTo" placeholder="例如 v3" :disabled="sending || !!item.job || !!target"></label>
          </div>
          <p v-if="item.error" class="inline-error" role="alert"><AlertCircle :size="16" />{{ item.error }}</p>
          <p v-else-if="item.job" class="submitted-note"><Check :size="16" />已收到任务，可在文档列表或详情查看进度。</p>
        </section>
      </div>
      <label class="authorized"><input v-model="authorized" type="checkbox" :disabled="sending"> 我确认所选文档可以公开并对外发送。</label>
      <footer class="dialog-actions">
        <button type="button" class="button secondary" :disabled="sending" @click="emit('close')">关闭</button>
        <button type="submit" class="button primary" :disabled="!canSubmit"><Plus :size="17" />{{ sending ? '正在提交…' : reimport ? '确认重新导入' : '提交处理' }}</button>
      </footer>
    </form>
  </ElDialog>
</template>
