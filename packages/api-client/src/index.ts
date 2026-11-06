export type ApiResult<T> = {
  ok: boolean
  data?: T
  error?: string
}

export const API_BASE = '/api/v1'

export async function getJson<T>(path: string): Promise<ApiResult<T>> {
  const response = await fetch(`${API_BASE}${path}`, {
    headers: { Accept: 'application/json' },
  })
  if (!response.ok) {
    return { ok: false, error: `${response.status} ${response.statusText}` }
  }
  return { ok: true, data: (await response.json()) as T }
}
