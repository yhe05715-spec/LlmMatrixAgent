<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { available, historyFor, type Conversation } from './history'
import { History, MessageSquare, Trash2, ArrowDownToLine, ArrowUp, ArrowUpRight, Plus, RotateCcw, Square, TriangleAlert, X } from 'lucide-vue-next'
import { askStream, harnessApi, ChatRequestError, ChatStreamError, type ChatAnswer, type ChatProgress, type HarnessDetail, type HarnessSession } from '../../api/chat'
import ChatAnswerCard from '../../components/ChatAnswerCard.vue'
import { embedMessages } from '../../routes'
import { agents, type AgentAlias } from './agents'

const props = withDefaults(defineProps<{ agent: AgentAlias, selected?: boolean, embedded?: boolean }>(), { selected: true })
const profile = computed(() => agents[props.agent])
const harness = props.agent === 'ma'
const workbench = !props.embedded
const insideFrame = props.embedded && window.parent !== window

function closeFrame() {
  if (insideFrame) window.parent.postMessage(embedMessages.close, location.origin)
}

function onFrameMessage(event: MessageEvent) {
  if (event.origin === location.origin && event.source === window.parent && event.data === embedMessages.focus) {
    composer.value?.focus()
  }
}

function onFrameEscape(event: KeyboardEvent) {
  if (event.key === 'Escape' && !historyDialog.value?.open) {
    event.preventDefault()
    closeFrame()
  }
}

const requestedTimeout = Number(import.meta.env.VITE_CHAT_TIMEOUT_MS)
const chatTimeout = Number.isInteger(requestedTimeout) && requestedTimeout >= 1 && requestedTimeout <= 2_147_483_647
  ? requestedTimeout
  : 65_000

interface Turn {
  id: number
  turnId?: string
  submitted?: { sessionId?: string; version: number }
  replay?: boolean
  question: string
  progress: ChatProgress[]
  partial: string
  answer?: ChatAnswer
  retryable?: boolean
  notice?: string
}

const draft = ref('')
const turns = ref<Turn[]>([])
const session = ref<string>()
const active = ref<AbortController>()
const scrollArea = ref<HTMLElement>()
const composer = ref<HTMLTextAreaElement>()
const nearBottom = ref(true)
const cooldownUntil = ref(0)
const now = ref(Date.now())
const retryIn = computed(() => Math.max(0, Math.ceil((cooldownUntil.value - now.value) / 1000)))
const canSend = computed(() => !!draft.value.trim() && !active.value && !loadingThread.value && !runId.value && !legacy.value && !retryIn.value)
let sequence = 0
let clock: ReturnType<typeof setInterval>

const history = historyFor(props.agent)
const historyDialog = ref<HTMLDialogElement>()
const records = ref<Conversation[]>([])
const storageNotice = ref(available() || harness ? '' : '本地历史不可用，本页新消息不会保存。')
const threadId = ref('')
let updated: number | undefined
const serverRecords = ref<HarnessSession[]>([])
const historyNotice = ref('')
const loadingHistory = ref(false)
const loadingThread = ref(false)
const legacy = ref(false)
const runId = ref<string>()
const recovering = ref(false)
const stopping = ref(false)
const stoppingCompleted = ref<string>()
const harnessNotice = ref('')
const deleting = ref<string>()
const recent = computed(() => harness
  ? serverRecords.value.slice(0, 5).map(record => ({
    id: record.sessionId, title: record.title, current: record.sessionId === session.value,
  }))
  : records.value.slice(0, 5).map(record => ({
    id: record.id, title: record.turns[0]?.question || '未命名会话', current: record.id === threadId.value,
  })))

function openRecent(id: string) {
  if (harness) {
    void openServerThread(id)
  } else {
    const record = records.value.find(item => item.id === id)
    if (record) switchThread(record)
  }
}

let version = 0
let view = 0
let listRequest = 0
let initialized = false
let changes: BroadcastChannel | undefined
const pendingKey = 'matrix.harness.ma.pending'
const selectedKey = 'matrix.harness.ma.selected'
function rememberSelection(id: string) {
  try { sessionStorage.setItem(selectedKey, id) } catch { /* fall back to most recent */ }
}
function selection() {
  try { return sessionStorage.getItem(selectedKey) } catch { return null }
}

function pendingRun(id?: string) {
  try {
    if (id) sessionStorage.setItem(pendingKey, id)
    else sessionStorage.removeItem(pendingKey)
  } catch { /* Current-tab recovery also works without browser storage. */ }
}

function rememberedRun() {
  try { return sessionStorage.getItem(pendingKey) || undefined }
  catch { return undefined }
}

function readHistory(action: () => void) {
  try { action() }
  catch { storageNotice.value = '历史未同步，请检查存储空间或其他标签页的更改。' }
}

function loadThread(item: Conversation) {
  threadId.value = item.id
  updated = item.updated
  if (harness) {
    legacy.value = true
    turns.value = item.turns.map(({ question }) => ({
      id: ++sequence, question, partial: '', progress: [], notice: '旧回答已隐藏',
      answer: { answer: '当前无法核验这条旧回答的文档权限和版本。', status: 'INSUFFICIENT_EVIDENCE', requestId: '', citations: [] },
    }))
  } else {
    session.value = item.session
    turns.value = item.turns.map(turn => ({ ...turn, id: ++sequence, partial: '' }))
  }
  nearBottom.value = true
  nextTick(() => scrollToEnd('instant'))
}

function showHistory() {
  records.value = []
  readHistory(() => { records.value = history.list() })
  historyDialog.value?.showModal()
  if (harness) void refreshHistory()
}

function switchThread(item: Conversation) {
  if (!harness && active.value) return
  readHistory(() => {
    const fresh = history.list().find(record => record.id === item.id)
    if (!fresh) { records.value = history.list(); return }
    if (harness) resetHarnessView()
    else history.select(item.id)
    loadThread(fresh)
    draft.value = ''
    historyDialog.value?.close()
  })
}

function deleteThread(id: string) {
  if (!window.confirm('确定删除这段本地对话？删除后无法恢复。')) return
  readHistory(() => {
    history.remove(id)
    if (id === threadId.value) newChat()
    records.value = history.list()
  })
}

function persist() {
  if (harness || !available()) return
  readHistory(() => {
    const completed = turns.value.flatMap(t => t.answer && !t.notice &&
      t.answer.status !== 'TEMPORARILY_UNAVAILABLE' && t.answer.status !== 'RESTRICTED'
      ? [{ question: t.question, answer: t.answer, progress: t.progress }] : [])
    if (!completed.length) return
    threadId.value ||= crypto.randomUUID()
    const stamp = Date.now()
    history.save({ id: threadId.value, updated: stamp, session: session.value, turns: completed }, updated)
    updated = stamp
    if (workbench) records.value = history.list()
    storageNotice.value = ''
  })
}

onMounted(() => {
  if (harness) {
    readHistory(() => { records.value = history.list() })
    if (typeof BroadcastChannel !== 'undefined') {
      changes = new BroadcastChannel('matrix-harness-ma')
      changes.onmessage = ({ data }) => {
        if (data === session.value) {
          resetHarnessView()
          harnessNotice.value = '当前会话已删除。'
        }
        if ((workbench && props.selected) || historyDialog.value?.open) void refreshHistory()
      }
    }
    if (props.selected) void restoreHarness()
  } else readHistory(() => {
    const restored = history.restore()
    if (restored) loadThread(restored)
    if (workbench) records.value = history.list()
  })
  clock = setInterval(() => { now.value = Date.now() }, 1000)
  if (insideFrame) {
    window.addEventListener('message', onFrameMessage)
    window.addEventListener('keydown', onFrameEscape)
  }
})
onUnmounted(() => {
  clearInterval(clock)
  ++view
  changes?.close()
  if (insideFrame) {
    window.removeEventListener('message', onFrameMessage)
    window.removeEventListener('keydown', onFrameEscape)
  }
  active.value?.abort()
})

watch(() => props.selected, selected => {
  if (selected) nextTick(() => scrollToEnd('instant'))
  if (harness) {
    if (selected && !initialized) void restoreHarness()
    else if (selected && workbench) void refreshHistory()
  } else if (selected && workbench) readHistory(() => { records.value = history.list() })
  else if (!selected) stopReply('切换客服时已停止等待。返回后可重新发送。')
})

function stopReply(message: string, focus = false) {
  if (!active.value) return
  active.value.abort()
  active.value = undefined
  const last = turns.value.at(-1)
  if (last && !last.answer) {
    last.partial = ''
    last.answer = { answer: message, requestId: '', status: 'TEMPORARILY_UNAVAILABLE', citations: [] }
    last.notice = '已停止等待'
    last.retryable = true
  }
  if (focus) nextTick(() => composer.value?.focus())
}

function scrollToEnd(behavior: ScrollBehavior = 'smooth') {
  const panel = scrollArea.value
  panel?.scrollTo({ top: panel.scrollHeight, behavior })
}

function checkScroll() {
  const panel = scrollArea.value
  nearBottom.value = !panel || panel.scrollHeight - panel.scrollTop - panel.clientHeight < 120
}

function newChat() {
  if (harness) {
    rememberSelection('')
    resetHarnessView()
    nextTick(() => composer.value?.focus())
    return
  }
  threadId.value = ''
  updated = undefined
  readHistory(() => history.select(''))
  active.value?.abort()
  active.value = undefined
  session.value = undefined
  turns.value = []
  draft.value = ''
  nearBottom.value = true
  nextTick(() => composer.value?.focus())
}

function resetHarnessView() {
  ++view
  active.value?.abort()
  active.value = undefined
  runId.value = undefined
  pendingRun()
  loadingThread.value = false
  recovering.value = false
  stopping.value = false
  stoppingCompleted.value = undefined
  legacy.value = false
  session.value = undefined
  threadId.value = ''
  version = 0
  turns.value = []
  draft.value = ''
  harnessNotice.value = ''
  nearBottom.value = true
}

function applyDetail(detail: HarnessDetail) {
  rememberSelection(detail.sessionId)
  session.value = detail.sessionId
  version = detail.version
  turns.value = detail.turns.map(turn => ({ ...turn, id: ++sequence, partial: '' }))
  if (nearBottom.value) nextTick(() => scrollToEnd('instant'))
}

async function refreshHistory() {
  const request = ++listRequest
  loadingHistory.value = true
  historyNotice.value = ''
  try {
    const response = await harnessApi.list()
    if (request === listRequest) serverRecords.value = response.items
    return response.items
  } catch {
    if (request === listRequest) {
      serverRecords.value = []
      historyNotice.value = '暂时无法读取服务端历史，请稍后重新打开。'
    }
    return undefined
  } finally {
    if (request === listRequest) loadingHistory.value = false
  }
}

async function restoreHarness() {
  initialized = true
  const current = view
  loadingThread.value = true
  try {
    const pending = rememberedRun()
    if (pending) {
      const restored = await followRun(pending)
      if (view !== current || restored) return
    }
    const items = workbench ? await refreshHistory() : (await harnessApi.list()).items
    if (view !== current) return
    if (!items) {
      harnessNotice.value = '暂时无法恢复最近的会话。'
      return
    }
    const selected = selection()
    if (selected === '') return
    const recent = items.find(item => item.sessionId === selected) ?? items[0]
    if (recent) await openServerThread(recent.sessionId)
  } catch {
    if (view === current) harnessNotice.value = '暂时无法恢复最近的会话。'
  } finally {
    if (view === current) loadingThread.value = false
  }
}

async function openServerThread(id: string) {
  resetHarnessView()
  const current = view
  loadingThread.value = true
  historyDialog.value?.close()
  try {
    const detail = await harnessApi.detail(id)
    if (view !== current) return
    applyDetail(detail)
    if (detail.activeTurnId) void followRun(detail.activeTurnId)
  } catch {
    if (view === current) harnessNotice.value = '暂时无法打开这段会话。会话可能已删除或到期。'
  } finally {
    if (view === current) loadingThread.value = false
  }
}

async function deleteServerThread(id: string) {
  if (deleting.value || !window.confirm('确定从服务端删除这段会话？删除后无法恢复，正在处理的回复也会终止。')) return
  deleting.value = id
  try {
    await harnessApi.remove(id)
    if (session.value === id) resetHarnessView()
    changes?.postMessage(id)
    await refreshHistory()
  } catch {
    historyNotice.value = '暂时无法删除这段会话，请稍后重试。'
  } finally {
    deleting.value = undefined
  }
}

function finishRun(controller: AbortController) {
  if (active.value !== controller) return
  runId.value = undefined
  pendingRun()
  if (workbench && props.selected) void refreshHistory()
}

async function recoverRun(id: string, controller: AbortController, turn?: Turn, conflict = false) {
  const isCurrent = () => active.value === controller && runId.value === id
  recovering.value = true
  harnessNotice.value = '正在查找这条消息的处理结果…'
  if (turn) turn.partial = ''
  let errors = 0
  while (isCurrent()) {
    try {
      const run = await harnessApi.status(id, controller.signal)
      if (!isCurrent()) return false
      if (run.state === 'RUNNING') {
        session.value = run.sessionId
        errors = 0
        harnessNotice.value = '服务端仍在处理，完成后会显示回复。'
      } else {
        const detail = await harnessApi.detail(run.sessionId, controller.signal)
        if (!isCurrent()) return false
        applyDetail(detail)
        finishRun(controller)
        if (run.state === 'COMPLETED') {
          harnessNotice.value = detail.turns.some(saved => saved.turnId === id)
            ? stoppingCompleted.value === id ? '停止前回复已生成。' : ''
            : '这次执行已完成，回复未留存在当前会话中。'
        } else {
          const message = { CANCELLED: '已停止生成。', FAILED: '这次回复生成失败，重新发送可能再次消耗模型额度。', INTERRUPTED: '这次回复已中断，重新发送可能再次消耗模型额度。' }[run.state]
          if (turn) turns.value.push({ ...turn, partial: '', progress: [], retryable: true, notice: message,
            answer: { answer: message + '你可以重新发送。', status: 'TEMPORARILY_UNAVAILABLE', requestId: '', citations: [] } })
          harnessNotice.value = turn ? '' : message
        }
        return true
      }
    } catch (error) {
      if (!isCurrent()) return false
      if (error instanceof ChatRequestError && error.status === 404 && (conflict || errors >= 2)) {
        const sessionId = session.value
        let detail: HarnessDetail | undefined
        if (sessionId) {
          try { detail = await harnessApi.detail(sessionId, controller.signal) }
          catch (detailError) {
            if (!(detailError instanceof ChatRequestError && detailError.status === 404)) {
              harnessNotice.value = '暂时无法确认回复状态，请再次查询。'
              return true
            }
          }
        }
        if (!isCurrent()) return false
        finishRun(controller)
        if (detail) applyDetail(detail)
        else if (sessionId) {
          session.value = undefined
          version = 0
          turns.value = []
        }
        if (turn) {
          turns.value = turns.value.filter(item => item.id !== turn.id)
          if (!conflict && turn.submitted?.sessionId === detail?.sessionId
            && turn.submitted?.version === (detail?.version ?? 0) && !detail?.activeTurnId) {
            turns.value.push({ ...turn, partial: '', progress: [], retryable: true, replay: true, notice: '执行状态未确认',
              answer: { answer: '尚未找到这次执行。重新发送时会继续使用原发送标识。', status: 'TEMPORARILY_UNAVAILABLE', requestId: '', citations: [] } })
            harnessNotice.value = ''
            return true
          }
          if (!draft.value.trim()) draft.value = turn.question
        }
        harnessNotice.value = conflict ? '会话状态已变化。请确认最新内容后再发送。' : '未找到这次执行的记录。你可以重新发送。'
        if (detail?.activeTurnId && detail.activeTurnId !== id) void followRun(detail.activeTurnId)
        return !!sessionId || !!turn
      }
      if (++errors >= 5) {
        harnessNotice.value = '暂时无法确认回复状态，请再次查询。'
        return true
      }
    }
    await new Promise(resolve => setTimeout(resolve, 1000))
  }
  return false
}

async function followRun(id: string, turn?: Turn) {
  active.value?.abort()
  const controller = new AbortController()
  active.value = controller
  runId.value = id
  pendingRun(id)
  try { return await recoverRun(id, controller, turn) }
  finally {
    if (active.value === controller) {
      active.value = undefined
      recovering.value = false
    }
  }
}

async function stopHarness() {
  const id = runId.value
  if (!id || stopping.value) return
  const current = view
  const turn = turns.value.find(item => item.turnId === id && !item.answer)
  stopping.value = true
  try {
    const run = await harnessApi.cancel(id)
    if (current !== view) return
    if (runId.value === id) {
      if (run.state === 'COMPLETED') stoppingCompleted.value = id
      if (run.state !== 'RUNNING') void followRun(id, turn)
      if (run.state === 'COMPLETED') harnessNotice.value = '停止前回复已生成，正在取回结果。'
      else if (run.state === 'RUNNING') harnessNotice.value = '服务端仍在处理，请再次尝试停止。'
    } else if (!runId.value && run.state === 'COMPLETED') {
      harnessNotice.value = '停止前回复已生成。'
    }
  } catch {
    if (current === view && runId.value === id) harnessNotice.value = '未能确认停止，请再次尝试。'
  } finally {
    if (current === view) stopping.value = false
  }
}

function requestFailure(error: unknown): Pick<Turn, 'answer' | 'retryable' | 'notice'> {
  let text = '暂时无法连接客服服务，请稍后重新发送。'
  let notice: string | undefined
  let retryable = true
  const requestId = error instanceof ChatRequestError || error instanceof ChatStreamError ? error.requestId : undefined

  if (error instanceof ChatStreamError) {
    text = error.message
    notice = '回复中断'
  } else if (error instanceof Error && error.name === 'TimeoutError') {
    text = '等待回复超时，请重新发送。'
    notice = '等待超时'
  } else if (error instanceof ChatRequestError) {
    if (error.status === 404 && session.value) {
      session.value = undefined
      persist()
      text = '当前会话已失效。你可以重新发送这条消息，客服将从这条问题开始。'
      notice = '会话已失效'
    } else if (error.status === 429) {
      const delay = error.retryAfter
      if (delay !== undefined) {
        now.value = Date.now()
        cooldownUntil.value = now.value + delay * 1000
      }
      text = delay ? '请求过于频繁，请等待 ' + delay + ' 秒后重试。' : '请求过于频繁，请稍后重试。'
      notice = '请求过于频繁'
    } else if ([400, 403, 413, 415].includes(error.status)) {
      text = error.message
      notice = error.status === 403 ? '请求受限' : '请求未受理'
      retryable = false
    }
  }
  return {
    answer: { answer: text, requestId: requestId ?? '', status: 'TEMPORARILY_UNAVAILABLE', citations: [] },
    retryable,
    notice,
  }
}

async function send(question = draft.value, retry?: Turn) {
  const text = question.trim()
  if (!text || text.length > 2000 || active.value || retryIn.value || loadingThread.value || runId.value || legacy.value) return
  const controller = new AbortController()
  active.value = controller
  if (!retry) {
    draft.value = ''
    turns.value.push({ id: ++sequence, question: text, progress: [], partial: '' })
  }
  const last = turns.value.find(turn => turn.id === (retry?.id ?? sequence))
  if (!last) {
    active.value = undefined
    return
  }
  last.answer = undefined
  last.progress = []
  last.partial = ''
  last.retryable = false
  last.notice = undefined
  const replay = retry?.replay ? retry : undefined
  const id = harness ? replay?.turnId ?? crypto.randomUUID() : undefined
  const submitted = replay?.submitted ?? { sessionId: session.value, version }
  if (id) {
    last.turnId = id
    last.replay = false
    last.submitted = submitted
    runId.value = id
    pendingRun(id)
    harnessNotice.value = ''
  }
  await nextTick()
  if (active.value !== controller) return
  scrollToEnd()
  const followStream = () => {
    if (nearBottom.value) nextTick(() => {
      if (active.value === controller && nearBottom.value) scrollToEnd('instant')
    })
  }
  try {
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(chatTimeout)])
    const response = await askStream(text, submitted.sessionId, signal, {
      onProgress(progress) {
        if (active.value !== controller) return
        last.progress.push(progress)
        followStream()
      },
      onDelta(delta) {
        if (active.value !== controller) return
        last.partial += delta
        followStream()
      },
    }, props.agent, id ? { turnId: id, version: submitted.version } : undefined)
    if (active.value !== controller) return
    if (id) {
      if (response.status !== 'RESTRICTED') {
        if (response.turnId !== id || !response.sessionId || typeof response.version !== 'number') {
          await recoverRun(id, controller, last)
          return
        }
        session.value = response.sessionId
        rememberSelection(response.sessionId)
        version = response.version
      }
      finishRun(controller)
    } else if (response.sessionId) session.value = response.sessionId
    last.answer = response
    last.retryable = response.status === 'TEMPORARILY_UNAVAILABLE'
    if (!last.retryable && response.status !== 'RESTRICTED') persist()
  } catch (error) {
    if (active.value === controller) {
      if (id && (!(error instanceof ChatRequestError) || [404, 409].includes(error.status) || error.status >= 500)) {
        await recoverRun(id, controller, last, error instanceof ChatRequestError && error.status === 409)
      } else {
        finishRun(controller)
        Object.assign(last, requestFailure(error))
      }
    }
  } finally {
    if (active.value === controller) {
      const follow = nearBottom.value
      last.partial = ''
      active.value = undefined
      recovering.value = false
      await nextTick()
      if (follow) scrollToEnd()
    }
  }
}

function onEnter(event: KeyboardEvent) {
  if (event.isComposing || event.shiftKey) return
  event.preventDefault()
  void send()
}
</script>

<template>
  <main class="main-chat" :class="{ 'embedded-chat': embedded, 'ma-chat': agent === 'ma' }">
    <Teleport v-if="workbench && selected" defer to="#workbench-new-chat">
      <button type="button" class="workbench-new" @click="newChat"><Plus :size="17" /> 新会话</button>
    </Teleport>
    <Teleport v-if="workbench && selected" defer to="#workbench-recent">
      <nav class="workbench-recent" aria-label="最近会话">
        <div class="recent-heading"><span>最近会话</span>
          <button type="button" :disabled="!harness && !!active" @click="showHistory">全部</button>
        </div>
        <button v-for="record in recent" :key="record.id" class="recent-thread" type="button"
          :aria-current="record.current ? 'true' : undefined" :title="record.title"
          :disabled="!harness && !!active" @click="openRecent(record.id)">
          <MessageSquare :size="15" /><span>{{ record.title }}</span>
        </button>
        <p v-if="!recent.length" class="recent-empty">{{ loadingHistory ? '正在读取…' : historyNotice || '暂无最近会话' }}</p>
      </nav>
    </Teleport>
    <header class="chat-top">
      <div class="chat-title">
        <span class="top-icon"><component :is="profile.icon" :size="18" /></span>
        <h1>{{ profile.name }}</h1>
      </div>
      <div class="chat-top-actions">
        <span v-if="!embedded" class="public-scope"><span></span> 公开文档问答</span>
        <button type="button" class="panel-action history-button" aria-label="历史会话" title="历史会话"
          :disabled="!harness && !!active" @click="showHistory"><History :size="17" /><span>历史会话</span></button>
        <button type="button" class="panel-action top-new-chat" @click="newChat">
          <component :is="embedded ? RotateCcw : Plus" :size="17" /> {{ embedded ? '重置对话' : '新会话' }}
        </button>
        <button v-if="insideFrame" type="button" class="panel-action icon-only" aria-label="收起客服" @click="closeFrame">
          <X :size="19" />
        </button>
      </div>
    </header>
    <dialog ref="historyDialog" class="history-dialog" aria-label="历史会话">
      <header><strong>历史会话</strong>
        <button type="button" class="panel-action icon-only" aria-label="关闭历史" @click="historyDialog?.close()"><X :size="18" /></button>
      </header>
      <p v-if="harness">MA 会话保存在服务端。最近 30 天最多 20 段，每段保留最近 50 轮。可以在这里删除。</p>
      <p v-else>{{ profile.name }} · 仅保存在此浏览器。最近 30 天最多 20 段，每段保留最近 50 轮。历史内容可能已过期。</p>
      <p v-if="historyNotice" role="alert">{{ historyNotice }}</p>
      <p v-else-if="loadingHistory" role="status">正在读取会话…</p>
      <div v-for="record in serverRecords" :key="record.sessionId" class="history-item" :class="{ current: record.sessionId === session }">
        <button type="button" class="history-open" :disabled="deleting === record.sessionId" @click="openServerThread(record.sessionId)">
          <strong>{{ record.title }}</strong>
          <small>{{ record.sessionId === session ? '当前 · ' : '' }}{{ record.activeTurnId ? '处理中 · ' : '' }}{{ record.count }} 轮 · {{ new Date(record.updated).toLocaleString() }}</small>
        </button>
        <button type="button" class="panel-action icon-only" aria-label="删除服务端会话" :disabled="!!deleting"
          @click="deleteServerThread(record.sessionId)"><Trash2 :size="16" /></button>
      </div>
      <p v-if="storageNotice" role="alert">{{ storageNotice }}</p>
      <p v-else-if="!records.length && !serverRecords.length && !loadingHistory && !historyNotice" class="history-empty">暂无历史会话</p>
      <p v-if="harness && records.length">本地旧记录 · 仅可查看问题或删除，30 天后清理。</p>
      <div v-for="record in records" :key="record.id" class="history-item" :class="{ current: record.id === threadId }">
        <button type="button" class="history-open" @click="switchThread(record)">
          <strong>{{ record.turns[0]?.question }}</strong>
          <small>{{ record.id === threadId ? '当前 · ' : '' }}{{ record.turns.length }} 轮 · {{ new Date(record.updated).toLocaleString() }}</small>
        </button>
        <button type="button" class="panel-action icon-only" aria-label="删除会话" @click="deleteThread(record.id)"><Trash2 :size="16" /></button>
      </div>
    </dialog>
    <div ref="scrollArea" class="message-scroll" @scroll.passive="checkScroll">
      <p v-if="loadingThread || (recovering && !turns.length)" class="history-empty" role="status">{{ harnessNotice || '正在恢复会话…' }}</p>
      <section v-else-if="turns.length === 0" class="welcome" aria-label="开始提问">
        <div class="welcome-emblem" aria-hidden="true">
          <template v-if="embedded"><i></i><i></i><i></i></template>
          <span class="emblem-center"><component :is="profile.icon" :size="32" /></span>
        </div>
        <h2>你好，我是{{ profile.name }}</h2>
        <p>{{ profile.description }}</p>
        <div class="suggestion-intro">你可以这样问</div>
        <div class="suggestions">
          <button v-for="suggestion in profile.suggestions" :key="suggestion.label" type="button"
            class="suggestion" :disabled="!!retryIn || (harness && (!!active || !!runId))" @click="send(suggestion.question)">
            <span class="suggestion-top"><span class="suggestion-icon"><component :is="suggestion.icon" :size="19" /></span><ArrowUpRight :size="16" /></span>
            <strong>{{ suggestion.label }}</strong>
            <span>{{ suggestion.question }}</span>
          </button>
        </div>
      </section>

      <div v-else class="thread" role="log" aria-label="会话消息" aria-live="polite">
        <div v-for="(turn, index) in turns" :key="turn.id" class="turn">
          <div class="question" :class="{ 'opening-question': workbench && index === 0 }" aria-label="你的问题">{{ turn.question }}</div>
          <ChatAnswerCard :answer="turn.answer" :progress="turn.progress" :partial="turn.partial"
            :notice="turn.notice" :name="profile.name" :icon="profile.icon"
            :can-retry="turn.retryable && index === turns.length - 1"
            :retry-disabled="!!active || !!retryIn || !!runId" @retry="send(turn.question, turn)" />
        </div>
      </div>
    </div>

    <footer class="composer-zone">
      <div class="composer-inner">
        <button v-if="!nearBottom && turns.length" class="jump-end" type="button" @click="scrollToEnd()">
          <ArrowDownToLine :size="15" /> 最新消息
        </button>
        <p v-if="legacy" class="privacy-note" role="status">这段旧记录仅供查看。选择新会话后可以继续提问。</p>
        <p v-else-if="harnessNotice && !(recovering && !turns.length)" class="privacy-note" role="status">{{ harnessNotice }}</p>
        <button v-if="runId && !active" type="button" class="panel-action" @click="followRun(runId, turns.find(turn => turn.turnId === runId && !turn.answer))">
          查询回复状态
        </button>
        <form v-if="!legacy" class="composer" @submit.prevent="send()">
          <textarea ref="composer" v-model="draft" :disabled="loadingThread" :maxlength="2000" rows="2" aria-label="你的问题"
            :placeholder="loadingThread ? '正在恢复会话…' : `输入关于${profile.product}的问题…`" @keydown.enter="onEnter"></textarea>
          <div class="composer-tools">
            <span v-if="retryIn" class="cooldown" aria-live="polite">{{ retryIn }} 秒后可重试</span>
            <span v-else>Enter 发送 · Shift + Enter 换行</span>
            <span v-if="draft.length" class="character-count">{{ draft.length }} / 2000</span>
            <button v-if="active || runId" class="send stop-reply" type="button" aria-label="停止回复" :disabled="stopping"
              title="停止回复" @click="harness ? stopHarness() : stopReply('已停止接收回复。你可以重新发送这条问题。', true)">
              <Square :size="15" fill="currentColor" aria-hidden="true" />
            </button>
            <button v-else class="send" type="submit" :disabled="!canSend" aria-label="发送">
              <ArrowUp :size="20" :stroke-width="2.5" />
            </button>
          </div>
        </form>
        <p class="privacy-note"><TriangleAlert :size="14" /> {{ harness ? '服务端保留 30 天，超过 20 段或每段 50 轮会移除最早记录。可删除，请勿输入敏感信息。' : (storageNotice || '历史保存在本浏览器，请勿输入敏感信息。') }}</p>
      </div>
    </footer>
  </main>
</template>
