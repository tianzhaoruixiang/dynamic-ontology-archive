export const APP_BASE = '/dynamicontologyarchive/'
export const API_BASE = '/DynamicOntologyArchiveService/rest'

export function apiUrl(path: string): string {
  if (!path) {
    return API_BASE
  }
  if (path === API_BASE || path.startsWith(`${API_BASE}/`)) {
    return path
  }
  return path.startsWith('/') ? `${API_BASE}${path}` : `${API_BASE}/${path}`
}

export function appHref(path: string): string {
  const base = APP_BASE.endsWith('/') ? APP_BASE.slice(0, -1) : APP_BASE
  if (!path || path === '/') {
    return `${base}/`
  }
  return path.startsWith('/') ? `${base}${path}` : `${base}/${path}`
}
