<script setup lang="ts">
import { computed, ref } from 'vue'
import type { DiagnosticRow } from '../api/admin'

interface Call {
  id: string
  round_no?: number
  status: string
  latency_ms?: number
  input_tokens?: number
  output_tokens?: number
  tool_name?: string
  diagnostic?: {
    roles?: string[]
    images?: number
    finish?: string
    definitions?: number
    transport?: string
    arguments?: Record<string, string>
    argumentCount?: number
    result?: string
    items?: number
    size?: string
    steps?: { operation: string; status: string; ms: number }[]
  }
}
const props = defineProps<{ run: DiagnosticRow; traceId: string }>()
defineEmits<{ record: [table: string, key: string] }>()
const rounds = computed(() => (props.run.rounds ?? []) as Call[])
const tools = computed(() => (props.run.tools ?? []) as Call[])
const index = ref(0)
const current = computed(() => rounds.value[index.value])
const roles = computed(() => current.value?.diagnostic?.roles)
const delta = computed(() => {
  const last = rounds.value[index.value - 1]?.diagnostic?.roles
  if (!last || !roles.value) return ''
  const diff = roles.value.length - last.length
  return ' · 比上一轮 ' + (diff >= 0 ? '+' : '') + diff
})
const total = computed(() => {
  if (!rounds.value.length || rounds.value.some(r => r.input_tokens == null || r.output_tokens == null)) return '未记录完整'
  return rounds.value.reduce((sum, r) => sum + r.input_tokens! + r.output_tokens!, 0).toLocaleString()
})
const visibleTools = computed(() => tools.value.filter(t => t.round_no == null || t.round_no === current.value?.round_no))
const engine = computed(() => props.run.runtime === 'java' ? 'Java' : props.run.runtime === 'dsh' ? 'DeepSeek Harness' : '运行时未记录')
const ms = (n?: number) => n == null ? '未记录' : n + ' ms'
</script>

<template>
  <article class="loop">
    <header>
      <h3>{{ engine }}</h3>
      <span>{{ run.state }} · 终止 {{ run.termination ?? '未记录' }}</span>
    </header>
    <p>{{ new Date(String(run.started_at)).toLocaleString() }} · {{ rounds.length || '未记录' }} 轮 · 总 Token {{ total }}</p>
    <details>
      <summary>关联标识与源码路径</summary>
      <code>trace · {{ traceId }}</code>
      <code>run · {{ run.run_id }}</code>
      <code>turn · {{ run.turn_id }}</code>
      <code>agent/portal/GeneralController.java</code>
      <code v-if="run.runtime === 'dsh'">agent/portal/DeepSeekHarnessRuntime.java → llm-matrix-harness/worker.mjs</code>
      <code v-if="run.runtime === 'java'">agent/portal/GeneralAgentRuntime.java</code>
      <code>platform/GeneralCloud.java → platform/GeneralTools.java</code>
      <code>platform/retrieval/HarnessStore.java</code>
    </details>
    <nav aria-label="选择模型轮次">
      <button v-for="(r, i) in rounds" :key="r.id" type="button" class="button secondary compact"
        :aria-pressed="index === i" @click="index = i">第 {{ r.round_no ?? '?' }} 轮</button>
    </nav>
    <section v-if="current" class="model">
      <header><strong>模型 · {{ current.diagnostic?.finish ?? '未记录' }}</strong><span>{{ current.status }} · {{ ms(current.latency_ms) }}</span></header>
      <p>输入 {{ current.input_tokens ?? '未记录' }}　输出 {{ current.output_tokens ?? '未记录' }} Token</p>
      <p>上下文 {{ roles?.length ?? '未记录' }} 条{{ delta }} · 工具定义 {{ current.diagnostic?.definitions ?? '未记录' }} · 含图消息 {{ current.diagnostic?.images ?? '未记录' }}</p>
      <div class="roles"><span v-for="(role,i) in roles" :key="i">{{ role }}</span></div>
      <button type="button" class="row-link" @click="$emit('record','model_call_log',current.id)">查看模型调用行 ↗</button>
    </section>
    <p v-else>逐轮上下文与用量未记录。可在下方查看已有调用明细。</p>
    <section v-for="tool in visibleTools" :key="tool.id" class="tool">
      <header><strong>{{ tool.tool_name }} · {{ tool.diagnostic?.transport ?? '协议未记录' }}</strong>
        <span :class="{ failed: tool.status === 'FAILED' }">{{ tool.status }} · {{ ms(tool.latency_ms) }}</span></header>
      <p v-if="tool.round_no == null">所属轮次未记录</p>
      <p>参数 {{ tool.diagnostic?.argumentCount ?? '未记录' }}
        <span v-for="(kind,key) in tool.diagnostic?.arguments" :key="key">　{{ key }} ({{ kind }})</span></p>
      <p>结果 {{ tool.diagnostic?.result ?? '未记录' }} <span v-if="tool.diagnostic?.items != null">· {{ tool.diagnostic.items }} 项</span> {{ tool.diagnostic?.size }}</p>
      <div v-for="(step,i) in tool.diagnostic?.steps" :key="i" class="step">
        <code>{{ step.operation }}</code><span :class="{ failed: step.status === 'FAILED' }">{{ step.status }} · {{ ms(step.ms) }}</span>
      </div>
      <p v-if="!tool.diagnostic?.steps?.length">执行阶段未记录</p>
      <small v-else-if="tool.diagnostic.transport === 'MCP'">连接、工具发现及响应耗时未单独记录</small>
      <button type="button" class="row-link" @click="$emit('record','harness_tool_execution',tool.id)">查看工具执行行 ↗</button>
    </section>
    <button type="button" class="row-link" @click="$emit('record','harness_run',String(run.run_id))">查看运行记录行 ↗</button>
  </article>
</template>

<style scoped>
.loop { min-width:0; padding:18px; border:1px solid var(--line); border-radius:14px; overflow-wrap:anywhere; font-size:14px }
header, .step, nav, .roles { display:flex; flex-wrap:wrap; gap:8px; align-items:center; justify-content:space-between }
nav, .roles { justify-content:flex-start; margin:14px 0 }
h3 { margin:0 }
p, small, summary, header span { color:var(--muted); line-height:1.7; margin:6px 0 }
summary { cursor:pointer }
code, small { display:block; padding:4px 0; white-space:normal }
section { padding:14px; border-radius:10px; background:color-mix(in srgb,currentColor 4%,transparent); margin:10px 0 }
.tool { border-left:3px solid #ba914e }
.model { border-left:3px solid #618ae4 }
.roles span, nav button[aria-pressed=true] { background:color-mix(in srgb,#618ae4 19%,transparent); color:inherit; border-radius:6px; padding:4px 8px }
.row-link { display:block; color:inherit; font:inherit; font-size:13px; border:none; background:none; cursor:pointer; padding:6px 0 }
.row-link:hover { text-decoration:underline }
.failed { color:#e5725a }
</style>
