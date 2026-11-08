export type ApiSource = 'api' | 'offline'

const BASIC_KEY = 'qf_basic_auth'
const OFFLINE_KEY = 'qf_offline'

export function setBasicCredentials(username: string, password: string) {
  localStorage.setItem(BASIC_KEY, btoa(`${username}:${password}`))
}

export function clearBasicCredentials() {
  localStorage.removeItem(BASIC_KEY)
}

export function hasBasicCredentials() {
  return Boolean(localStorage.getItem(BASIC_KEY))
}

export function setOfflineDemo() {
  localStorage.setItem(OFFLINE_KEY, '1')
}

export function clearOfflineDemo() {
  localStorage.removeItem(OFFLINE_KEY)
}

export function isOfflineDemo() {
  return localStorage.getItem(OFFLINE_KEY) === '1'
}

export function isAuthenticated() {
  return hasBasicCredentials() || isOfflineDemo()
}

async function responseError(response: Response, path: string) {
  try {
    const body = await response.json() as { message?: string; error?: string; detail?: string }
    const detail = body.message || body.detail || body.error
    if (detail) return `${detail} (${response.status} ${path})`
  } catch {
    // non-JSON error body
  }
  return `API ${response.status} ${path}`
}

function headers(): HeadersInit {
  const token = localStorage.getItem(BASIC_KEY)
  return token ? { Authorization: `Basic ${token}` } : {}
}

export async function apiGet<T>(path: string): Promise<T> {
  if (isOfflineDemo()) {
    throw new Error('offline demo')
  }
  const response = await fetch(path, { headers: headers() })
  if (!response.ok) {
    throw new Error(await responseError(response, path))
  }
  return (await response.json()) as T
}

export async function apiPost<T>(path: string, body: unknown,
                                 extraHeaders?: Record<string, string>): Promise<T> {
  const response = await fetch(path, {
    method: 'POST',
    headers: { ...headers(), 'Content-Type': 'application/json', ...(extraHeaders ?? {}) },
    body: JSON.stringify(body),
  })
  if (!response.ok) {
    throw new Error(await responseError(response, path))
  }
  return (await response.json()) as T
}

export async function fetchWsTicket(): Promise<string> {
  const result = await apiGet<{ ticket: string }>('/api/v1/ws-ticket')
  return result.ticket
}

export type CacheSource = 'API' | 'OFFLINE'

export async function apiGetOrCache<T>(path: string, kind: string): Promise<{ data: T; source: CacheSource }> {
  try {
    const data = await apiGet<T>(path)
    void window.quantlink?.offlineSave(kind, Array.isArray(data) ? data : [data])
    return { data, source: 'API' }
  } catch (error) {
    const cached = await window.quantlink?.offlineLoad(kind)
    if (cached) {
      return { data: cached as T, source: 'OFFLINE' }
    }
    throw error
  }
}

export async function apiPut<T>(path: string, body: unknown): Promise<T> {
  const response = await fetch(path, {
    method: 'PUT',
    headers: { ...headers(), 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!response.ok) {
    throw new Error(await responseError(response, path))
  }
  return (await response.json()) as T
}

export async function apiDelete<T>(path: string): Promise<T> {
  const response = await fetch(path, { method: 'DELETE', headers: headers() })
  if (!response.ok) {
    throw new Error(await responseError(response, path))
  }
  return (await response.json()) as T
}
