<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import { AlertCircle, Database } from 'lucide-vue-next'
import { admin, AdminError, errorMessage, type KnowledgeBase } from '../api/admin'

const emit = defineEmits<{ close: []; created: [base: KnowledgeBase]; refresh: [] }>()
const name = ref('')
const code = ref('')
const description = ref('')
const pending = ref(false)
const error = ref('')
const codeValid = computed(() => /^[a-z][a-z0-9-]{1,63}$/.test(code.value.trim()))
const ready = computed(() => name.value.trim() && codeValid.value && !pending.value)

async function create() {
  if (!ready.value) return
  pending.value = true
  error.value = ''
  try {
    const base = await admin.createBase({ name: name.value.trim(), code: code.value.trim(), description: description.value.trim() })
    emit('created', base)
  } catch (failure) {
    error.value = errorMessage(failure)
    if (failure instanceof AdminError && failure.status === 409) emit('refresh')
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <ElDialog :model-value="true" title="新建知识库" width="min(520px, calc(100% - 24px))"
    :close-on-click-modal="false" :close-on-press-escape="!pending" :show-close="!pending" @close="emit('close')">
    <form class="catalog-form" @submit.prevent="create">
      <div class="inline-note"><Database :size="18" /><span>新库创建后即启用，可上传已获公开授权的文档。</span></div>
      <label>名称<input v-model="name" maxlength="80" required placeholder="例如：MA 旅程" :disabled="pending"></label>
      <label>编码<input v-model="code" maxlength="64" required placeholder="例如：ma-journey" spellcheck="false" :disabled="pending" aria-describedby="base-code-tip"></label>
      <small id="base-code-tip">2–64 个字符，以小写字母开头，可用小写字母、数字和连字符。创建后固定。</small>
      <label>说明<textarea v-model="description" rows="3" maxlength="500" placeholder="这个知识库涵盖哪些资料？" :disabled="pending"></textarea></label>
      <div v-if="error" class="feedback error" role="alert"><AlertCircle :size="17" /><span>{{ error }}</span></div>
      <footer class="dialog-actions">
        <button class="button secondary" type="button" :disabled="pending" @click="emit('close')">取消</button>
        <button class="button primary" type="submit" :disabled="!ready">{{ pending ? '正在创建…' : '创建知识库' }}</button>
      </footer>
    </form>
  </ElDialog>
</template>
