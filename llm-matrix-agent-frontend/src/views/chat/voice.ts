import processorUrl from './capture-worklet.js?url&no-inline'

export function encode(blob:Blob):Promise<string>{
  return new Promise((resolve,reject)=>{
    const r=new FileReader()
    r.onload=()=>resolve(String(r.result))
    r.onerror=reject
    r.readAsDataURL(blob)
  })
}

export class VoiceInputError extends Error {}

export async function record(interrupted: () => void, device: string, signal: AbortSignal) {
  if (!navigator.mediaDevices?.getUserMedia || !window.AudioContext) {
    throw new VoiceInputError('此页面无法访问麦克风，请用 Edge 或 Chrome 打开本机地址或 HTTPS 页面。')
  }
  const context = new AudioContext()
  let stream: MediaStream | undefined
  let node: AudioWorkletNode | undefined
  let stopped = false
  const chunks: Float32Array[] = []
  let length = 0
  let level = 0
  function stop() {
    if (stopped) return
    stopped = true
    signal.removeEventListener('abort', stop)
    stream?.getTracks().forEach(track => track.stop())
    node?.disconnect()
    node?.port.close()
    void context.close().catch(()=>{})
  }
  signal.addEventListener('abort',stop,{once:true})
  try {
    // Start on the click gesture, before the user responds to a permission prompt.
    const running = context.resume().then(()=>true,()=>false)
    stream = await navigator.mediaDevices.getUserMedia({audio:{
      ...(device ? {deviceId:{exact:device}} : {}),
      channelCount:{ideal:1}, echoCancellation:true, autoGainControl:true,
    }})
    if (signal.aborted) {
      stream.getTracks().forEach(t=>t.stop())
      throw new DOMException('Cancelled','AbortError')
    }
    const track = stream.getAudioTracks()[0]
    if (!track) throw new VoiceInputError('没有可用的麦克风，请检查浏览器输入设备。')
    track.onended = () => { if (!stopped) interrupted() }
    if (!context.audioWorklet) throw new VoiceInputError('此浏览器不支持音频采集，请用最新版 Edge 或 Chrome 打开。')
    const started = await Promise.race([running, new Promise<boolean>(resolve=>setTimeout(()=>resolve(false),3000))])
    if (!started) throw new VoiceInputError('浏览器未启动音频，请允许麦克风访问后重试。')
    await context.audioWorklet.addModule(processorUrl)
    signal.throwIfAborted()
    node = new AudioWorkletNode(context,'voice-capture',{channelCount:1,channelCountMode:'explicit'})
    node.onprocessorerror = () => { if (!stopped) interrupted() }
    node.port.onmessage = ({data}: MessageEvent<Float32Array>) => {
      if (stopped || length >= context.sampleRate*60) return
      const chunk = data.subarray(0,context.sampleRate*60-length)
      chunks.push(chunk)
      length += chunk.length
      let peak=0
      for(const sample of chunk) peak=Math.max(peak,Math.abs(sample))
      level = Math.max(peak,level*0.97)
    }
    context.createMediaStreamSource(stream).connect(node).connect(context.destination)
    return {
      label:track.label || '系统默认麦克风',
      level:()=>Math.min(100,Math.round(Math.sqrt(level)*150)),
      stop,
      discard(){stop();chunks.length=0},
      async wav(){
        stop()
        if (!length) throw new VoiceInputError('没有采集到声音，请检查麦克风或更换输入设备。')
        if (length < context.sampleRate*0.25) throw new VoiceInputError('录音太短，请说完一句话后再结束。')
        const output = new OfflineAudioContext(1,Math.ceil(length*16000/context.sampleRate),16000)
        const buffer = output.createBuffer(1,length,context.sampleRate)
        let offset=0
        for (const chunk of chunks) {
          buffer.getChannelData(0).set(chunk,offset)
          offset+=chunk.length
        }
        chunks.length=0
        const source=output.createBufferSource()
        source.buffer=buffer
        source.connect(output.destination)
        source.start()
        const wave=await output.startRendering()
        signal.throwIfAborted()
        return convert(wave)
      },
    }
  }catch(error){
    stop()
    throw error
  }
}

async function convert(wave:AudioBuffer) {
  const samples=wave.getChannelData(0)
  let peak=0
  for(const sample of samples) peak=Math.max(peak,Math.abs(sample))
  if(peak<0.0005) throw new VoiceInputError('录音几乎无声，未上传。请检查静音设置或更换麦克风。')
  const gain=Math.min(8,Math.max(1,0.65/peak))
  const data=new ArrayBuffer(44+samples.length*2)
  const view=new DataView(data)
  const label=(i:number,s:string)=>[...s].forEach((c,j)=>view.setUint8(i+j,c.charCodeAt(0)))
  const u32=(i:number,n:number)=>view.setUint32(i,n,true)
  const u16=(i:number,n:number)=>view.setUint16(i,n,true)
  label(0,'RIFF');u32(4,data.byteLength-8);label(8,'WAVEfmt ');u32(16,16)
  u16(20,1);u16(22,1);u32(24,wave.sampleRate);u32(28,wave.sampleRate*2)
  u16(32,2);u16(34,16);label(36,'data');u32(40,data.byteLength-44)
  samples.forEach((v,i)=>view.setInt16(44+i*2,Math.max(-1,Math.min(1,v*gain))*32767,true))
  return (await encode(new Blob([data]))).split(',')[1]
}
