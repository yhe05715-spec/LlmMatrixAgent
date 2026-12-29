<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { KeyRound, Plus } from 'lucide-vue-next'
import { admin, errorMessage, type Application, type ApplicationCredential } from '../api/admin'

const props = defineProps<{ application: Application }>()
const items = ref<ApplicationCredential[]>([])
const busy = ref(false)
const error = ref('')
const secret = ref('')
const notice = ref('')
const label = ref('')
type Action = { kind: 'issue' } | { kind: 'rotate' | 'revoke'; item: ApplicationCredential }
const action = ref<Action>()
let disposed = false

async function refresh() {
  items.value = await admin.applicationCredentials(props.application.id)
}

async function load() {
  error.value = ''
  busy.value = true
  try {
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busy.value = false
  }
}

function open(next: Action) {
  label.value = ''
  error.value = ''
  notice.value = ''
  action.value = next
}

async function submit() {
  const choice = action.value
  if (!choice || busy.value) return
  busy.value = true
  error.value = ''
  try {
    const appId = props.application.id
    if (choice.kind === 'revoke') {
      await admin.revokeApplicationCredential(appId, choice.item.id)
      notice.value = '凭证已撤销。'
    } else {
      const issued = choice.kind === 'issue'
        ? await admin.issueApplicationCredential(appId, label.value)
        : await admin.rotateApplicationCredential(appId, choice.item.id)
      if (!disposed) secret.value = issued.secret
    }
    action.value = undefined
    await refresh()
  } catch (failure) {
    if (!disposed) error.value = errorMessage(failure)
  } finally {
    busy.value = false
  }
}

async function copySecret() {
  try {
    await navigator.clipboard.writeText(secret.value)
    if (!disposed) notice.value = '已复制。'
  } catch {
    notice.value = '请选中凭证文本后手动复制。'
  }
}

function closeSecret() {
  secret.value = ''
  notice.value = ''
}

onMounted(() => { void load() })
onUnmounted(() => { disposed = true; closeSecret() })
</script>

<template>
  <section class="panel" aria-label="应用凭证">
    <div class="panel-heading">
      <div class="panel-title"><KeyRound :size="18" /><h2>应用凭证</h2></div>
      <div class="app-header-actions">
        <button type="button" class="button secondary compact" :disabled="busy" @click="load">刷新凭证</button>
        <button type="button" class="button primary compact" :disabled="busy || !application.enabled"
          @click="open({ kind: 'issue' })"><Plus :size="15" /> 签发凭证</button>
      </div>
    </div>
    <div class="app-effective">
      <p class="muted-copy">仅在服务端使用。凭证用于识别应用，最终用户的权限由业务服务校验。</p>
      <p v-if="error && !action" class="feedback error" role="alert">{{ error }}</p>
      <p v-if="notice && !secret" role="status">{{ notice }}</p>
      <p v-if="!items.length && !busy && !error" class="muted-copy">暂无在这里签发的凭证。</p>
      <ul class="app-credential-list">
        <li v-for="item in items" :key="item.id">
          <div><strong>{{ item.label }}</strong><code>{{ item.id }}</code>
            <small>{{ item.revokedAt ? '已撤销 · ' + new Date(item.revokedAt).toLocaleString() : '签发于 ' + new Date(item.createdAt).toLocaleString() }}</small>
          </div>
          <div v-if="!item.revokedAt" class="app-header-actions">
            <button type="button" class="button secondary compact" :disabled="busy || !application.enabled" @click="open({ kind: 'rotate', item })">轮换</button>
            <button type="button" class="button secondary compact" :disabled="busy" @click="open({ kind: 'revoke', item })">撤销</button>
          </div>
        </li>
      </ul>
    </div>
  </section>

  <ElDialog v-if="action" :model-value="true"
    :title="action.kind === 'issue' ? '签发凭证' : action.kind === 'rotate' ? '轮换凭证' : '撤销凭证'"
    width="min(480px, calc(100% - 24px))" :close-on-click-modal="false"
    :close-on-press-escape="!busy" :show-close="!busy" @close="action = undefined">
    <form class="catalog-form" @submit.prevent="submit">
      <label v-if="action.kind === 'issue'">凭证名称 <input v-model="label" required maxlength="80" placeholder="例如 CRM 服务端"></label>
      <p v-else class="dialog-copy">{{ action.kind === 'rotate'
        ? '确认后旧凭证立即失效。请将新凭证更新到调用方的服务端配置。'
        : '确认后这把凭证将失效。' }}</p>
      <p v-if="error" class="feedback error" role="alert">{{ error }}</p>
      <footer class="dialog-actions">
        <button type="button" class="button secondary" :disabled="busy" @click="action = undefined">取消</button>
        <button type="submit" class="button primary" :disabled="busy">确认</button>
      </footer>
    </form>
  </ElDialog>

  <ElDialog v-if="secret" :model-value="true" title="复制新凭证" width="min(620px, calc(100% - 24px))"
    :close-on-click-modal="false" @close="closeSecret">
    <div class="catalog-form">
      <p class="dialog-copy">凭证只在这里显示一次，请保存到服务端的密钥配置中。</p>
      <label>新凭证明文 <input :value="secret" readonly autocomplete="off" spellcheck="false" @focus="($event.target as HTMLInputElement).select()"></label>
      <p v-if="notice" role="status">{{ notice }}</p>
      <footer class="dialog-actions">
        <button type="button" class="button secondary" @click="closeSecret">关闭</button>
        <button type="button" class="button primary" @click="copySecret">复制凭证</button>
      </footer>
    </div>
  </ElDialog>
</template>
