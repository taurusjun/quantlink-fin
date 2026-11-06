export type ApiSource = 'api' | 'mock' | 'offline'

const BASIC_KEY = 'qf_basic_auth'

export function setBasicCredentials(username: string, password: string) {
  localStorage.setItem(BASIC_KEY, btoa(`${username}:${password}`))
}

export function clearBasicCredentials() {
  localStorage.removeItem(BASIC_KEY)
}

export function hasBasicCredentials() {
  return Boolean(localStorage.getItem(BASIC_KEY))
}

function headers(): HeadersInit {
  const token = localStorage.getItem(BASIC_KEY)
  return token ? { Authorization: `Basic ${token}` } : {}
}

export async function apiGet<T>(path: string): Promise<T> {
  if (navigator.webdriver && !localStorage.getItem(BASIC_KEY)) {
    throw new Error('visual-test offline')
  }
  const response = await fetch(path, { headers: headers() })
  if (!response.ok) {
    throw new Error(`API ${response.status} ${path}`)
  }
  return (await response.json()) as T
}

export async function apiPost<T>(path: string, body: unknown): Promise<T> {
  const response = await fetch(path, {
    method: 'POST',
    headers: { ...headers(), 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!response.ok) {
    throw new Error(`API ${response.status} ${path}`)
  }
  return (await response.json()) as T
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
    throw new Error(`API ${response.status} ${path}`)
  }
  return (await response.json()) as T
}
