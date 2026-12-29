import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/chat.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { askStream, ChatRequestError, ChatStreamError } = await import(
  'data:text/javascript;base64,' + Buffer.from(outputText).toString('base64')
)

const encoder = new TextEncoder()
const answer = {
  answer: '使用注册事件。 [1]',
  sessionId: 'ma-session',
  requestId: 'ma-request',
  status: 'ANSWERED',
  citations: [{
    chunkId: 'event-chunk', versionId: 'v1', title: '事件管理', section: '注册事件',
    baseName: '用户与事件', sourceUrl: 'https://www.engagelab.com/docs/marketing-automation/events',
  }],
}

function event(name, data, eol = '\n') {
  return `event: ${name}${eol}data: ${JSON.stringify(data)}${eol}${eol}`
}

function streamResponse(body) {
  return new Response(body, { headers: { 'Content-Type': 'text/event-stream; charset=UTF-8', 'X-Request-Id': 'header-id' } })
}

function ask(handlers = {}, signal = new AbortController().signal) {
  return askStream('怎么触发旅程？', 'earlier-session', signal, {
    onProgress: handlers.onProgress ?? (() => {}),
    onDelta: handlers.onDelta ?? (() => {}),
  }, 'ma')
}

test('publishes live events and UTF-8 deltas from split chunks before the full answer', { timeout: 3000 }, async context => {
  let controller
  let canceled = false
  const stream = new ReadableStream({
    start(value) { controller = value },
    cancel() { canceled = true },
  })
  context.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/support/chat/stream')
    assert.equal(init.method, 'POST')
    assert.equal(init.credentials, 'same-origin')
    assert.deepEqual(init.headers, { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/json' })
    assert.deepEqual(JSON.parse(init.body), { question: '怎么触发旅程？', sessionId: 'earlier-session', agent: 'ma' })
    return streamResponse(stream)
  })

  const progress = { stage: 'retrieve', message: '找到公开资料', elapsedMs: 83, query: '触发旅程',
    hits: [{ baseName: '用户与事件', section: '注册事件' }] }
  let receiveProgress
  let receiveDelta
  const firstProgress = new Promise(resolve => { receiveProgress = resolve })
  const firstDelta = new Promise(resolve => { receiveDelta = resolve })
  const completion = ask({ onProgress: receiveProgress, onDelta: receiveDelta })
  const live = ': heartbeat\r\n\r\n' + event('progress', { ...progress, privateDetail: 'ignore' }, '\r\n')
    + 'event: unknown\ndata: ignored\n\n'
    + 'event: delta\rdata: {\rdata: "text":"使用注册事件。 [1]"}\r\r'
  for (const byte of encoder.encode(live)) controller.enqueue(Uint8Array.of(byte))
  assert.deepEqual(await firstProgress, progress)
  assert.equal(await firstDelta, answer.answer)
  controller.enqueue(encoder.encode(event('done', answer)))
  assert.deepEqual(await completion, answer)
  assert.equal(canceled, true)
})

test('handles terminal SSE error after a partial response', async context => {
  context.mock.method(globalThis, 'fetch', async () => streamResponse(
    event('delta', { text: '当前片段' })
    + event('error', { code: 'UPSTREAM_UNAVAILABLE', message: '上游服务暂不可用。', requestId: 'stream-id' }),
  ))
  const deltas = []
  await assert.rejects(ask({ onDelta: text => deltas.push(text) }), error =>
    error instanceof ChatStreamError && error.code === 'UPSTREAM_UNAVAILABLE'
    && error.message === '上游服务暂不可用。' && error.requestId === 'stream-id')
  assert.deepEqual(deltas, ['当前片段'])
})

test('EOF after a completion stage or a truncated done does not complete the reply', async context => {
  const fetch = context.mock.method(globalThis, 'fetch', async () => streamResponse(
    event('progress', { stage: 'complete', message: '已完成复核', elapsedMs: 950 })
    + event('delta', { text: answer.answer }),
  ))
  const interrupted = error => error instanceof ChatStreamError && error.requestId === 'header-id'
  await assert.rejects(ask(), interrupted)
  fetch.mock.mockImplementation(async () => streamResponse(event('done', answer).trimEnd()))
  await assert.rejects(ask(), interrupted)
  fetch.mock.mockImplementation(async () => streamResponse(event('done', { sessionId: 'fake-success' })))
  await assert.rejects(ask(), interrupted)
})

test('translates broken SSE transport after a verified delta to an interrupted reply with request ID', async context => {
  let controller
  const stream = new ReadableStream({ start(value) { controller = value } })
  context.mock.method(globalThis, 'fetch', async () => streamResponse(stream))
  controller.enqueue(encoder.encode(event('delta', { text: '首段' })))
  await assert.rejects(ask({ onDelta: () => controller.error(new TypeError('broken transport')) }),
    error => error instanceof ChatStreamError && error.requestId === 'header-id')
})

test('passes through the abort signal and propagates the cancellation reason', { timeout: 3000 }, async context => {
  const abort = new AbortController()
  context.mock.method(globalThis, 'fetch', async (_url, { signal }) => {
    assert.equal(signal, abort.signal)
    return streamResponse(new ReadableStream({
      start(controller) {
        signal.addEventListener('abort', () => controller.error(signal.reason))
        controller.enqueue(encoder.encode(event('delta', { text: '首段' }) + event('done', answer)))
      },
    }))
  })
  await assert.rejects(ask({ onDelta: () => abort.abort() }, abort.signal), error => error.name === 'AbortError')
})

test('keeps HTTP errors and structured fallback answers before the stream starts', async context => {
  const fetch = context.mock.method(globalThis, 'fetch', async () => Response.json(
    { message: '请求过于频繁', requestId: 'limit-id' }, { status: 429, headers: { 'Retry-After': '5' } },
  ))
  await assert.rejects(ask(), error => error instanceof ChatRequestError && error.status === 429
    && error.requestId === 'limit-id' && error.retryAfter === 5 && error.message === '请求过于频繁')

  const fallback = { ...answer, status: 'TEMPORARILY_UNAVAILABLE' }
  fetch.mock.mockImplementation(async () => Response.json(fallback, { status: 503 }))
  assert.deepEqual(await ask(), fallback)

  fetch.mock.mockImplementation(async () => Response.json(answer))
  await assert.rejects(ask(), ChatStreamError)
})
