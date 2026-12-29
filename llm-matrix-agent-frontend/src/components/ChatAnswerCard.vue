<script setup lang="ts">
import { computed, h, useId, type Component } from 'vue'
import { renderAnswer } from './answerMarkdown'
import { ArrowUpRight, BookOpen, CircleHelp, FileText, Info, LoaderCircle, RefreshCw, ShieldAlert, TriangleAlert } from 'lucide-vue-next'
import { safeCitationUrl, type AnswerStatus, type ChatAnswer, type ChatProgress } from '../api/chat'
import ChatProgressTimeline from './ChatProgressTimeline.vue'

const props = defineProps<{
  answer?: ChatAnswer
  progress?: ChatProgress[]
  partial?: string
  name: string
  icon: Component
  canRetry?: boolean
  retryDisabled?: boolean
  notice?: string
}>()
defineEmits<{ retry: [] }>()

const statuses = {
  ANSWERED: { label: '已回答', icon: BookOpen, tone: 'success' },
  CLARIFICATION_REQUIRED: { label: '需要补充信息', icon: CircleHelp, tone: 'info' },
  INSUFFICIENT_EVIDENCE: { label: '暂无文档依据', icon: Info, tone: 'info' },
  RESTRICTED: { label: '内容受限', icon: ShieldAlert, tone: 'warning' },
  TEMPORARILY_UNAVAILABLE: { label: '服务暂不可用', icon: TriangleAlert, tone: 'warning' },
} satisfies Record<AnswerStatus, object>
const badge = computed(() => props.answer ? statuses[props.answer.status] ?? statuses.TEMPORARILY_UNAVAILABLE : undefined)
const citationPrefix = useId() + '-source-'
const citations = computed(() => {
  const answer = props.answer
  if (!answer || (answer.status !== 'ANSWERED' && answer.status !== 'TEMPORARILY_UNAVAILABLE')) return []
  return answer.citations.flatMap((citation, index) => {
    if (!citation || typeof citation.sourceUrl !== 'string') return []
    const href = safeCitationUrl(citation.sourceUrl)
    return href && citation.title && citation.section && citation.versionId ? [{ ...citation, href, number: index + 1 }] : []
  })
})

function selectCitation(number: number) {
  const link = document.getElementById(citationPrefix + number)
  link?.focus()
  link?.scrollIntoView({ block: 'nearest' })
}

const AnswerBody = () => h('div', { class: 'answer-body' }, renderAnswer(props.answer?.answer ?? '', number => {
  const citation = citations.value.find(item => item.number === number)
  if (!citation) return ''
  return h('button', {
    class: 'inline-citation',
    type: 'button',
    'aria-label': '查看来源 ' + number + ' · ' + citation.title,
    onClick: () => selectCitation(number),
  }, '[' + number + ']')
}))
</script>

<template>
  <article class="answer">
    <span class="message-avatar" aria-hidden="true"><component :is="icon" :size="17" /></span>
    <div class="answer-content">
      <div class="answer-heading">
        <strong>{{ name }}</strong>
        <span v-if="badge" class="response-badge" :class="badge.tone">
          <component :is="badge.icon" :size="13" />{{ notice || badge.label }}
        </span>
        <span v-else class="response-badge info" role="status">
          <LoaderCircle class="stream-spinner" :size="13" aria-hidden="true" />
          {{ partial ? '正在接收回复' : progress?.length ? '正在处理' : '等待服务响应' }}
        </span>
      </div>
      <ChatProgressTimeline v-if="progress?.length" :steps="progress" />
      <AnswerBody v-if="answer" />
      <div v-else-if="partial" class="answer-body stream-partial" aria-live="off">{{ partial }}</div>
      <section v-if="citations.length" class="citation-list" aria-label="回答引用">
        <div class="citation-heading"><BookOpen :size="15" /> 文档来源 <span>{{ citations.length }}</span></div>
        <a v-for="citation in citations" :id="citationPrefix + citation.number" :key="citation.number"
          class="citation" :href="citation.href" :title="'文档版本 ' + citation.versionId" target="_blank" rel="noopener noreferrer">
          <span class="citation-icon"><FileText :size="16" /></span>
          <span class="citation-copy">
            <strong>{{ citation.number }}. {{ citation.title }}</strong>
            <span>{{ citation.section }}</span>
            <small>{{ citation.baseName || '版本 ' + citation.versionId }}</small>
          </span>
          <ArrowUpRight :size="16" />
        </a>
      </section>
      <div v-if="answer?.requestId || canRetry" class="answer-actions">
        <span v-if="answer?.requestId" class="request-id">关联号 {{ answer.requestId }}</span>
        <button v-if="canRetry" type="button" class="retry-button" :disabled="retryDisabled" @click="$emit('retry')">
          <RefreshCw :size="14" /> 重新发送
        </button>
      </div>
    </div>
  </article>
</template>
