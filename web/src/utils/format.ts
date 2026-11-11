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
  if (Number.isNaN(date.getTime())) return dash
  const text = date.toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    hour12: false,
  })
  return `${text} CST`
}

/** Round a price to the instrument tick size (order entry must not send 866.5739...). */
export function roundToTick(price: number, tickSize: number): number {
  if (!Number.isFinite(price) || !Number.isFinite(tickSize) || tickSize <= 0) return price
  return Math.round(price / tickSize) * tickSize
}

export function isTickAligned(price: number, tickSize: number): boolean {
  if (!Number.isFinite(price) || !Number.isFinite(tickSize) || tickSize <= 0) return false
  const steps = price / tickSize
  return Math.abs(steps - Math.round(steps)) < 1e-6
}

export function formatAge(ms: number | null | undefined): string {
  if (ms == null || ms < 0) return dash
  if (ms < 1000) return `${Math.round(ms)} ms`
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`
  return `${Math.floor(ms / 60_000)} min`
}
