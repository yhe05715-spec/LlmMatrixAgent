<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ArrowUpRight, RefreshCw } from 'lucide-vue-next'
import { developer, type EvaluationCase, type EvaluationReport, type EvaluationRow } from '../api/admin'

defineEmits<{ trace: [id: string] }>()
const batches = { baseline: '首轮基线', weather: '天气复测' }
const engines = { java: 'Java', dsh: 'DeepSeek Harness' }
const tasks = { translate: '直接翻译', clarify: '缺少城市时追问', followup: '补充城市后查天气', research: '联网查阅 Python 文档' }
const criteria: Record<string,string> = {
  translation:'译文正确', asks_place:'询问地点', no_forecast:'未提前给出预报', city:'城市匹配',
  tomorrow:'预报日期正确', temperatures:'高低温一致', continuity:'同会话上下文衔接',
  official_citation:'引用官方原文', version:'版本正确', loads:'识别 loads 用法', read_only:'说明不支持写入',
}
const failure: Record<string,string> = {
  translation:'译文未匹配预期', asks_place:'没有询问地点', no_forecast:'未确认城市就给出了预报',
  city:'城市未匹配', tomorrow:'预报日期未匹配', temperatures:'回答未匹配工具返回的高低温',
  continuity:'未确认同会话衔接', official_citation:'未匹配官方页面引用', version:'版本未匹配',
  loads:'未匹配 loads 用法', read_only:'未识别到写入限制',
}
const loading = ref(false)
const failed = ref(false)
const reports = ref<EvaluationReport[]>([])
const batch = ref<EvaluationReport['id']>('baseline')
const selected = ref<EvaluationCase>('clarify')
const report = computed(() => reports.value.find(r => r.id === batch.value))
const fmt = (n?: number) => n == null ? '未记录' : n.toLocaleString('zh-CN')
const duration = (n?: number) => n == null ? '未记录' : fmt(n)+' ms'
const toolList = (names?:string[]) => names ? names.join(' → ') || '无' : '未记录'
const status = (value?: boolean) => value == null ? '未记录' : value ? '通过' : '未通过'
const groups = computed(() => (Object.keys(engines) as EvaluationRow['engine'][]).map(engine => {
  const rows = (report.value?.rows ?? []).filter(r=>r.engine===engine)
  const ratio = (key:'passed'|'selection'|'dispatch'|'complete') =>
    rows.length ? rows.filter(r=>r[key]).length + ' / ' + rows.length : '—'
  const tokens = (key:'input'|'output') => rows.length && rows.every(r=>r[key]!=null)
    ? rows.reduce((s,r)=>s+r[key]!,0) : undefined
  const times = rows.filter(r=>r.complete).map(r=>r.ms)
  const sorted = times.filter((n): n is number=>n!=null).sort((a,b)=>a-b)
  const i = Math.floor(sorted.length/2)
  const median = sorted.length && sorted.length===times.length ?
    (sorted[i]+sorted[Math.floor((sorted.length-1)/2)])/2 : undefined
  const tools = rows.flatMap(r=>r.success??[])
  const metrics = [
    ['完成回答',ratio('complete')],['提议符合预期',ratio('selection')],['下发符合预期',ratio('dispatch')],
    ['工具执行成功',tools.length ? tools.filter(Boolean).length+' / '+tools.length : '—'],
    ['输入 / 输出 Token',fmt(tokens('input'))+' / '+fmt(tokens('output'))],['完成耗时中位数',duration(median)],
  ]
  return {engine,rows,metrics,score:ratio('passed'),row:rows.find(r=>r.case===selected.value)}
}))
function outcome(row?: EvaluationRow) {
  if (!row) return '待记录'
  if (row.error) return '请求异常'
  if (!row.passed) return '未通过'
  if (row.selection===false && row.dispatch) return '提议有误，任务通过'
  return '通过'
}
function tone(row?: EvaluationRow) {
  if (!row) return ''
  return !row.passed ? 'bad' : row.selection===false ? 'warn' : 'ok'
}
async function refresh() {
  loading.value=true
  failed.value=false
  try {
    reports.value=(await developer.evaluations()).reports
  } catch {
    failed.value=true
    reports.value=[]
  } finally { loading.value=false }
}
function switchBatch(id:EvaluationReport['id']) {
  batch.value=id
  if (!report.value?.cases?.includes(selected.value)) selected.value='clarify'
}
onMounted(refresh)
</script>

<template>
  <section class="evaluation" aria-label="评测中心">
    <header>
      <div class="picker">
        <button v-for="(label,key) in batches" :key="key" :aria-pressed="key===batch"
          @click="switchBatch(key)">{{ label }}</button>
      </div>
      <span v-if="report?.started">{{ new Date(report.started).toLocaleString() }} · {{ report.rows?.length }} 条记录</span>
      <button class="button secondary compact" :disabled="loading" @click="refresh"><RefreshCw :size="14"/> 刷新报告</button>
    </header>
    <p v-if="failed" class="feedback error" role="alert">读取失败，请检查本机开发者服务后刷新。</p>
    <p v-else-if="loading" role="status">正在读取本机报告…</p>
    <p v-else-if="report?.status==='missing'" class="panel pane">暂无这批报告。请先在本机生成对应评测结果。</p>
    <p v-else-if="report?.status==='invalid'" class="panel pane" role="alert">无法解析这批报告，请检查文件格式和版本。</p>
    <template v-else-if="report">
      <p v-if="report.status==='partial'" class="warn pane">报告尚不完整，指标只统计已有记录。</p>
      <div class="pair">
        <article v-for="g in groups" :key="g.engine" class="panel pane">
          <h2><i :class="g.engine"/>{{ engines[g.engine] }}<span>任务通过 <b>{{ g.score }}</b></span></h2>
          <dl class="metrics">
            <div v-for="[name,value] in g.metrics" :key="name"><dt>{{ name }}</dt><dd>{{ value }}</dd></div>
          </dl>
        </article>
      </div>
      <div class="panel pane">
        <h2>逐题对照 <span>选择题目查看两端执行明细</span></h2>
        <div class="task titles"><span>场景</span><span>Java</span><span>DeepSeek Harness</span></div>
        <button v-for="task in report.cases" :key="task" class="task" :aria-pressed="selected===task" @click="selected=task">
          <strong>{{ tasks[task] }}</strong>
          <span v-for="g in groups" :key="g.engine" :class="tone(g.rows.find(r=>r.case===task))">
            {{ outcome(g.rows.find(r=>r.case===task)) }}
          </span>
        </button>
      </div>
      <div class="pair">
        <article v-for="g in groups" :key="g.engine" class="panel pane detail">
          <h2>{{ engines[g.engine] }} <span :class="tone(g.row)">{{ outcome(g.row) }}</span></h2>
          <p v-if="!g.row">本题尚无记录。</p>
          <template v-else>
            <p>{{ tasks[selected] }} · {{ fmt(g.row.rounds) }} 轮 · {{ duration(g.row.ms) }}</p>
            <p class="warn reason" v-if="g.row.selection===false && g.row.dispatch && !g.row.tools?.length">模型提议调用工具，执行前已拦截。</p>
            <p class="bad reason" v-if="g.row.checks?.no_forecast===false">未确认城市就给出了预报。</p>
            <p v-if="g.row.error" class="bad">请求异常，未获得完整评分。</p>
            <p v-if="g.row.same_model===false" class="warn">模型信息缺失或与预期不符。</p>
            <dl class="steps">
              <dt>模型提议</dt><dd>{{ toolList(g.row.proposed) }}</dd>
              <dt>实际下发</dt><dd>{{ toolList(g.row.tools) }}</dd>
              <dt>提议 / 下发</dt><dd>{{ status(g.row.selection) }} / {{ status(g.row.dispatch) }}</dd>
              <dt>工具结果</dt><dd>{{ g.row.success?.map(ok=>ok?'成功':'失败').join(' → ') || (g.row.success?'无':'未记录') }}</dd>
              <dt>输入 / 输出</dt><dd>{{ fmt(g.row.input) }} / {{ fmt(g.row.output) }} Token</dd>
            </dl>
            <div class="checks">
              <span v-for="(ok,name) in g.row.checks" :key="name" :class="ok?'ok':'bad'">
                {{ ok?'✓':'✕' }} {{ ok ? criteria[name] : failure[name] }}
              </span>
            </div>
            <button v-if="g.row.trace" class="button secondary compact" :title="g.row.trace" @click="$emit('trace',g.row.trace)">
              查看 Trace · {{ g.row.trace.slice(0,8) }} <ArrowUpRight :size="14"/>
            </button>
          </template>
        </article>
      </div>
      <p>各批次独立统计。任务按工具路径和回答检查项判定。模型提议可能在下发前被拦截，耗时只统计已完成的请求。</p>
    </template>
  </section>
</template>

<style scoped>
.evaluation{display:grid;gap:14px;font-size:14px;min-width:0;grid-template-columns:minmax(0,1fr)}
header,h2,.picker,.checks{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
header span,h2 span,p,dt,.titles{font-size:13px;color:var(--muted);font-weight:400}
header>.button,h2 span{margin-left:auto}
.picker{background:#e5ebf3;border-radius:10px;padding:4px;gap:2px}
.picker button{border:0;background:transparent;color:var(--muted);padding:8px 14px;border-radius:7px}
.picker button[aria-pressed=true]{background:white;color:var(--ink);box-shadow:0 1px 4px #20345418;font-weight:600}
.pair{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
.pane{padding:18px;min-width:0;overflow-wrap:anywhere}
h2{font-size:16px;margin-bottom:14px}
h2 i{width:9px;height:9px;border-radius:50%;background:#2168cf}
h2 i.dsh{background:#7354bf}
b{color:var(--ink);font-size:21px;margin-left:6px;font-variant-numeric:tabular-nums}
.metrics{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:14px 8px;border-top:1px solid var(--soft-line);padding-top:14px}
.metrics dd{font-weight:600;margin-top:4px;font-variant-numeric:tabular-nums}
.task{display:grid;grid-template-columns:1.1fr 1fr 1fr;gap:8px;width:100%;text-align:left;border:0;background:none;color:inherit;padding:11px 12px;align-items:center;border-radius:7px}
.task.titles{color:var(--muted)}
.task strong{font-weight:500}
.task:hover:not(.titles){background:#f5f8fb}
.task[aria-pressed=true]{background:#edf5ff;box-shadow:inset 3px 0 var(--accent)}
button.task span,.checks span,h2 span[class]{padding:4px 8px;font-size:12px;border-radius:6px;width:fit-content}
.ok{color:#12664d;background:#e5f6ef}
.bad{color:#a33535;background:#ffeded}
.warn{color:#805006;background:#fff4d8}
.reason{padding:8px 10px;border-radius:6px;margin-top:8px}
.steps{display:grid;grid-template-columns:82px minmax(0,1fr);gap:10px;margin:15px 0;line-height:1.5}
.checks{margin:10px 0 16px;gap:6px}
@media(max-width:950px){.pair{grid-template-columns:minmax(0,1fr)}}
@media(max-width:600px){.pane{padding:12px}.metrics{grid-template-columns:repeat(2,1fr)}.task{font-size:12px;gap:3px;padding:9px 5px}.titles span{font-size:11px}header span{order:3}}
</style>
