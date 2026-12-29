<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {request} from '../api/admin'
type Tool={name:string,description:string,server_code?:string,enabled:boolean,granted:boolean,endpoint?:string,online?:boolean}
const tools=ref<Tool[]>([]),busy=ref(false),note=ref('')
const code=ref('weather'),endpoint=ref('http://127.0.0.1:8091/mcp')
const write=(payload:object)=>({method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(payload)})
async function load(tool?:Tool,discover=false){
  busy.value=true;note.value=''
  try{
    if(discover){
      const names=await request<string[]>('/general/discover',write({code:code.value,endpoint:endpoint.value}))
      note.value='发现 '+names.length+' 个工具。新工具或定义变化的工具需核对后启用。'
    }
    tools.value=await request<Tool[]>('/general/tools',tool?write({name:tool.name,enabled:tool.enabled,granted:tool.granted}):{})
    if(tool)note.value='已更新 '+tool.name
  }catch(e){note.value=(e as Error).message}
  finally{busy.value=false}
}
async function toggle(t:Tool){
  busy.value=true
  try{tools.value=await request<Tool[]>('/general/server',write({name:t.server_code,enabled:!t.online}))}
  catch(e){note.value=(e as Error).message}
  finally{busy.value=false}
}
onMounted(()=>load())
</script>
<template>
<section class="tool-page">
  <h1>工具与 MCP</h1>
  <form class="panel" @submit.prevent="load(undefined,true)">
    <h3>发现 MCP 工具</h3>
    <p>仅连接允许的 Streamable HTTP 服务。请先核对服务来源与工具描述。</p>
    <div class="form-row">
      <label>服务编码<input required v-model.trim="code" pattern="[a-z][a-z0-9]{1,15}"></label>
      <label>服务地址<input required type="url" v-model.trim="endpoint"></label>
      <button class="button primary" :disabled="busy">连接并发现</button>
    </div>
  </form>
  <p role="status">{{note}}</p>
  <h3>通用助手 · {{tools.filter(t=>t.enabled&&t.granted&&(!t.server_code||t.online)).length}} 个工具可用</h3>
  <section v-for="t in tools" :key="t.name" class="panel tool-row">
    <div><strong>{{t.name}}</strong>　<small>{{t.server_code?'MCP · '+t.server_code:'HTTP'}}</small>
      <p>{{t.description}}</p><small>{{t.endpoint}}</small></div>
    <button v-if="t.server_code" class="button secondary" :disabled="busy" @click="toggle(t)">{{t.online?'停用服务':'启用服务'}}</button>
    <button class="button secondary" :disabled="busy" @click="load({...t,enabled:!t.enabled})">{{t.enabled?'禁用':'启用'}}</button>
    <button class="button secondary" :disabled="busy" @click="load({...t,granted:!t.granted})">{{t.granted?'撤销授权':'授权应用'}}</button>
  </section>
</section>
</template>
<style scoped>
.panel{padding:22px;margin-bottom:12px}
.form-row,.tool-row{display:flex;gap:14px;align-items:center;flex-wrap:wrap}
.form-row{align-items:end}
.tool-row>div,label:nth-child(2){flex:1;min-width:220px;overflow-wrap:anywhere}
input{display:block;margin-top:8px;width:100%;padding:10px;border-radius:8px;background:#15181f;color:#eee;border:1px solid #404552}
small,p{color:#a2abb9;font-size:13px}
</style>
