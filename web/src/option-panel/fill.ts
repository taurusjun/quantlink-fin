export type FillDetails = {
  offset_flag: string | null
  fill_iv: number | null
}

const offsets: Record<string, string> = {
  OPEN: '开', CLOSE: '平', CLOSE_TODAY: '平今', CLOSE_YESTERDAY: '平昨',
}
export const offsetLabel = (value: string | null) => offsets[value ?? ''] ?? '—'
export const fillIv = (value: number | null) =>
  value != null && Number.isFinite(value) ? (value * 100).toFixed(2) + '%' : '—'
