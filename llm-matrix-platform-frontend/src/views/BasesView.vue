<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronRight, Database, FileText, Plus, RefreshCw, Search, Settings2 } from 'lucide-vue-next'
import { baseLabels, type BaseStatus, type KnowledgeBase } from '../api/admin'
import { baseHref } from '../routes'
import StatusPill from '../components/StatusPill.vue'

const props = defineProps<{ bases: KnowledgeBase[]; loading: boolean; loaded: boolean }>()
const emit = defineEmits<{ create: []; refresh: [] }>()
const term = ref('')
const status = ref<BaseStatus | ''>('')
const emptyOnly = ref(false)
const selectedId = ref('')
const documentCount = computed(() => props.bases.reduce((total, base) => total + base.documentCount, 0))
const emptyCount = computed(() => props.bases.filter(base => base.documentCount === 0).length)
const filtered = computed(() => {
  const query = term.value.trim().toLowerCase()
  return props.bases.filter(base => (!emptyOnly.value || base.documentCount === 0) && (!status.value || base.status === status.value)
    && (!query || [base.name, base.code].some(field => field.toLowerCase().includes(query))))
})
const selected = computed(() => filtered.value.find(base => base.id === selectedId.value) ?? filtered.value[0])

function clearFilters() {
  term.value = ''
  status.value = ''
  emptyOnly.value = false
}
</script>

<template>
  <section class="page-heading catalog-heading">
    <div><h1>知识库</h1><p v-if="loaded">{{ bases.length }} 个知识库 / {{ documentCount }} 份生效文档</p></div>
    <button class="button primary" type="button" @click="emit('create')"><Plus :size="19" /> 新建知识库</button>
  </section>

  <section class="catalog-section" aria-label="知识库列表">
    <div class="catalog-toolbar">
      <label class="catalog-search">
        <Search :size="17" />
        <input v-model="term" type="search" aria-label="按库名称或编码搜索" placeholder="搜索名称或编码">
      </label>
      <label class="catalog-status">
        <span class="sr-only">按状态筛选</span>
        <select v-model="status">
          <option value="">全部状态</option>
          <option v-for="(label, key) in baseLabels" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <div class="catalog-filters" role="group" aria-label="按文档数量筛选">
        <button type="button" :aria-pressed="!emptyOnly" @click="emptyOnly = false">全部 {{ bases.length }}</button>
        <button type="button" :aria-pressed="emptyOnly" @click="emptyOnly = true">空知识库 {{ emptyCount }}</button>
      </div>
      <span class="sr-only" aria-live="polite">{{ filtered.length }} 个结果</span>
      <button class="icon-button" type="button" aria-label="刷新知识库" title="刷新知识库" :disabled="loading" @click="emit('refresh')">
        <RefreshCw :size="16" :class="{ spinning: loading }" />
      </button>
    </div>

    <div v-if="loading && !loaded" class="state-center panel" role="status"><span class="spinner"></span> 正在读取知识库</div>
    <div v-else-if="selected" class="catalog-split">
      <div class="panel catalog-table">
        <table aria-label="知识库">
          <thead><tr><th scope="col">知识库名称</th><th scope="col">生效文档</th><th scope="col">关联应用</th><th scope="col">状态</th></tr></thead>
          <tbody>
            <tr v-for="base in filtered" :key="base.id" :class="{ 'catalog-selected': selected.id === base.id }">
              <td>
                <button type="button" class="catalog-select" :aria-pressed="selected.id === base.id" @click="selectedId = base.id">
                  <span class="file-icon"><Database :size="17" /></span>
                  <span><strong>{{ base.name }}</strong><code>{{ base.code }}</code></span>
                  <ChevronRight :size="15" />
                </button>
              </td>
              <td>{{ base.documentCount ? base.documentCount + ' 份' : '暂无文档' }}</td>
              <td>{{ base.applicationCount }} 个</td>
              <td><StatusPill :status="base.status" /></td>
            </tr>
          </tbody>
        </table>
      </div>
      <aside class="panel catalog-detail" aria-labelledby="catalog-detail-title">
        <span class="file-icon"><Database :size="18" /></span>
        <h2 id="catalog-detail-title">{{ selected.name }}</h2>
        <code>{{ selected.code }}</code>
        <dl>
          <div><dt>状态</dt><dd><StatusPill :status="selected.status" /></dd></div>
          <div><dt>生效文档</dt><dd>{{ selected.documentCount }} 份</dd></div>
          <div><dt>关联应用</dt><dd>{{ selected.applicationCount }} 个</dd></div>
        </dl>
        <p v-if="selected.description">{{ selected.description }}</p>
        <p v-if="selected.documentCount === 0 && selected.status === 'ENABLED'">可在文档页上传文件或导入官网单页。</p>
        <a class="button primary" :href="baseHref(selected.id)" :aria-label="'进入 ' + selected.name">
          <FileText :size="16" /> {{ !selected.documentCount && selected.status === 'ENABLED' ? '前往文档导入' : '查看文档' }}
        </a>
        <a class="button secondary" :href="baseHref(selected.id, 'settings')" :aria-label="'设置 ' + selected.name"><Settings2 :size="15" /> 设置</a>
      </aside>
    </div>
    <div v-else-if="loaded" class="panel empty-state">
      <div class="empty-illustration"><Database :size="29" /></div>
      <h3>{{ term || status || emptyOnly ? '没有符合条件的知识库' : '还没有知识库' }}</h3>
      <button v-if="term || status || emptyOnly" class="button secondary compact" type="button" @click="clearFilters">清除筛选</button>
      <button v-else class="button secondary compact" type="button" @click="emit('create')"><Plus :size="17" /> 新建知识库</button>
    </div>
  </section>
</template>
