<script setup lang="ts">
import { computed, type Component } from 'vue'
import {
  Activity, BookOpen, Check, ChevronDown, CircleHelp, ClipboardCheck, ListFilter,
  ListTree, MessageSquareText, RotateCw, Search, ShieldCheck,
} from 'lucide-vue-next'
import type { ChatProgress, ChatStage } from '../api/chat'

const props = defineProps<{ steps: ChatProgress[] }>()
const lastStep = computed(() => props.steps.at(-1))
const stages = {
  accepted: { label: '接收问题', icon: MessageSquareText },
  plan: { label: '确定检索问题', icon: ListTree },
  retrieve: { label: '检索资料', icon: Search },
  rank: { label: '筛选与排序', icon: ListFilter },
  check: { label: '核对依据', icon: ClipboardCheck },
  generate: { label: '生成回答', icon: MessageSquareText },
  retry: { label: '重试', icon: RotateCw },
  verify: { label: '复核引用', icon: ShieldCheck },
  complete: { label: '完成', icon: Check },
  decline: { label: '结束处理', icon: CircleHelp },
} satisfies Record<ChatStage, { label: string; icon: Component }>

const seconds = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 })
function formatElapsed(ms: number) {
  return ms < 1000 ? `${Math.round(ms)} 毫秒` : `${seconds.format(ms / 1000)} 秒`
}
</script>

<template>
  <details v-if="lastStep" class="chat-trace">
    <summary>
      <span class="trace-heading"><Activity :size="15" aria-hidden="true" /> 处理过程</span>
      <span class="trace-latest">{{ stages[lastStep.stage].label }}</span>
      <span class="trace-time" :aria-label="'累计耗时 ' + formatElapsed(lastStep.elapsedMs)">{{ formatElapsed(lastStep.elapsedMs) }}</span>
      <ChevronDown class="trace-chevron" :size="15" aria-hidden="true" />
    </summary>

    <ol class="trace-steps" aria-label="处理步骤">
      <li v-for="(step, index) in steps" :key="index" class="trace-step">
        <span class="trace-step-icon"><component :is="stages[step.stage].icon" :size="14" aria-hidden="true" /></span>
        <div class="trace-step-content">
          <div class="trace-step-heading">
            <strong>{{ stages[step.stage].label }}</strong>
            <span class="trace-time" :aria-label="'累计耗时 ' + formatElapsed(step.elapsedMs)">+{{ formatElapsed(step.elapsedMs) }}</span>
          </div>
          <p v-if="step.message">{{ step.message }}</p>
          <div v-if="step.query" class="trace-query">
            <span>检索问题</span>
            <span>{{ step.query }}</span>
          </div>
          <ul v-if="step.hits?.length" class="trace-hits" :aria-label="step.stage === 'verify' ? '复核依据' : '命中章节'">
            <li v-for="(hit, hitIndex) in step.hits" :key="hitIndex">
              <BookOpen :size="13" aria-hidden="true" />
              <span><strong v-if="hit.baseName">{{ hit.baseName }}</strong>{{ hit.section }}</span>
            </li>
          </ul>
        </div>
      </li>
    </ol>
  </details>
</template>
