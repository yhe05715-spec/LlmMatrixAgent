<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { ArrowDown, ArrowLeft, ArrowUpRight, GitBranch, Layers3, MessageCircle, Radio, X, Zap } from 'lucide-vue-next'
import { demoPath, embedMessages, embedPath } from '../../routes'
import { agents } from '../chat/agents'

const open = ref(false)
const started = ref(false)
const launcher = ref<HTMLButtonElement>()
const frame = ref<HTMLIFrameElement>()
let opener: HTMLButtonElement | undefined

const features = [
  { name: '自动化旅程', text: '以触发条件为起点，设置旅程节点和触达顺序。', icon: GitBranch },
  { name: '用户与事件', text: '定义用户行为，按属性和事件选择进入旅程的受众。', icon: Zap },
  { name: '消息渠道', text: '查看触达渠道及发送前的配置要求。', icon: Radio },
]

function focusChat() {
  if (!open.value) return
  frame.value?.focus()
  frame.value?.contentWindow?.postMessage(embedMessages.focus, location.origin)
}

async function openChat(event: MouseEvent) {
  if (open.value) {
    focusChat()
    return
  }
  if (event.currentTarget instanceof HTMLButtonElement) opener = event.currentTarget
  started.value = true
  open.value = true
  await nextTick()
  focusChat()
}

async function closeChat(returnFocus = opener ?? launcher.value) {
  if (!open.value) return
  open.value = false
  await nextTick()
  returnFocus?.focus()
}

function onFrameMessage(event: MessageEvent) {
  if (event.origin !== location.origin || event.source !== frame.value?.contentWindow) return
  if (event.data === embedMessages.close) void closeChat()
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) {
    event.preventDefault()
    void closeChat()
  }
}

onMounted(() => {
  window.addEventListener('message', onFrameMessage)
  window.addEventListener('keydown', onKeydown)
})
onUnmounted(() => {
  window.removeEventListener('message', onFrameMessage)
  window.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <div class="demo-site">
    <header class="demo-header">
      <a class="demo-brand" :href="demoPath"><span><Layers3 :size="20" /></span> EngageLab MA</a>
      <nav aria-label="网站导航">
        <a :href="agents.ma.docsUrl" target="_blank" rel="noopener noreferrer">产品文档 <ArrowUpRight :size="15" /></a>
        <a href="/"><ArrowLeft :size="15" /> 客服工作台</a>
      </nav>
    </header>

    <main class="demo-main">
      <section class="demo-hero">
        <div class="demo-hero-copy">
          <p class="demo-eyebrow">EngageLab MA 模拟官网</p>
          <h1>营销自动化</h1>
          <p>从用户事件触发旅程，通过适合的渠道发送消息。打开客服，查找旅程、数据和渠道配置的公开文档。</p>
          <button class="demo-primary" type="button" @click="openChat"><MessageCircle :size="19" /> 咨询 MA 客服</button>
        </div>
        <div class="journey-preview" aria-label="旅程配置示例">
          <h2>新用户欢迎旅程</h2>
          <ol>
            <li><span class="journey-icon"><Zap :size="20" /></span><div><small>触发事件</small><strong>用户完成注册</strong></div></li>
            <li class="journey-arrow" aria-hidden="true"><ArrowDown :size="16" /></li>
            <li><span class="journey-icon"><GitBranch :size="20" /></span><div><small>受众条件</small><strong>允许接收营销消息</strong></div></li>
            <li class="journey-arrow" aria-hidden="true"><ArrowDown :size="16" /></li>
            <li><span class="journey-icon"><Radio :size="20" /></span><div><small>触达动作</small><strong>发送欢迎消息</strong></div></li>
          </ol>
        </div>
      </section>

      <section class="demo-features" aria-label="产品功能">
        <article v-for="feature in features" :key="feature.name">
          <span><component :is="feature.icon" :size="22" /></span>
          <h2>{{ feature.name }}</h2>
          <p>{{ feature.text }}</p>
        </article>
      </section>
    </main>

    <section v-if="started" v-show="open" id="web-support" class="support-widget" aria-label="EngageLab MA 在线客服">
      <iframe ref="frame" :src="embedPath" title="EngageLab MA 聊天面板" @load="focusChat"></iframe>
    </section>
    <button ref="launcher" class="support-launcher" type="button" :aria-expanded="open"
      :aria-controls="started ? 'web-support' : undefined" @click="open ? closeChat(launcher) : openChat($event)">
      <X v-if="open" :size="23" /><MessageCircle v-else :size="23" />
      <span>{{ open ? '收起客服' : 'MA 在线客服' }}</span>
    </button>
  </div>
</template>
