import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/chat.ts', import.meta.url), 'utf8')
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
}).outputText
const { ask, ChatRequestError, safeCitationUrl } = await import('data:text/javascript;base64,' + Buffer.from(compiled).toString('base64'))

test('first question omits the session ID and follow-up uses the server session with same-origin credentials', async context => {
  const questions = []
  context.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/support/chat')
    assert.equal(init.credentials, 'same-origin')
    questions.push(JSON.parse(init.body))
    return Response.json({ answer: '请补充平台。', status: 'CLARIFICATION_REQUIRED', sessionId: 'current', citations: [] }, {
      headers: { 'X-Request-Id': 'request-1' },
    })
  })
  const signal = new AbortController().signal
  const answer = await ask('如何推送？', undefined, signal)
  assert.equal(answer.requestId, 'request-1')
  await ask('Server', answer.sessionId, signal)
  assert.deepEqual(questions, [{ question: '如何推送？' }, { question: 'Server', sessionId: 'current' }])
})

test('answers preserve 503 fallback sources and report the 429 retry interval', async context => {
  const citation = { chunkId: 'chunk-1', versionId: 'v3', title: '推送 API', section: '目标', sourceUrl: 'https://docs.jiguang.cn/jpush' }
  const fetch = context.mock.method(globalThis, 'fetch', async () => Response.json({
    answer: '暂时不可用。', status: 'TEMPORARILY_UNAVAILABLE', citations: [citation], requestId: 'req-503',
  }, { status: 503 }))
  const signal = new AbortController().signal
  const unavailable = await ask('如何推送？', undefined, signal)
  assert.equal(unavailable.status, 'TEMPORARILY_UNAVAILABLE')
  assert.deepEqual(unavailable.citations, [citation])
  fetch.mock.mockImplementation(async () => Response.json(
    { message: '请求受限', requestId: 'req-429' }, { status: 429, headers: { 'Retry-After': '5' } },
  ))
  await assert.rejects(ask('如何推送？', undefined, signal), error =>
    error instanceof ChatRequestError && error.status === 429 && error.retryAfter === 5 && error.requestId === 'req-429')
})

test('citation links require credential-free HTTPS', () => {
  assert.equal(safeCitationUrl('javascript:alert(1)'), undefined)
  assert.equal(safeCitationUrl('https://name:password@example.invalid'), undefined)
  assert.equal(safeCitationUrl('https://docs.jiguang.cn/jpush#section'), 'https://docs.jiguang.cn/jpush#section')
})

test('MA uses its own agent alias and preserves library labels on answer sources', async context => {
  const requests = []
  context.mock.method(globalThis, 'fetch', async (_url, init) => {
    requests.push(JSON.parse(init.body))
    return Response.json({
      answer: 'Use a registration event. [1]', requestId: 'ma-demo', sessionId: 'ma-session', status: 'ANSWERED',
      citations: [{
        chunkId: 'chunk-1', versionId: 'version-1', title: 'Events', section: 'Registration',
        sourceUrl: 'https://www.engagelab.com/docs/marketing-automation/console/data-management/event',
        baseName: '用户与事件',
      }],
    })
  })
  const signal = new AbortController().signal
  const first = await ask('How do I start a journey?', undefined, signal, 'ma')
  await ask('Can I use a registration event?', first.sessionId, signal, 'ma')
  assert.equal(first.citations[0].baseName, '用户与事件')
  assert.deepEqual(requests, [
    { question: 'How do I start a journey?', agent: 'ma' },
    { question: 'Can I use a registration event?', sessionId: 'ma-session', agent: 'ma' },
  ])
})
