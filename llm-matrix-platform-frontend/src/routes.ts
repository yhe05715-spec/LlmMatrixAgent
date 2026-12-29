export const baseTabs = ['documents', 'retrieval', 'applications', 'settings'] as const
export type BaseTab = typeof baseTabs[number]
export type Route =
  | { page: 'bases' | 'applications' | 'retrieval' | 'developer' | 'tools' | 'missing' }
  | { page: 'base'; baseId: string; tab: BaseTab; documentId?: string }

const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i

export function readRoute(hash: string): Route {
  const path = hash.replace(/^#/, '')
  if (!path || path === '/' || path === '/bases') return { page: 'bases' }
  if (path === '/applications') return { page: 'applications' }
  if (path === '/tools') return {page:'tools'}
  if (path === '/developer' || path === '/developer/evaluations') return { page: 'developer' }
  if (path === '/retrieval') return { page: 'retrieval' }

  const [, collection, baseId, tab = 'documents', documentId, ...extra] = path.split('/')
  if (path.startsWith('/') && collection === 'bases' && baseId && uuid.test(baseId)
      && baseTabs.includes(tab as BaseTab) && !extra.length
      && (documentId === undefined || (tab === 'documents' && uuid.test(documentId)))) {
    return { page: 'base', baseId: baseId.toLowerCase(), tab: tab as BaseTab, documentId: documentId?.toLowerCase() }
  }
  return { page: 'missing' }
}

export function baseHref(id: string, tab: BaseTab = 'documents', documentId?: string) {
  return '#/bases/' + id + '/' + tab + (documentId ? '/' + documentId : '')
}
