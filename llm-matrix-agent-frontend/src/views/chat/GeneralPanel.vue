<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,nextTick} from 'vue'
import {Sparkles,Mic,Volume2,ArrowUp,ImagePlus} from 'lucide-vue-next'
import {renderAnswer} from '../../components/answerMarkdown'
import {record,encode,VoiceInputError} from './voice'
type Turn={question:string,attachmentId?:string,progress:string[],answer:{answer:string,requestId:string,sources:{title:string,url:string}[],weather?:Record<string,string>}}
const runtime=ref<'java'|'dsh'>('java')
const hasDsh=ref(false)
const rows=ref<Turn[]>([]), recent=ref<{sessionId:string,title:string}[]>([])
const session=ref(''),version=ref(0),text=ref(''),image=ref(''),pending=ref(''),error=ref('')
const busy=ref(false),steps=ref<string[]>([]),scroll=ref<HTMLElement>(),file=ref<HTMLInputElement>()
const phase=ref<'idle'|'permission'|'recording'|'review'|'asr'|'tts'>('idle')
const audio=ref(''), player=ref<HTMLAudioElement>(), seconds=ref(0)
const voiceBusy=computed(()=>phase.value!=='idle')
const recording=computed(()=>phase.value==='recording')
let capture: Awaited<ReturnType<typeof record>> | undefined
let timer: number | undefined
const devices=ref<MediaDeviceInfo[]>([])
const device=ref(''), activeMic=ref(''), inputLevel=ref(0)
async function refreshDevices(){
  try {
    const all=await navigator.mediaDevices?.enumerateDevices()
    devices.value=(all??[]).filter(d=>d.kind==='audioinput' && d.label && d.deviceId && !['default','communications'].includes(d.deviceId))
    if(!devices.value.some(d=>d.deviceId===device.value))device.value=''
  } catch { devices.value=[] }
}
let request: AbortController | undefined
const Markdown=(p:{text:string})=>renderAnswer(p.text,n=>'['+n+']')
async function post(op:string,body:object={},signal?:AbortSignal){
  const r=await fetch('/api/support/general/'+op,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({...body,runtime:runtime.value}),signal:signal ? AbortSignal.any([signal,AbortSignal.timeout(45000)]) : AbortSignal.timeout(170000)})
  if(!r.ok && op==='speech' && 'audio' in body){
    const reason=r.status===429?'请求较频繁，请稍后再试。':r.status===400||r.status===413?'音频格式或长度不符合要求，请缩短录音。':'请稍后重试。'
    throw new VoiceInputError('语音识别服务返回 '+r.status+'，'+reason)
  }
  if(!r.ok)throw new Error(r.status===429?'请求较频繁，稍后再试。':r.status===400?'请检查内容格式，勿发送机密信息。':'请求未完成，请检查服务配置或刷新会话。')
  return r
}
function bottom(){nextTick(()=>scroll.value?.scrollTo(0,scroll.value.scrollHeight))}
function clear(){cancelVoice();session.value='';version.value=0;rows.value=[];audio.value='';text.value='';image.value='';error.value=''}
async function open(id:string){
  clear()
  busy.value=true
  try{
    const d=await (await post('detail',{sessionId:id})).json()
    session.value=id;version.value=d.version;rows.value=d.turns;bottom()
  }catch{error.value='会话已失效或无法读取。'}
  finally{busy.value=false}
}
async function history(restore=false){
  try{
    recent.value=(await (await post('list')).json()).items
    if(restore&&recent.value.length)await open(recent.value[0].sessionId)
  }catch{error.value='无法加载历史，请检查通用助手凭证。'}
}
async function send(){
  if(busy.value||recording.value||voiceBusy.value||(!text.value.trim()&&!image.value))return
  busy.value=true;steps.value=[];error.value='';pending.value=text.value.trim()||'请说明图片内容';bottom()
  try{
    const res=await post('chat',{sessionId:session.value||undefined,version:version.value,turnId:crypto.randomUUID(),
      question:pending.value,image:image.value.split(',')[1]})
    const reader=res.body!.pipeThrough(new TextDecoderStream()).getReader()
    let buffer='',done=false
    for(;;){
      const chunk=await reader.read()
      if(chunk.done) break
      buffer+=chunk.value
      const events=buffer.split('\n\n')
      buffer=events.pop()!
      for(const part of events){
        const [type,line]=part.split('\n')
        const data=JSON.parse(line.slice(6))
        if(type==='event: start')session.value=data.sessionId
        if(type==='event: progress')steps.value.push(data)
        if(type==='event: failed')throw new Error(data)
        if(type==='event: done'){
          rows.value.push(data);version.value=data.version;done=true;text.value='';image.value='';pending.value=''
        }
        bottom()
      }
    }
    if(!done)throw new Error('连接中断，请重新打开历史会话。')
    await history()
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false;pending.value='';bottom()}
}
async function attach(f?:File){
  if(!f||busy.value)return
  if(!['image/png','image/jpeg'].includes(f.type)||f.size>2097152){error.value='请选择不超过 2 MB 的 PNG 或 JPEG 图片。';return}
  image.value=await encode(f);error.value=''
}
function cancelVoice(){
  request?.abort()
  request=undefined
  clearInterval(timer)
  capture?.discard()
  capture=undefined
  player.value?.pause()
  audio.value=''
  phase.value='idle'
}
function leave(){
  if(document.hidden) cancelVoice()
}
async function mic(){
  if (phase.value==='recording'||phase.value==='review') return recognize()
  if (busy.value || voiceBusy.value) return
  cancelVoice()
  error.value=''
  const controller=request=new AbortController()
  phase.value='permission'
  try{
    const input=await record(()=>{
      if(controller.signal.aborted)return
      cancelVoice()
      error.value='麦克风已断开，录音已取消。'
    },device.value,controller.signal)
    if(controller.signal.aborted){input.discard();return}
    capture=input
    activeMic.value=input.label
    inputLevel.value=0
    void refreshDevices()
    phase.value='recording'
    const since=performance.now()
    seconds.value=0
    timer=window.setInterval(()=>{
      inputLevel.value=input.level()
      seconds.value=Math.floor((performance.now()-since)/1000)
      if(seconds.value>=60){
        clearInterval(timer)
        input.stop()
        phase.value='review'
      }
    },100)
  }catch(e){
    if(controller.signal.aborted)return
    cancelVoice()
    const name=(e as Error).name
    error.value=e instanceof VoiceInputError ? e.message :
      name==='OverconstrainedError'?'所选麦克风不可用，请重新选择。':
      name==='NotAllowedError'?'请在浏览器中允许麦克风访问。':
      name==='NotFoundError'?'未找到麦克风，请连接输入设备。':'无法启动录音，请检查设备占用和浏览器支持。'
  }
}
async function recognize(){
  if(!capture || !request)return
  const {signal}=request
  clearInterval(timer)
  phase.value='asr'
  let uploading=false
  try{
    const wav=await capture.wav()
    if(signal.aborted)return
    uploading=true
    const response=await post('speech',{audio:wav},signal)
    const data=await response.json()
    if(signal.aborted)return
    if(typeof data?.text!=='string'||!data.text.trim())error.value='识别服务未返回文字。请确认说话时音量条有变化，或更换麦克风重试。'
    else if(text.value.length+data.text.length>4000)error.value='识别后超过 4000 字，请缩短输入。'
    else text.value+=data.text
  }catch(e){
    if(!signal.aborted)error.value=e instanceof VoiceInputError ? e.message :
      !uploading?'本地录音转换失败，未上传。请刷新页面重试。':
      (e as Error).name==='TimeoutError'?'语音识别超时，请缩短录音重试。':'语音识别请求失败，请检查网络与服务状态。'
  }finally{if(!signal.aborted)cancelVoice()}
}
async function read(message:string){
  if(voiceBusy.value)return
  cancelVoice()
  error.value=''
  const {signal}=request=new AbortController()
  phase.value='tts'
  try{
    const data=await (await post('speech',{text:message},signal)).json()
    if(!signal.aborted)audio.value='data:audio/wav;base64,'+data.audio
  }catch{if(!signal.aborted)error.value='朗读暂不可用。'}
  finally{if(!signal.aborted)phase.value='idle'}
}
async function switchRuntime(next:'java'|'dsh'){
  if(busy.value||recording.value||voiceBusy.value||next===runtime.value)return
  if((text.value||image.value)&&!window.confirm('切换运行时将清空未发送的内容。继续吗？'))return
  busy.value=true
  clear()
  recent.value=[]
  runtime.value=next
  try{sessionStorage.setItem('matrix.general.runtime',next)}catch{}
  await history(true)
  busy.value=false
}
onMounted(async()=>{
  void refreshDevices()
  navigator.mediaDevices?.addEventListener?.('devicechange',refreshDevices)
  document.addEventListener('visibilitychange',leave)
  window.addEventListener('pagehide',cancelVoice)
  busy.value=true
  try{
    hasDsh.value=(await (await post('capabilities')).json()).dsh===true
    if(hasDsh.value&&sessionStorage.getItem('matrix.general.runtime')==='dsh')runtime.value='dsh'
  }catch{hasDsh.value=false}
  await history(true)
  busy.value=false
})
onUnmounted(()=>{
  navigator.mediaDevices?.removeEventListener?.('devicechange',refreshDevices)
  document.removeEventListener('visibilitychange',leave)
  window.removeEventListener('pagehide',cancelVoice)
  cancelVoice()
})
</script>
<template>
<section class="general" @dragover.prevent @drop.prevent="attach($event.dataTransfer?.files[0])">
  <header><strong>通用助手</strong>
    <div v-if="hasDsh" class="runtime" role="group" aria-label="执行引擎">
      <button :disabled="busy||recording||voiceBusy" :aria-pressed="runtime==='java'" @click="switchRuntime('java')">Java</button>
      <button :disabled="busy||recording||voiceBusy" :aria-pressed="runtime==='dsh'" @click="switchRuntime('dsh')">DeepSeek Harness</button>
    </div>
    <small v-else>DeepSeek Flash</small>
    <select aria-label="历史会话" :disabled="busy||voiceBusy" :value="session" @change="open(($event.target as HTMLSelectElement).value)">
      <option disabled value="">历史会话</option><option v-for="r in recent" :key="r.sessionId" :value="r.sessionId">{{r.title}}</option>
    </select>
    <button :disabled="busy||voiceBusy" @click="clear">＋ 新对话</button>
  </header>
  <main ref="scroll">
    <div v-if="!rows.length&&!pending" class="welcome">
      <Sparkles :size="32"/><h1>今天想了解什么？</h1>
      <p v-if="runtime==='dsh'">官方 dsh 实验模式 · 会话与 Java 分开保存</p>
      <div class="ideas"><button v-for="item in ['查询深圳明天的天气','翻译成英文：很高兴认识你','联网搜索并总结 DeepSeek Harness']" :key="item" @click="text=item">{{item}}</button></div>
    </div>
    <article v-for="row in rows" :key="row.answer.requestId">
      <p class="user">{{row.attachmentId?'▧ 图片 · ':''}}{{row.question}}</p>
      <details><summary>已完成 {{row.progress.length}} 个步骤</summary><div v-for="(s,i) in row.progress" :key="i">{{s}}</div><small>{{row.answer.requestId}}</small></details>
      <div v-if="row.answer.weather?.city" class="weather">{{row.answer.weather.city}}<span v-if="row.answer.weather.region">（{{row.answer.weather.region}}）</span> · {{row.answer.weather.date}}　{{row.answer.weather.condition||row.answer.weather.conditionDay}}　{{row.answer.weather.temperature??(row.answer.weather.temperatureMin+'–'+row.answer.weather.temperatureMax)}} °C
        <small v-if="row.answer.weather.source === 'Open-Meteo'" class="weather-source">
          天气数据来自 <a href="https://open-meteo.com/" target="_blank" rel="noopener noreferrer">Open-Meteo</a>
          · 地名来自 <a href="https://www.geonames.org/" target="_blank" rel="noopener noreferrer">GeoNames</a>
          · <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noopener noreferrer">CC BY 4.0</a>
          · 天气代码已转为中文
        </small>
        <small v-else-if="row.answer.weather.source === 'QWeather'" class="weather-source">天气数据来自和风天气</small>
      </div>
      <Markdown :text="row.answer.answer"/>
      <a v-for="(src,i) in row.answer.sources" :key="i" :href="src.url" target="_blank" rel="noopener noreferrer">[{{i+1}}] {{src.title||src.url}}</a>
      <button :disabled="voiceBusy||recording" @click="read(row.answer.answer)"><Volume2 :size="15"/>朗读</button>
    </article>
    <article v-if="pending"><p class="user">{{pending}}</p><div v-for="(s,i) in steps" :key="i">{{s}}</div>处理中…</article>
  </main>
  <footer>
    <div v-if="audio" class="voice-bar">
      <audio ref="player" :src="audio" autoplay controls/>
      <button @click="cancelVoice">停止朗读</button>
    </div>
    <div v-if="voiceBusy" class="voice-bar" role="status">
      <template v-if="recording">
        <span>{{activeMic}}</span>
        <meter aria-label="麦克风音量" min="0" max="100" :value="inputLevel"/>
        <span>录音中 {{seconds}} / 60 秒 · 结束后上传识别</span>
      </template>
      <span v-else-if="phase==='review'">已到 60 秒，录音已停止，尚未上传</span>
      <span v-else>{{phase==='permission'?'等待麦克风授权…':phase==='asr'?'正在识别…':'正在合成语音…'}}</span>
      <button @click="cancelVoice">{{phase==='review'||recording?'丢弃录音':'取消'}}</button>
    </div>
    <p v-if="error" role="alert">{{error}}</p>
    <div class="compose">
      <button v-if="image" @click="image=''"><img :src="image" alt="待发送图片"/>移除</button>
      <textarea v-model="text" :disabled="busy" rows="2" maxlength="4000" placeholder="输入问题，或粘贴图片…" @paste="attach($event.clipboardData?.files[0])" @keydown.enter.exact="!$event.isComposing && ($event.preventDefault(),send())"/>
      <div class="actions">
        <input ref="file" hidden type="file" accept="image/png,image/jpeg" @change="attach(file?.files?.[0]);if(file)file.value=''"/>
        <button title="上传图片" :disabled="busy" @click="file?.click()"><ImagePlus :size="19"/></button>
        <button :disabled="busy||(voiceBusy&&!recording&&phase!=='review')" title="语音输入" @click="mic"><Mic :size="19"/>{{recording?'结束录音':phase==='review'?'上传识别':'语音'}}</button>
        <select v-if="devices.length && !voiceBusy" v-model="device" class="mic-device" aria-label="选择麦克风" title="选择麦克风" :disabled="busy">
          <option value="">系统默认麦克风</option>
          <option v-for="d in devices" :key="d.deviceId" :value="d.deviceId">{{d.label}}</option>
        </select>
        <button class="submit" title="发送" :disabled="busy||recording||voiceBusy||(!text.trim()&&!image)" @click="send"><ArrowUp :size="18"/></button>
      </div>
    </div>
    <small>文字、图片和录音将交给云端处理，请勿发送机密信息。</small>
  </footer>
</section>
</template>
<style scoped>
.general{height:100%;display:grid;grid-template-rows:auto minmax(0,1fr) auto;background:#fff;color:#202020}
header,.actions,button,.ideas{display:flex;align-items:center;gap:8px}
header{flex-wrap:wrap;padding:16px 4%;border-bottom:1px solid #eee}
.runtime{display:flex;background:#f1f1f1;border-radius:12px;padding:3px}
.runtime button{padding:6px 11px;color:#555}
.runtime button[aria-pressed=true]{background:#202020;color:white}
.welcome p{font-size:13px;color:#666;margin:-14px auto 24px}
select{margin-left:auto;max-width:30%;border:0;background:white}
main{overflow:auto}
article,footer,.welcome{width:min(92%,760px);margin:auto;overflow-wrap:anywhere}
.welcome{text-align:center;padding-top:16vh}
h1{font-size:clamp(24px,3vw,32px);font-weight:550;margin:14px auto 30px}
.ideas{justify-content:center;flex-wrap:wrap}
button{background:none;border:none;padding:8px;color:inherit;cursor:pointer;border-radius:12px;font:inherit;font-size:13px}
.weather-source{display:block;margin-top:6px;line-height:1.6;color:#616161}
.weather-source a{color:inherit;text-decoration:underline}
.ideas button,.weather{border:1px solid #ddd;padding:12px;border-radius:16px}
button:hover{background:#f4f4f4}
button:disabled{opacity:.45;cursor:default}
small,details{color:#717171;font-size:12px}
details summary{cursor:pointer}
article{line-height:1.8;padding:18px 0}
article a{display:block;color:#415570;font-size:14px}
.user{width:fit-content;max-width:85%;background:#f3f3f3;border-radius:18px;margin:10px 0 25px auto;padding:10px 16px;white-space:pre-wrap}
footer{padding:12px 0;text-align:center}
.voice-bar{display:flex;justify-content:center;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:8px;color:#333;font-size:13px}
.mic-device{margin:0;max-width:min(42%,200px);font-size:12px;color:#555;text-overflow:ellipsis;min-width:0}
.voice-bar meter{width:92px;accent-color:#212121}
.voice-bar span{overflow-wrap:anywhere}
.voice-bar button{border:1px solid #ccc;border-radius:16px}
.voice-bar audio{max-width:100%}
.compose{text-align:left;border:1px solid #ddd;border-radius:22px;padding:13px;box-shadow:0 3px 14px #00000009;margin-bottom:7px}
textarea{resize:none;width:100%;border:none;outline:none;font:inherit;background:white;color:#111}
.submit{margin-left:auto;background:#181818;color:white;border-radius:50%}
.submit:hover{background:#444}
img{height:54px}
[role=alert]{color:#993720}
@media(max-width:600px){.runtime{order:4;width:100%}.runtime button{flex:1;justify-content:center;white-space:nowrap}header small{display:none}.welcome{padding-top:5vh}}
</style>
