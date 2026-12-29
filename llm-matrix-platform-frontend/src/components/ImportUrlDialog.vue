<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { AlertCircle, Check, Info, Link2 } from 'lucide-vue-next'
import { admin, errorMessage, isOfficialPage, type Job, type KnowledgeBase, type KnowledgeDocument } from '../api/admin'
import StatusPill from './StatusPill.vue'

const props = defineProps<{ base: KnowledgeBase; target?: KnowledgeDocument }>()
const emit = defineEmits<{ close: []; submitted: [job: Job] }>()
const url = ref(props.target?.sourceUrl ?? '')
const reimport = ref(props.target?.state === 'OFFLINE')
const authorized = ref(false)
const pending = ref(false)
const error = ref('')
const job = ref<Job>()
const href = computed(() => url.value.trim())
const valid = computed(() => href.value.length <= 2048 && isOfficialPage(href.value))
const ready = computed(() => valid.value && authorized.value && !pending.value && !job.value)

async function submit() {
  if (!ready.value) return
  pending.value = true
  error.value = ''
  try {
    const result = await admin.importUrl(props.base.id, href.value, reimport.value)
    job.value = result
    emit('submitted', result)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <ElDialog :model-value="true" :title="target ? (reimport ? '重新导入官网文档' : '刷新官网文档') : '导入官网单页'"
    width="min(570px, calc(100% - 24px))" :close-on-click-modal="false" :close-on-press-escape="!pending" :show-close="!pending" @close="emit('close')">
    <form class="catalog-form" @submit.prevent="submit">
      <div class="inline-note"><Info :size="18" /><span>目标知识库为「{{ base.name }}」。正文变更时，新版本处理成功后自动生效。</span></div>
      <label>EngageLab MA 官方文档地址
        <input v-model="url" type="text" inputmode="url" maxlength="2048" required
          placeholder="https://www.engagelab.com/zh_CN/docs/marketing-automation/…" :readonly="!!target" :disabled="pending || !!job" aria-describedby="url-import-hint">
      </label>
      <small id="url-import-hint">支持 www.engagelab.com 的中英文 MA 文档单页。页面正文无法提取时可上传 Markdown。</small>
      <p v-if="href && !valid" class="inline-error"><AlertCircle :size="15" />请输入有效的 EngageLab MA 官方文档地址。</p>
      <label class="authorized"><input v-model="authorized" type="checkbox" :disabled="pending || !!job"> 我确认该页面内容已获公开及外发授权。</label>
      <label v-if="!target" class="authorized"><input v-model="reimport" type="checkbox" :disabled="pending || !!job"> 如该来源已下架，允许重新导入。</label>
      <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="17" /><span>{{ error }}</span></div>
      <div v-if="job" class="feedback success" role="status">
        <Check :size="18" /><span>已取得处理任务，可在文档列表查看详情。</span><StatusPill :status="job.status" />
      </div>
      <footer class="dialog-actions">
        <button class="button secondary" type="button" :disabled="pending" @click="emit('close')">关闭</button>
        <button class="button primary" type="submit" :disabled="!ready"><Link2 :size="17" /> {{ pending ? '正在提交…' : '提交导入' }}</button>
      </footer>
    </form>
  </ElDialog>
</template>
