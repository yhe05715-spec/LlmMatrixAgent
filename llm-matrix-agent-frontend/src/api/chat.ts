export type AnswerStatus =
  | 'ANSWERED'
  | 'CLARIFICATION_REQUIRED'
  | 'INSUFFICIENT_EVIDENCE'
  | 'RESTRICTED'
  | 'TEMPORARILY_UNAVAILABLE'

export interface Citation {
  chunkId: string
  versionId: string
  title: string
  section: string
  sourceUrl: string
  baseId?: string
  baseName?: string
}

export interface ChatAnswer {
  requestId: string
  sessionId?: string | null
  turnId?: string
  version?: number
  answer: string
  citations: Citation[]
  status: AnswerStatus
}

interface ErrorBody {
  code?: string
  message?: string
  requestId?: string
}

const progressStages = ['accepted', 'plan', 'retrieve', 'rank', 'check', 'generate', 'retry', 'verify', 'complete', 'decline'] as const
export type ChatStage = typeof progressStages[number]

export interface ChatProgress {
  stage: ChatStage
  message: string
  elapsedMs: number
  query?: string
  hits?: { baseName: string; section: string }[]
}

interface StreamHandlers {
  onProgress: (progress: ChatProgress) => void
  onDelta: (text: string) => void
}

export class ChatRequestError extends Error {
  constructor(
    readonly status: number,
    readonly requestId: string | undefined,
    readonly retryAfter: number | undefined,
    message: string,
  ) {
    super(message)
  }
}

export class ChatStreamError extends Error {
  constructor(message: string, readonly requestId?: string, readonly code?: string) {
    super(message)
  }
}

function chatRequest(question: string, sessionId: string | undefined, signal: AbortSignal, agent: 'jpush' | 'ma'): RequestInit {
  return {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ question, sessionId, agent: agent === 'ma' ? agent : undefined }),
    signal,
  }
}

export async function ask(question: string, sessionId: string | undefined, signal: AbortSignal, agent: 'jpush' | 'ma' = 'jpush'): Promise<ChatAnswer> {
  return readChatResponse(await fetch('/api/support/chat', chatRequest(question, sessionId, signal, agent)))
}

async function readChatResponse(response: Response): Promise<ChatAnswer> {
  const body: (ChatAnswer | ErrorBody) | null = await response.json().catch(() => null)
  const requestId = body?.requestId ?? response.headers.get('X-Request-Id') ?? undefined

  if ((response.ok || response.status === 503) && body && 'status' in body
    && typeof body.answer === 'string' && Array.isArray(body.citations)) {
    return { ...body, requestId: body.requestId ?? requestId ?? '' }
  }

  const retryHeader = response.headers.get('Retry-After')
  const retryAfter = retryHeader && /^\d+$/.test(retryHeader) ? Number(retryHeader) : undefined
  const message = body && 'message' in body ? body.message : undefined
  throw new ChatRequestError(response.status, requestId, retryAfter, message ?? '暂时无法连接客服服务。')
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export function parseProgress(body: Record<string, unknown>): ChatProgress | undefined {
  const { stage, message, elapsedMs, query, hits } = body
  if (!progressStages.includes(stage as ChatStage) || typeof message !== 'string'
    || typeof elapsedMs !== 'number' || !Number.isFinite(elapsedMs) || elapsedMs < 0) return
  return {
    stage: stage as ChatStage,
    message,
    elapsedMs,
    query: typeof query === 'string' ? query : undefined,
    hits: Array.isArray(hits) ? hits.flatMap(hit =>
      isRecord(hit) && typeof hit.baseName === 'string' && typeof hit.section === 'string'
        ? [{ baseName: hit.baseName, section: hit.section }]
        : []) : undefined,
  }
}

const answerStatuses: AnswerStatus[] = [
  'ANSWERED', 'CLARIFICATION_REQUIRED', 'INSUFFICIENT_EVIDENCE', 'RESTRICTED', 'TEMPORARILY_UNAVAILABLE',
]

export function isChatAnswer(body: Record<string, unknown>): body is Record<string, unknown> & ChatAnswer {
  return typeof body.requestId === 'string' && typeof body.answer === 'string'
    && Array.isArray(body.citations) && answerStatuses.includes(body.status as AnswerStatus)
    && (body.sessionId == null || typeof body.sessionId === 'string')
}

async function* readEvents(stream: ReadableStream<Uint8Array>, signal: AbortSignal) {
  const reader = stream.getReader()
  const decoder = new TextDecoder()
  let pending = ''
  let skipLeadingLf = false
  let event = ''
  let data: string[] = []
  try {
    while (true) {
      signal.throwIfAborted()
      const chunk = await reader.read()
      signal.throwIfAborted()
      let decoded = decoder.decode(chunk.value, { stream: !chunk.done })
      if (skipLeadingLf && decoded) {
        if (decoded.startsWith('\n')) decoded = decoded.slice(1)
        skipLeadingLf = false
      }
      pending += decoded

      let lineEnd = pending.search(/[\r\n]/)
      while (lineEnd >= 0) {
        const cr = pending[lineEnd] === '\r'
        skipLeadingLf = cr && lineEnd === pending.length - 1
        const line = pending.slice(0, lineEnd)
        const newlineLength = cr && pending[lineEnd + 1] === '\n' ? 2 : 1
        pending = pending.slice(lineEnd + newlineLength)
        if (!line) {
          if (data.length) yield { event, data: data.join('\n') }
          event = ''
          data = []
        } else {
          const separator = line.indexOf(':')
          const field = separator < 0 ? line : line.slice(0, separator)
          const value = separator < 0 ? '' : line.slice(separator + 1).replace(/^ /, '')
          if (field === 'event') event = value
          if (field === 'data') data.push(value)
        }
        lineEnd = pending.search(/[\r\n]/)
      }
      if (chunk.done) return
    }
  } finally {
    void reader.cancel().catch(() => {})
    reader.releaseLock()
  }
}

export async function askStream(
  question: string,
  sessionId: string | undefined,
  signal: AbortSignal,
  handlers: StreamHandlers,
  agent: 'jpush' | 'ma' = 'jpush',
  harness?: { turnId: string; version: number },
): Promise<ChatAnswer> {
  const request = chatRequest(question, sessionId, signal, agent)
  const response = await fetch('/api/support/chat/stream', {
    ...request,
    ...(harness && agent === 'ma' ? { body: JSON.stringify({ question, sessionId, agent, ...harness }) } : {}),
    headers: { ...request.headers, Accept: 'text/event-stream, application/json' },
  })
  if (!response.ok) return readChatResponse(response)

  const requestId = response.headers.get('X-Request-Id') ?? undefined
  const interrupted = () => new ChatStreamError('回复连接已中断，请重新发送。', requestId)
  const contentType = response.headers.get('Content-Type')?.split(';', 1)[0].trim().toLowerCase()
  if (contentType !== 'text/event-stream' || !response.body) throw interrupted()

  try {
    for await (const frame of readEvents(response.body, signal)) {
      signal.throwIfAborted()
      if (!['progress', 'delta', 'done', 'error'].includes(frame.event)) continue
      const body: unknown = JSON.parse(frame.data)
      if (!isRecord(body)) throw interrupted()
      if (frame.event === 'progress') {
        const progress = parseProgress(body)
        if (progress) handlers.onProgress(progress)
      } else if (frame.event === 'delta' && typeof body.text === 'string') {
        handlers.onDelta(body.text)
      } else if (frame.event === 'done' && isChatAnswer(body)) {
        return body
      } else if (frame.event === 'error') {
        throw new ChatStreamError(
          typeof body.message === 'string' && body.message ? body.message : '客服服务暂时不可用，请重新发送。',
          typeof body.requestId === 'string' ? body.requestId : requestId,
          typeof body.code === 'string' ? body.code : undefined,
        )
      } else {
        throw interrupted()
      }
    }
  } catch (error) {
    if (signal.aborted || error instanceof ChatStreamError) throw error
    throw interrupted()
  }
  throw interrupted()
}

export interface HarnessSession {
  sessionId: string
  title: string
  updated: number
  version: number
  count: number
  activeTurnId?: string
}

export interface HarnessDetail {
  sessionId: string
  version: number
  activeTurnId?: string
  turns: { turnId: string; question: string; answer: ChatAnswer; progress: ChatProgress[] }[]
}

export interface HarnessRun {
  sessionId: string
  turnId: string
  state: 'RUNNING' | 'COMPLETED' | 'CANCELLED' | 'FAILED' | 'INTERRUPTED'
  version: number
}

type HarnessAction =
  | { action: 'list' }
  | { action: 'detail' | 'delete'; sessionId: string }
  | { action: 'status' | 'cancel'; turnId: string }

async function harnessRequest<T>(action: HarnessAction, signal?: AbortSignal): Promise<T> {
  const timeout = AbortSignal.timeout(5000)
  const response = await fetch('/api/support/harness', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ agent: 'ma', ...action }),
    signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
  })
  const body = await response.json().catch(() => null)
  if (!response.ok) {
    throw new ChatRequestError(response.status, body?.requestId, undefined, body?.message ?? '无法读取会话状态。')
  }
  return body as T
}

export const harnessApi = {
  list: (signal?: AbortSignal) => harnessRequest<{ items: HarnessSession[] }>({ action: 'list' }, signal),
  detail: (sessionId: string, signal?: AbortSignal) => harnessRequest<HarnessDetail>({ action: 'detail', sessionId }, signal),
  remove: (sessionId: string) => harnessRequest<unknown>({ action: 'delete', sessionId }),
  status: (turnId: string, signal?: AbortSignal) => harnessRequest<HarnessRun>({ action: 'status', turnId }, signal),
  cancel: (turnId: string) => harnessRequest<HarnessRun>({ action: 'cancel', turnId }),
}

export function safeCitationUrl(source: string): string | undefined {
  try {
    const url = new URL(source)
    if (url.protocol === 'https:' && !url.username && !url.password) return url.href
  } catch {
    return undefined
  }
}
