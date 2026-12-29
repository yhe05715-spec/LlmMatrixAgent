import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

async function loadTypeScript(path) {
  const source = await readFile(new URL(path, import.meta.url), 'utf8')
  const compiled = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  }).outputText
  return import('data:text/javascript;base64,' + Buffer.from(compiled).toString('base64'))
}

const { admin, AdminError, canRefreshUrl, externalSourceLink, isOfficialPage, isRunning, isSampleSource, secureLink } = await loadTypeScript('../src/api/admin.ts')
const { baseHref, readRoute } = await loadTypeScript('../src/routes.ts')
const baseId = '00000000-0000-0000-0000-000000000002'
const otherBaseId = '00000000-0000-0000-0000-000000000003'

test('uploads one file per request with the admin header and preserves the multipart boundary', async context => {
  const body = new FormData()
  body.append('file', new Blob(['# Test'], { type: 'text/markdown' }), 'test.md')
  body.append('title', 'Test')
  body.append('sourceUrl', 'https://docs.jiguang.cn/jpush')
  body.append('reimport', 'true')
  context.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/admin/documents')
    assert.equal(init.method, 'POST')
    assert.equal(init.headers['X-Matrix-UI'], 'admin')
    assert.equal(init.headers['Content-Type'], undefined)
    assert.equal(init.body.get('file').name, 'test.md')
    assert.equal(init.body.get('baseId'), baseId)
    assert.equal(init.body.get('reimport'), 'true')
    return Response.json({ jobId: 'job-1', status: 'PENDING' }, { status: 202 })
  })
  assert.equal((await admin.upload(baseId, body)).jobId, 'job-1')
})

test('distinguishes normal empty retrieval from failure including its request ID', async context => {
  const response = { items: [], latencyMs: 0, stageMs: {} }
  const fetch = context.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/admin/retrieval-tests')
    assert.deepEqual(JSON.parse(init.body), { query: 'registration_id', mode: 'HYBRID', topK: 5, baseIds: [baseId, otherBaseId] })
    return Response.json(response)
  })
  assert.deepEqual(await admin.retrieval([baseId, otherBaseId], 'registration_id', 'HYBRID', 5), response)
  fetch.mock.mockImplementation(async () => Response.json(
    { message: '检索失败', code: 'UNAVAILABLE', requestId: 'request-1' }, { status: 503 },
  ))
  await assert.rejects(admin.retrieval([baseId], 'registration_id', 'HYBRID', 5), /检索失败.*UNAVAILABLE.*request-1/)
})

test('scopes each document and job read or mutation to its selected base', async context => {
  const requests = []
  context.mock.method(globalThis, 'fetch', async (url, init) => {
    const parsed = new URL(url, 'http://localhost')
    assert.equal(parsed.searchParams.get('baseId'), baseId)
    requests.push([parsed.pathname, init.method ?? 'GET', parsed.searchParams.get('page')])
    return Response.json({})
  })
  await admin.documents(baseId, 2, 10)
  await admin.document(baseId, 'doc')
  await admin.chunks(baseId, 'doc', 1, 10)
  await admin.job(baseId, 'job')
  await admin.retry(baseId, 'job')
  await admin.offline(baseId, 'doc')
  assert.deepEqual(requests, [
    ['/api/admin/documents', 'GET', '2'],
    ['/api/admin/documents/doc', 'GET', null],
    ['/api/admin/documents/doc/chunks', 'GET', '1'],
    ['/api/admin/jobs/job', 'GET', null],
    ['/api/admin/jobs/job/retry', 'POST', null],
    ['/api/admin/documents/doc/offline', 'POST', null],
  ])
})

test('sends catalog revisions and preserves conflicts for the editor to reload', async context => {
  const payload = { name: '旅程', description: '', status: 'DISABLED', revision: 4 }
  const fetch = context.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/admin/bases/' + baseId)
    assert.equal(init.method, 'PUT')
    assert.deepEqual(JSON.parse(init.body), payload)
    return Response.json({ code: 'STATE_CONFLICT', message: '修订冲突', requestId: 'revision-1' }, { status: 409 })
  })
  await assert.rejects(admin.editBase(baseId, payload), error =>
    error instanceof AdminError && error.status === 409 && error.message.includes('revision-1'))
  fetch.mock.mockImplementation(async (url, init) => {
    assert.equal(url, '/api/admin/applications/app-1/bases')
    assert.equal(init.method, 'PUT')
    assert.deepEqual(JSON.parse(init.body), { revision: 8, baseIds: [] })
    return Response.json({ id: 'app-1', baseIds: [] })
  })
  assert.deepEqual((await admin.replaceBindings('app-1', { revision: 8, baseIds: [] })).baseIds, [])
})

test('submits the selected base and explicit reimport flag for each official page', async context => {
  const url = 'https://www.engagelab.com/zh_CN/docs/marketing-automation/guide'
  assert.equal(isOfficialPage(url), true)
  assert.equal(isOfficialPage('https://www.engagelab.com/docs/marketing-automation/guide#section'), true)
  assert.equal(isOfficialPage('https://www.engagelab.com/docs/marketing-automation/'), false)
  assert.equal(isOfficialPage('https://unrelated.example/docs/marketing-automation/guide'), false)
  assert.equal(isOfficialPage(url + '?tracking=test'), false)
  assert.equal(canRefreshUrl({ sourceUrl: url, platform: 'ALL', appliesTo: 'ALL' }), true)
  assert.equal(canRefreshUrl({ sourceUrl: url, platform: 'Android' }), false)
  const payloads = []
  context.mock.method(globalThis, 'fetch', async (path, init) => {
    assert.equal(path, '/api/admin/imports/url')
    assert.equal(init.method, 'POST')
    payloads.push(JSON.parse(init.body))
    return Response.json({ jobId: 'url-1' }, { status: 202 })
  })
  await admin.importUrl(baseId, url, false)
  await admin.importUrl(baseId, url, true)
  assert.deepEqual(payloads, [{ baseId, url, reimport: false }, { baseId, url, reimport: true }])
})

test('resolves deep links by base and rejects document IDs outside the document tab', () => {
  assert.deepEqual(readRoute('#/bases'), { page: 'bases' })
  assert.deepEqual(readRoute(baseHref(baseId, 'documents', otherBaseId)), {
    page: 'base', baseId, tab: 'documents', documentId: otherBaseId,
  })
  assert.equal(readRoute(baseHref(baseId, 'settings', otherBaseId)).page, 'missing')
  assert.equal(readRoute('#/bases/unknown/documents').page, 'missing')
})

test('only active ingestion stages are polled and output links require credential-free HTTPS', () => {
  assert.equal(isRunning('EMBEDDING'), true)
  assert.equal(isRunning('FAILED'), false)
  assert.equal(isRunning('SUPERSEDED'), false)
  assert.equal(secureLink('javascript:alert(1)'), undefined)
  assert.equal(secureLink('https://name:password@example.invalid'), undefined)
  assert.equal(secureLink('https://docs.jiguang.cn/jpush#section'), 'https://docs.jiguang.cn/jpush#section')
})


test('accepts sample source identifiers for upload but never makes them outgoing links', () => {
  const sample = 'https://example.invalid/jpush-eval/v1/01-devices.md'
  const official = 'https://docs.jiguang.cn/jpush#section'
  assert.equal(secureLink(sample), sample)
  assert.equal(isSampleSource(sample), true)
  assert.equal(isSampleSource('https://EXAMPLE.INVALID./fixture.md'), true)
  assert.equal(isSampleSource('https://docs.jiguang.cn/example.invalid'), false)
  assert.equal(externalSourceLink(sample), undefined)
  assert.equal(externalSourceLink(official), official)
  assert.equal(externalSourceLink('javascript:alert(1)'), undefined)
})
