import type { RecordFilter } from '../diagnosticRelationships'
export type JobStatus = 'PENDING' | 'PARSING' | 'EMBEDDING' | 'PUBLISHING' | 'SUCCEEDED' | 'FAILED' | 'SUPERSEDED'
export type DocumentState = 'INACTIVE' | 'ACTIVE' | 'OFFLINE'
export type RetrievalMode = 'VECTOR' | 'IDENTIFIER' | 'HYBRID'
export type BaseStatus = 'ENABLED' | 'DISABLED' | 'ARCHIVED'

export interface KnowledgeBase {
  id: string
  code: string
  name: string
  description: string
  status: BaseStatus
  revision: number
  documentCount: number
  applicationCount: number
}

export interface ApplicationCredential {
  id: string
  label: string
  createdAt: string
  revokedAt?: string
}

export interface IssuedApplicationCredential {
  credential: ApplicationCredential
  secret: string
}

export interface Application {
  id: string
  code: string
  name: string
  enabled: boolean
  revision: number
  baseIds: string[]
  effectiveBaseIds: string[]
}

export interface Job {
  jobId: string
  documentId: string
  versionId: string
  status: JobStatus
  errorCode?: string
}

export interface KnowledgeDocument {
  baseId: string
  documentId: string
  title: string
  sourceUrl: string
  platform?: string
  appliesTo?: string
  state: DocumentState
  activeVersionId?: string
  latestJob: Job
}

export interface Page<T> {
  items: T[]
  total: number
}

export interface DocumentDetail {
  document: KnowledgeDocument
  rawContent?: string
}

interface Evidence {
  chunkId: string
  versionId: string
  title: string
  section: string
  sourceUrl: string
  content: string
}

export interface Chunk extends Evidence {
  baseId: string
  ordinal: number
  embeddingText: string
}

export interface RetrievalMatch extends Evidence {
  baseId: string
  baseName: string
  rank: number
  reason: string
  distance?: number
  matchedIds?: string[]
  vectorRank?: number
  identifierRank?: number
  rrf?: number
}

export interface RetrievalResult {
  items: RetrievalMatch[]
  latencyMs: number
  stageMs: Record<string, number>
}

export const jobLabels: Record<JobStatus, string> = {
  PENDING: '排队中',
  PARSING: '解析中',
  EMBEDDING: '向量化中',
  PUBLISHING: '发布中',
  SUCCEEDED: '成功',
  FAILED: '失败',
  SUPERSEDED: '已被替换',
}
export const documentLabels: Record<DocumentState, string> = {
  INACTIVE: '未生效',
  ACTIVE: '已生效',
  OFFLINE: '已下架',
}
export const baseLabels: Record<BaseStatus, string> = {
  ENABLED: '启用',
  DISABLED: '停用',
  ARCHIVED: '已归档',
}

export function isRunning(status: JobStatus) {
  return status === 'PENDING' || status === 'PARSING' || status === 'EMBEDDING' || status === 'PUBLISHING'
}

export function secureLink(value: string): string | undefined {
  try {
    const url = new URL(value)
    if (url.protocol === 'https:' && !url.username && !url.password) return url.href
  } catch {
    return undefined
  }
}

export function isSampleSource(value: string): boolean {
  const href = secureLink(value)
  return href !== undefined && new URL(href).hostname.replace(/\.$/, '') === 'example.invalid'
}

export function externalSourceLink(value: string): string | undefined {
  return isSampleSource(value) ? undefined : secureLink(value)
}

export function isOfficialPage(value: string): boolean {
  try {
    const url = new URL(value)
    return url.protocol === 'https:' && url.hostname === 'www.engagelab.com' && !url.port
      && !url.username && !url.password && !url.search
      && /^\/(?:zh_CN\/)?docs\/marketing-automation\/.+/.test(url.pathname)
  } catch {
    return false
  }
}

export function canRefreshUrl(document: KnowledgeDocument): boolean {
  return isOfficialPage(document.sourceUrl) && (!document.platform || document.platform === 'ALL')
    && (!document.appliesTo || document.appliesTo === 'ALL')
}

export class AdminError extends Error {
  constructor(message: string, public readonly status: number) {
    super(message)
  }
}

export async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch('/api/admin' + path, {
      ...init,
      credentials: 'same-origin',
      signal: AbortSignal.timeout(65_000),
      headers: { 'X-Matrix-UI': 'admin', ...init.headers },
    })
  } catch {
    throw new Error('暂时无法连接中台，请确认服务已启动后重试。')
  }

  const value = await response.json().catch(() => null)
  if (!response.ok || !value) {
    const requestId = value?.requestId ?? response.headers.get('X-Request-Id')
    const fallback = response.status >= 500 ? '中台服务暂不可用。' : '中台返回了无法读取的响应。'
    throw new AdminError([value?.message ?? fallback, value?.code, requestId && '关联号 ' + requestId].filter(Boolean).join(' · '), response.status)
  }
  return value as T
}

function json(method: 'POST' | 'PUT', payload: object): RequestInit {
  return { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload) }
}

function scoped(path: string, baseId: string, pagination?: { page: number; size: number }): string {
  const query = new URLSearchParams({ baseId })
  if (pagination) {
    query.set('page', String(pagination.page))
    query.set('size', String(pagination.size))
  }
  return path + '?' + query
}

export type DiagnosticRow = Record<string, unknown>
export interface DiagnosticCall extends DiagnosticRow {
  trace_id: string
  job_id?: string
  model: string
  status: string
  purpose: string
  latency_ms: number
  input_tokens?: number
  output_tokens?: number
}
export interface DiagnosticTable {
  name: string
  dataAvailable: boolean
  columns: { name: string; type: string; notNull: boolean }[]
  keys: { kind: string; definition: string; target?: string; name?: string; sourceColumns?: string[]; targetColumns?: string[] }[]
}
export interface DiagnosticTablePage {
  page: number
  size: number
  hasNext: boolean
  columns: { name: string; note: string }[]
  rows: DiagnosticRow[]
}

export type EvaluationCase = 'translate' | 'clarify' | 'followup' | 'research'
export interface EvaluationRow {
  engine: 'java' | 'dsh'
  case: EvaluationCase
  trace?: string
  error?: 'failed'
  passed: boolean
  complete?: boolean
  selection?: boolean
  dispatch?: boolean
  same_model?: boolean
  proposed?: string[]
  tools?: string[]
  success?: boolean[]
  checks?: Record<string,boolean>
  ms?: number
  input?: number
  output?: number
  rounds?: number
}
export interface EvaluationReport {
  id: 'baseline' | 'weather'
  status: 'ready' | 'partial' | 'missing' | 'invalid'
  started?: string
  cases?: EvaluationCase[]
  rows?: EvaluationRow[]
}

export const developer = {
  evaluations: () => request<{reports: EvaluationReport[]}>('/developer/evaluations'),
  status: () => request<{ enabled: boolean }>('/developer/status'),
  recent: () => request<{ runs: DiagnosticRow[]; jobs: DiagnosticRow[] }>('/developer/recent'),
  trace: (id: string) => request<{ id: string; runs: DiagnosticRow[]; calls: DiagnosticCall[] }>('/developer/traces/' + encodeURIComponent(id)),
  session: (id: string) => request<{ session: DiagnosticRow; runs: DiagnosticRow[] }>('/developer/sessions/' + encodeURIComponent(id)),
  job: (id: string) => request<{ job: DiagnosticRow; stages: DiagnosticRow[]; calls: DiagnosticCall[] }>('/developer/jobs/' + encodeURIComponent(id)),
  schema: () => request<DiagnosticTable[]>('/developer/schema'),
  tableRows: (table: string, page: number, size: number, filters: RecordFilter[] = []) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    for (const filter of filters) params.append('match', filter.field + ':' + filter.value)
    return request<DiagnosticTablePage>('/developer/schema/' + encodeURIComponent(table) + '/rows?' + params)
  },
  models: () => request<{ days: number; totals: DiagnosticRow[]; calls: DiagnosticCall[] }>('/developer/models'),
}

function credentialAction(id: string, credential: string, action: 'rotate' | 'revoke') {
  return '/applications/' + encodeURIComponent(id) + '/credentials/' + encodeURIComponent(credential) + '/' + action
}

export const admin = {
  bases: () => request<KnowledgeBase[]>('/bases'),
  createBase: (payload: Pick<KnowledgeBase, 'code' | 'name' | 'description'>) =>
    request<KnowledgeBase>('/bases', json('POST', payload)),
  editBase: (id: string, payload: Pick<KnowledgeBase, 'name' | 'description' | 'status' | 'revision'>) =>
    request<KnowledgeBase>('/bases/' + encodeURIComponent(id), json('PUT', payload)),
  applications: () => request<Application[]>('/applications'),
  createApplication: (payload: { code: string; name: string }) =>
    request<Application>('/applications', json('POST', payload)),
  setApplicationStatus: (id: string, payload: { revision: number; enabled: boolean }) =>
    request<Application>('/applications/' + encodeURIComponent(id) + '/status', json('PUT', payload)),
  applicationCredentials: (id: string) =>
    request<ApplicationCredential[]>('/applications/' + encodeURIComponent(id) + '/credentials'),
  issueApplicationCredential: (id: string, label: string) =>
    request<IssuedApplicationCredential>('/applications/' + encodeURIComponent(id) + '/credentials', json('POST', { label })),
  rotateApplicationCredential: (id: string, credential: string) =>
    request<IssuedApplicationCredential>(credentialAction(id, credential, 'rotate'), { method: 'POST' }),
  revokeApplicationCredential: (id: string, credential: string) =>
    request<ApplicationCredential>(credentialAction(id, credential, 'revoke'), { method: 'POST' }),
  replaceBindings: (id: string, payload: Pick<Application, 'revision' | 'baseIds'>) =>
    request<Application>('/applications/' + encodeURIComponent(id) + '/bases', json('PUT', payload)),
  documents: (baseId: string, page: number, size: number) =>
    request<Page<KnowledgeDocument>>(scoped('/documents', baseId, { page, size })),
  document: (baseId: string, id: string) => request<DocumentDetail>(scoped('/documents/' + encodeURIComponent(id), baseId)),
  chunks: (baseId: string, id: string, page: number, size: number) =>
    request<Page<Chunk>>(scoped('/documents/' + encodeURIComponent(id) + '/chunks', baseId, { page, size })),
  upload: (baseId: string, body: FormData) => {
    body.set('baseId', baseId)
    return request<Job>('/documents', { method: 'POST', body })
  },
  importUrl: (baseId: string, url: string, reimport: boolean) =>
    request<Job>('/imports/url', json('POST', { baseId, url, reimport })),
  job: (baseId: string, id: string) => request<Job>(scoped('/jobs/' + encodeURIComponent(id), baseId)),
  retry: (baseId: string, id: string) => request<Job>(scoped('/jobs/' + encodeURIComponent(id) + '/retry', baseId), { method: 'POST' }),
  offline: (baseId: string, id: string) =>
    request<KnowledgeDocument>(scoped('/documents/' + encodeURIComponent(id) + '/offline', baseId), { method: 'POST' }),
  retrieval: (baseIds: string[], query: string, mode: RetrievalMode, topK: number) =>
    request<RetrievalResult>('/retrieval-tests', json('POST', { query, mode, topK, baseIds })),
}

export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : '请求失败，请重试。'
}
