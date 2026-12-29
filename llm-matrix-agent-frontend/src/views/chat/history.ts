import { isChatAnswer, parseProgress, type ChatAnswer, type ChatProgress } from '../../api/chat'
import type { AgentAlias } from './agents'

export interface SavedTurn {
  question: string
  answer: ChatAnswer
  progress: ChatProgress[]
}
export interface Conversation {
  id: string
  updated: number
  session?: string
  turns: SavedTurn[]
}

const prefix = 'matrix.history.v1.'
const ttl = 30 * 86400000
let owner = ''

export async function initializeHistory() {
  async function open() {
    const response = await fetch('/api/support/visitor', {
      method: 'POST', credentials: 'same-origin', signal: AbortSignal.timeout(5000),
    })
    if (!response.ok) return
    const { visitorId } = await response.json()
    if (typeof visitorId !== 'string' || !/^[a-f0-9-]{36}$/.test(visitorId)) return
    const namespace = prefix + visitorId + '.'
    // A replaced or cleared visitor cookie must not expose the previous visitor's chats.
    for (const key of Object.keys(localStorage)) {
      if (key.startsWith(prefix) && !key.startsWith(namespace)) localStorage.removeItem(key)
    }
    localStorage.setItem(namespace + 'ready', '1')
    owner = namespace
  }
  try {
    if (navigator.locks) await navigator.locks.request('matrix-visitor', open)
    else await open()
  } catch { /* Chat remains available without browser storage. */ }
}

export function available() { return !!owner }
export function selectedAgent(): AgentAlias {
  try { if (owner && localStorage.getItem(owner + 'agent') === 'ma') return 'ma' } catch {}
  return 'jpush'
}
export function selectAgent(agent: AgentAlias) {
  try { if (owner) localStorage.setItem(owner + 'agent', agent) } catch {}
}

function decode(raw: string | null): Conversation | undefined {
  if (!raw) return
  try {
    const item = JSON.parse(raw)
    if (typeof item.id !== 'string' || typeof item.updated !== 'number' || Date.now() - item.updated > ttl
      || (item.session != null && typeof item.session !== 'string')
      || !Array.isArray(item.turns) || !item.turns.length) return
    for (const turn of item.turns) {
      if (typeof turn.question !== 'string' || !isChatAnswer(turn.answer)
        || !turn.answer.citations.every((c: Record<string, unknown>) =>
          ['chunkId', 'versionId', 'title', 'section', 'sourceUrl'].every(k => typeof c[k] === 'string'))) return
      turn.progress = turn.progress.map(parseProgress).filter(Boolean)
    }
    return item
  } catch { return }
}

export function historyFor(agent: AgentAlias) {
  const base = owner + agent + '.'
  const key = base + 'thread.'
  const current = base + 'current'
  function list(): Conversation[] {
    if (!owner) return []
    const result: Conversation[] = []
    for (const name of Object.keys(localStorage)) {
      if (!name.startsWith(key)) continue
      const item = decode(localStorage.getItem(name))
      if (item && name === key + item.id) result.push(item)
      else localStorage.removeItem(name)
    }
    return result.sort((a, b) => b.updated - a.updated)
  }
  function select(id: string) {
    if (owner) localStorage.setItem(current, id)
  }
  return {
    list, select,
    restore() {
      if (!owner) return
      const id = localStorage.getItem(current)
      return list().find(item => item.id === id)
    },
    remove(id: string) {
      if (!owner) return
      localStorage.removeItem(key + id)
      if (localStorage.getItem(current) === id) localStorage.removeItem(current)
    },
    save(item: Conversation, previous?: number) {
      if (!owner) return
      if (localStorage.getItem(owner + 'ready') !== '1'
        || (previous && decode(localStorage.getItem(key + item.id))?.updated !== previous)) {
        throw new Error('History changed in another tab')
      }
      const saved = { ...item, turns: item.turns.slice(-50) }
      localStorage.setItem(key + item.id, JSON.stringify(saved))
      select(item.id)
      for (const old of list().slice(20)) localStorage.removeItem(key + old.id)
    },
  }
}
