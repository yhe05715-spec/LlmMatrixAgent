<script setup lang="ts">
import { computed } from 'vue'
import { baseLabels, documentLabels, jobLabels, type BaseStatus, type DocumentState, type JobStatus } from '../api/admin'

const props = defineProps<{ status: DocumentState | JobStatus | BaseStatus }>()
const labels = { ...documentLabels, ...jobLabels, ...baseLabels }
const tone = computed(() => {
  switch (props.status) {
    case 'ACTIVE':
    case 'ENABLED':
    case 'SUCCEEDED': return 'green'
    case 'FAILED': return 'red'
    case 'PENDING':
    case 'PARSING':
    case 'EMBEDDING':
    case 'PUBLISHING': return 'blue'
    case 'OFFLINE':
    case 'DISABLED': return 'amber'
    default: return 'grey'
  }
})
</script>

<template>
  <span class="status-pill" :class="tone"><i></i>{{ labels[status] ?? status }}</span>
</template>
