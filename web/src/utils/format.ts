/** Single formatting layer for prices, money, percentages, Greeks and time. */
const dash = '—'

export function formatPrice(value: number | null | undefined, digits = 2): string {
  return value == null || !Number.isFinite(value) || value <= 0 ? dash : value.toFixed(digits)
}

export function formatMoney(value: number | null | undefined, digits = 2): string {
  return value == null || !Number.isFinite(value) ? dash
    : value.toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

export function formatPct(value: number | null | undefined, digits = 1): string {
  return value == null || !Number.isFinite(value) ? dash : `${(value * 100).toFixed(digits)}%`
}

export function formatGreek(value: number | null | undefined, digits = 2): string {
  return value == null || !Number.isFinite(value) ? dash : value.toFixed(digits)
}

export function formatDateTime(value: number | string | Date | null | undefined): string {
  if (value == null) return dash
  const date = value instanceof Date ? value : new Date(value)
  return Number.isNaN(date.getTime()) ? dash
    : date.toLocaleString('zh-CN', { hour12: false })
}

export function formatAge(ms: number | null | undefined): string {
  if (ms == null || ms < 0) return dash
  if (ms < 1000) return `${Math.round(ms)} ms`
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`
  return `${Math.floor(ms / 60_000)} min`
}
