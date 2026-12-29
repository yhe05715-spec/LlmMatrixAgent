import {createInterface} from 'node:readline'
import {Context} from '@deepseek-ai/cordis'
import {LlmAdapter} from '@deepseek-ai/dsh-llm'
import {defineTool} from '@deepseek-ai/dsh-tools'
import metadata from '@deepseek-ai/dsh-agent-loop/package.json' with {type:'json'}

const {version}=metadata
const lines = createInterface({input:process.stdin, crlfDelay:Infinity})
const input = lines[Symbol.asyncIterator]()
const write = frame => process.stdout.write(JSON.stringify(frame)+'\n')
async function receive(){
  const line = await input.next()
  if (line.done || line.value.length > 250000) throw Error('frame')
  return JSON.parse(line.value)
}

const tools = {
  get_weather:{city:{type:'string',required:true}, date:{type:'string'}},
  web_search:{query:{type:'string',required:true}},
  web_fetch:{url:{type:'string',required:true}},
}

async function run(){
  if (!process.permission || ['net','fs.write','child','worker','addons'].some(key=>process.permission.has(key))
      || version !== '0.4.0-rc.1') throw Error('invalid runtime')
  const {question,allowed} = await receive()
  if (!Array.isArray(allowed) || !allowed.every(k=>Object.hasOwn(tools,k))) throw Error('unknown tool')
  const ctx = new Context()
  let final = false
  let rounds = 0
  class PlatformAdapter extends LlmAdapter {
    async *stream({messages}) {
      if (++rounds>8 || final) throw Error('budget')
      // Only the official loop may request the next inference, after it has observed every result.
      write({kind:'model',observed:messages.filter(m=>m.role==='tool').map(m=>m.toolCallId)})
      const message = await receive()
      const calls = message.tool_calls ?? []
      const blocks = calls.map(c=>({type:'tool-call',id:c.id,name:c.function.name,arguments:c.function.arguments}))
      if (!calls.length) blocks.push({type:'text',text:message.content})
      for (const [index,block] of blocks.entries()) {
        yield {type:'block-start',index,blockType:block.type}
        yield block.type==='text' ? {type:'text-delta',index,text:block.text}
          : {type:'tool-call-delta',index,id:block.id,name:block.name,argumentsDelta:block.arguments}
        yield {type:'block-end',index,block}
      }
      final = !calls.length
      yield {type:'finish',reason:{kind:final?'stop':'tool-calls'}}
    }
  }
  const bridge = {
    name:'matrix-platform',inject:['llm','tools'],
    apply(scope) {
      scope.llm.registerAdapter(['matrix'],new PlatformAdapter())
      for (const name of allowed) scope.tools.register(defineTool({
        name,description:name,parameters:tools[name],
        output:{schema:{type:'string'},render:(_,text)=>[{type:'text',text}]},
        async execute(args,exec){
          write({kind:'tool',name,id:exec.callId,args})
          const result=await receive()
          return JSON.stringify(result)
        }
      }))
    }
  }
  try {
    for(const name of ['session-data-persisted','session-projection','session-store','system-prompt',
                       'llm','tools','tool-registry-native','agent','agent-loop']){
      const plugin=await import('@deepseek-ai/dsh-'+name)
      const config=name==='agent-loop'?{maxParallelToolCalls:1}:name==='tool-registry-native'?{allow:allowed}:{}
      await ctx.plugin(plugin.default??plugin,config)
    }
    await ctx.plugin(bridge)
    const handle=await ctx.agents.create({agentOptions:{provider:'matrix',model:'deepseek-flash'}})
    try {
      write({kind:'ready',version})
      handle.agent.followup({id:crypto.randomUUID(),role:'user',source:{kind:'user'},content:[{type:'text',text:question}]})
      await handle.agent.whenIdle()
      if(!final) throw Error('incomplete')
    } finally {await handle.dispose()}
  } finally {await ctx.fiber.dispose()}
  write({kind:'done',rounds})
}
try {await run()} catch {write({kind:'failed'});process.exitCode=1}
finally {lines.close();process.stdin.unref()}
