import assert from 'node:assert/strict'
import {connect} from 'node:net'
import {readFileSync} from 'node:fs'
import {spawnSync} from 'node:child_process'

for (const permission of ['net','child','fs.write','worker','addons']) {
  assert.equal(process.permission.has(permission),false)
}
assert.throws(()=>readFileSync('../AGENTS.md'),{code:'ERR_ACCESS_DENIED'})
assert.throws(()=>spawnSync(process.execPath,['--version']),{code:'ERR_ACCESS_DENIED'})
await new Promise((resolve,reject)=>{
  const socket=connect(8080,'127.0.0.1')
  socket.on('connect',()=>{socket.destroy(); reject(Error('network access was permitted'))})
  socket.on('error',error=>error.code==='ERR_ACCESS_DENIED'?resolve():reject(error))
})
console.log('Permission checks passed: no network, out-of-tree reads or subprocesses')
