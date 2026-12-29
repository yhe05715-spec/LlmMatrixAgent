<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { AlertCircle, Archive, CirclePause, CirclePlay, Settings2, Undo2 } from 'lucide-vue-next'
import { admin, AdminError, baseLabels, errorMessage, type BaseStatus, type KnowledgeBase } from '../api/admin'
import StatusPill from '../components/StatusPill.vue'

const props = defineProps<{ base: KnowledgeBase }>()
const emit = defineEmits<{ saved: [base: KnowledgeBase, message: string]; refresh: [] }>()
const name = ref(props.base.name)
const description = ref(props.base.description)
const revision = ref(props.base.revision)
const pending = ref(false)
const error = ref('')
type StatusAction = { status: BaseStatus; label: string; icon: typeof Archive; message: string }
const confirmation = ref<StatusAction>()
const actions = computed<StatusAction[]>(() => {
  const { status, applicationCount } = props.base
  if (status === 'ENABLED') return [{ status: 'DISABLED', label: '停用', icon: CirclePause,
    message: '暂停该库的检索和文档发布，保留现有关联及生效版本。执行中的任务可能失败，可在重新启用后手动重试。' }]
  if (status === 'ARCHIVED') return [{ status: 'DISABLED', label: '恢复归档', icon: Undo2,
    message: '恢复后知识库处于停用状态，可检查资料后再手动启用。' }]
  return [
    { status: 'ENABLED', label: '启用', icon: CirclePlay,
      message: '恢复库内生效版本的检索。启用后，已绑定且启用的应用恢复访问。当前共关联 ' + applicationCount + ' 个应用。' },
    { status: 'ARCHIVED', label: '归档', icon: Archive,
      message: '归档会保留文档和版本，库继续暂停服务。归档前须解绑所有应用并等待正在处理的任务结束。' },
  ]
})
const dirty = computed(() => name.value.trim() !== props.base.name || description.value.trim() !== props.base.description)

watch(() => props.base.revision, value => {
  revision.value = value
  name.value = props.base.name
  description.value = props.base.description
})

async function save(status = props.base.status) {
  if (pending.value || !name.value.trim()) return
  pending.value = true
  error.value = ''
  try {
    const result = await admin.editBase(props.base.id, { name: name.value.trim(), description: description.value.trim(), status, revision: revision.value })
    confirmation.value = undefined
    emit('saved', result, status === props.base.status ? '知识库设置已保存。' : '知识库状态已更新为「' + baseLabels[status] + '」。')
  } catch (failure) {
    error.value = errorMessage(failure)
    if (failure instanceof AdminError && failure.status === 409) {
      confirmation.value = undefined
      emit('refresh')
    }
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="settings-layout">
    <section class="panel settings-panel">
      <div class="panel-heading"><div class="panel-title"><Settings2 :size="19" /><h2>基本信息</h2></div></div>
      <form class="catalog-form settings-form" @submit.prevent="save()">
        <label>名称<input v-model="name" maxlength="80" required :disabled="pending"></label>
        <label>编码<input :value="base.code" class="mono" readonly></label>
        <label>说明<textarea v-model="description" rows="4" maxlength="500" :disabled="pending"></textarea></label>
        <div v-if="error && !confirmation" class="feedback error" role="alert"><AlertCircle :size="17" /><span>{{ error }}</span></div>
        <div><button class="button primary" type="submit" :disabled="pending || !dirty || !name.trim()">{{ pending && !confirmation ? '正在保存…' : '保存设置' }}</button></div>
      </form>
    </section>

    <section class="panel settings-panel">
      <div class="panel-heading"><div class="panel-title"><CirclePause :size="19" /><h2>服务状态</h2></div><StatusPill :status="base.status" /></div>
      <div class="state-actions">
        <div v-for="action in actions" :key="action.status" class="state-action">
          <div><strong>{{ action.label }}知识库</strong><p>{{ action.message }}</p></div>
          <button class="button secondary compact" type="button" :disabled="pending || dirty" @click="error = ''; confirmation = action">
            <component :is="action.icon" :size="16" /> {{ action.label }}
          </button>
        </div>
        <p v-if="dirty" class="muted-copy">保存基本信息后可更改服务状态。</p>
      </div>
    </section>

    <ElDialog v-if="confirmation" :model-value="true" :title="confirmation.label + ' · ' + base.name" width="min(490px, calc(100% - 24px))"
      :close-on-click-modal="false" :close-on-press-escape="!pending" :show-close="!pending" @close="confirmation = undefined; error = ''">
      <p class="dialog-copy">{{ confirmation.message }}</p>
      <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="17" /><span>{{ error }}</span></div>
      <footer class="dialog-actions">
        <button class="button secondary" type="button" :disabled="pending" @click="confirmation = undefined; error = ''">取消</button>
        <button class="button" :class="confirmation.status === 'ENABLED' ? 'primary' : 'danger'" type="button" :disabled="pending"
          @click="save(confirmation.status)">{{ pending ? '正在更新…' : '确认' + confirmation.label }}</button>
      </footer>
    </ElDialog>
  </div>
</template>
