<script setup lang="ts">
import ChatView from './views/chat/ChatView.vue'
import ChatPanel from './views/chat/ChatPanel.vue'
import DemoSite from './views/site/DemoSite.vue'
import { demoPath, embedPath, isPage } from './routes'

const embedded = isPage(location.pathname, embedPath)
const demo = isPage(location.pathname, demoPath)
document.title = embedded
  ? 'EngageLab MA 客服 · LLM Matrix'
  : demo ? 'EngageLab MA · 模拟官网' : '客服工作台 · LLM Matrix'
</script>

<template>
  <ChatPanel v-if="embedded" agent="ma" embedded />
  <DemoSite v-else-if="demo" />
  <ChatView v-else />
</template>
