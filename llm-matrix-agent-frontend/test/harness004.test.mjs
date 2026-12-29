import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/chat.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { askStream, ChatRequestError, harnessApi } = await import(
  'data:text/javascript;base64,' + Buffer.from(outputText).toString('base64')
)

const turnId = '45384735-4a67-48bc-b31f-c0dac78e83eb'
const sessionId = 'a86800ad-71a5-44a6-804e-71f2b04a6d25'
const handlers = { onProgress() {}, onDelta() {} }
const answer = { requestId: 'request-id', turnId, sessionId, version: 1,
  answer: '选择注册事件。', citations: [], status: 'ANSWERED' }

test('004 MA stream sends a client turn key and expected version and returns the committed identity', async context => {
  const fetch = context.mock.method(globalThis, 'fetch', async (url, request) => {
    assert.equal(url, '/api/support/chat/stream')
    assert.equal(request.credentials, 'same-origin')
    return new Response('event: done\ndata: ' + JSON.stringify(answer) + '\n\n', {
      headers: { 'Content-Type': 'text/event-stream' },
    })
  })
  const signal = new AbortController().signal
  assert.deepEqual(await askStream('旅程如何触发？', undefined, signal, handlers, 'ma', { turnId, version: 0 }), answer)
  await askStream('旅程如何触发？', sessionId, signal, handlers, 'ma', { turnId, version: 1 })
  assert.deepEqual(fetch.mock.calls.map(call => JSON.parse(call.arguments[1].body)), [
    { question: '旅程如何触发？', agent: 'ma', turnId, version: 0 },
    { question: '旅程如何触发？', sessionId, agent: 'ma', turnId, version: 1 },
  ])
})

test('004 checks status after a conflict using only the original turn identifier', async context => {
  const running = { sessionId, turnId, version: 0, state: 'RUNNING' }
  const completed = { ...running, version: 1, state: 'COMPLETED' }
  const result = [Response.json({ message: '已受理' }, { status: 409 }),
    Response.json(running), Response.json(completed), Response.json({ sessionId, version: 1, turns: [answer] })]
  const fetch = context.mock.method(globalThis, 'fetch', async (_url, request) => {
    assert.equal(request.method, 'POST')
    assert.equal(request.credentials, 'same-origin')
    return result.shift()
  })
  await assert.rejects(askStream('旅程如何触发？', undefined, new AbortController().signal, handlers, 'ma', { turnId, version: 0 }),
    error => error instanceof ChatRequestError && error.status === 409)
  assert.deepEqual(await harnessApi.status(turnId), running)
  assert.deepEqual(await harnessApi.status(turnId), completed)
  assert.deepEqual(await harnessApi.detail(sessionId), { sessionId, version: 1, turns: [answer] })
  assert.deepEqual(fetch.mock.calls.slice(1).map(call => [call.arguments[0], JSON.parse(call.arguments[1].body)]), [
    ['/api/support/harness', { agent: 'ma', action: 'status', turnId }],
    ['/api/support/harness', { agent: 'ma', action: 'status', turnId }],
    ['/api/support/harness', { agent: 'ma', action: 'detail', sessionId }],
  ])
})

test('004 uses distinct server actions for listing, cancellation, and deletion', async context => {
  const cancelled = { sessionId, turnId, version: 0, state: 'CANCELLED' }
  const fetch = context.mock.method(globalThis, 'fetch', async (_url, request) => {
    const { action } = JSON.parse(request.body)
    return Response.json(action === 'cancel' ? cancelled : action === 'list' ? { items: [] } : {})
  })
  assert.deepEqual(await harnessApi.list(), { items: [] })
  assert.deepEqual(await harnessApi.cancel(turnId), cancelled)
  assert.deepEqual(await harnessApi.remove(sessionId), {})
  assert.deepEqual(fetch.mock.calls.map(call => JSON.parse(call.arguments[1].body)), [
    { agent: 'ma', action: 'list' },
    { agent: 'ma', action: 'cancel', turnId },
    { agent: 'ma', action: 'delete', sessionId },
  ])
})
