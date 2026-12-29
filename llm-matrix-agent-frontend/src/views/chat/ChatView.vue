<script setup lang="ts">
import { selectedAgent, selectAgent } from './history'
import { ref, watch } from 'vue'
import { ArrowUpRight, BookOpen, Layers3, Monitor } from 'lucide-vue-next'
import { demoPath } from '../../routes'
import { agents, type AgentAlias } from './agents'
import GeneralPanel from './GeneralPanel.vue'
import { Sparkles } from 'lucide-vue-next'
import ChatPanel from './ChatPanel.vue'

const current = ref<AgentAlias | 'general'>(location.hash === '#/general' ? 'general' : selectedAgent())
watch(current, value => {
  if (value !== 'general') selectAgent(value)
  history.replaceState(null, '', location.pathname + (value === 'general' ? '#/general' : ''))
})
</script>

<template>
  <div class="chat-shell monochrome-workbench">
    <aside class="chat-sidebar" aria-label="客服导航">
      <div class="brand">
        <span class="brand-mark"><Layers3 :size="21" /></span>
        <div><strong>LLM Matrix</strong><small>客服工作台</small></div>
      </div>

      <div id="workbench-new-chat" class="desktop-conversation-tools"></div>

      <nav class="side-session" aria-label="切换客服">
        <span class="side-label">智能助手</span>
        <button class="side-agent" :aria-pressed="current==='general'" @click="current='general'"><Sparkles :size="17"/>通用助手</button>
        <button v-for="(agent, alias) in agents" :key="alias" type="button" class="side-agent"
          :aria-pressed="current === alias" @click="current = alias">
          <component :is="agent.icon" :size="17" /> <span>{{ agent.name }}</span>
        </button>
      </nav>

      <div id="workbench-recent" class="desktop-conversation-tools"></div>

      <div class="side-foot">
        <a v-if="current !== 'general'" :href="agents[current].docsUrl" target="_blank" rel="noopener noreferrer">
          <BookOpen :size="16" /> {{ agents[current].product }} 文档 <ArrowUpRight class="out-arrow" :size="15" />
        </a>
        <a :href="demoPath" aria-label="MA 模拟官网">
          <Monitor :size="16" /> <span>MA 模拟官网</span> <ArrowUpRight class="out-arrow" :size="15" />
        </a>
      </div>
    </aside>
    <div class="workbench-content">
      <GeneralPanel v-if="current==='general'" />
      <ChatPanel v-for="(_, alias) in agents" v-show="current === alias" :key="alias"
        :agent="alias" :selected="current === alias" />
    </div>
  </div>
</template>
