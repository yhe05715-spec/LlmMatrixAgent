<script setup lang="ts">
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'

defineProps<{ page: number; size: number; total: number; pending?: boolean }>()
defineEmits<{ change: [page: number] }>()
</script>

<template>
  <div v-if="total > 0" class="pagination">
    <span>共 {{ total }} 条</span>
    <div class="page-buttons">
      <button type="button" class="icon-button" :disabled="page <= 1 || pending" aria-label="上一页" @click="$emit('change', page - 1)"><ChevronLeft :size="17" /></button>
      <span>第 {{ page }} / {{ Math.ceil(total / size) }} 页</span>
      <button type="button" class="icon-button" :disabled="page * size >= total || pending" aria-label="下一页" @click="$emit('change', page + 1)"><ChevronRight :size="17" /></button>
    </div>
  </div>
</template>
