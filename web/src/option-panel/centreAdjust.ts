import { useCallback, useEffect, useRef, useState } from 'react'
import { apiGet, apiPut } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import type { OptionQuoteRow, PanelCenter } from './types'

/** docs/architecture/33 §5: the largest offset one strike may carry, 3 vol points. */
export const MAX_OFFSET = 0.03
/** Above this a confirmation asks twice (33 §7). */
export const CONFIRM_TWICE_OFFSET = 0.01
/** x = ln(K/F) ÷ 10% in the batch formula. */
export const BATCH_UNIT = 0.1
/** The centre service applies a version within this or the version is marked timed out. */
export const ADJUST_TIMEOUT_S = 15

export type ExpiryKind = 'DAY_CLOSE' | 'PERIOD'

/** strike (as the control plane writes it) → IV offset as a decimal. */
export type Offsets = Record<string, number>

export type BatchParams = {
  /** vol points */
  atm: number
  skew: number
  curvature: number
  forward: number
  from: number
  to: number
}

/** One confirmed version as the control plane stores it. */
export type CentreAdjustmentVersion = {
  chainId: string
  revision: number
  offsets: Offsets
  batch: (Partial<BatchParams> & Record<string, unknown>) | null
  expiryKind: ExpiryKind
  expiryDay: string | null
  reason: string
  operator: string
  requestId: string
  baseRevision: number
  submittedAt: string | null
  appliedAt: string | null
  expiredAt: string | null
  timeoutAt: string | null
}

export type AdjustStage = 'APPLIED' | 'EXPIRED' | 'TIMEOUT' | 'SUBMITTED'

export function adjustStage(version: CentreAdjustmentVersion): AdjustStage {
  if (version.expiredAt) return 'EXPIRED'
  if (version.appliedAt) return 'APPLIED'
  if (version.timeoutAt) return 'TIMEOUT'
  return 'SUBMITTED'
}

export const ADJUST_STAGE_LABELS: Record<AdjustStage, string> = {
  APPLIED: '已生效',
  EXPIRED: '已到期',
  TIMEOUT: '超时未生效',
  SUBMITTED: '待生效',
}

/** The key the control plane uses for a strike: integral strikes without a decimal point. */
export function strikeKey(strike: number) {
  return String(strike)
}

export function offsetOf(offsets: Offsets | null | undefined, strike: number) {
  return offsets?.[strikeKey(strike)] ?? 0
}

/** Offsets without the zero entries; two maps are the same version when these match. */
export function compact(offsets: Offsets): Offsets {
  const out: Offsets = {}
  for (const [key, value] of Object.entries(offsets)) {
    const rounded = Math.round(value * 1e6) / 1e6
    if (rounded !== 0) out[key] = rounded
  }
  return out
}

export function sameOffsets(a: Offsets, b: Offsets) {
  const x = compact(a)
  const y = compact(b)
  const keys = new Set([...Object.keys(x), ...Object.keys(y)])
  for (const key of keys) if ((x[key] ?? 0) !== (y[key] ?? 0)) return false
  return true
}

/**
 * The batch layer over {@code strikes} inside [from, to]: a + b·x + c·x² vol points, with
 * x = ln(K/F) ÷ 10%. Frozen at confirmation with the forward of that moment (33 §5.1).
 */
export function batchOffsets(strikes: number[], batch: BatchParams): Offsets {
  const out: Offsets = {}
  if (!(batch.forward > 0)) return out
  for (const strike of strikes) {
    if (strike < batch.from || strike > batch.to) continue
    const x = Math.log(strike / batch.forward) / BATCH_UNIT
    const vol = batch.atm + batch.skew * x + batch.curvature * x * x
    if (vol !== 0) out[strikeKey(strike)] = vol / 100
  }
  return out
}

/** {@code base} plus {@code layer}, strike by strike. */
export function addOffsets(base: Offsets, layer: Offsets): Offsets {
  const out: Offsets = { ...base }
  for (const [key, value] of Object.entries(layer)) out[key] = (out[key] ?? 0) + value
  return out
}

/**
 * The offset at {@code strike} as the centre service applies it: linear in ln K between the
 * chain's strikes (an unlisted strike counts as 0), flat beyond the outermost.
 */
export function offsetAt(offsets: Offsets, chainStrikes: number[], strike: number) {
  const knots = [...new Set([...chainStrikes, ...Object.keys(offsets).map(Number)])].sort((a, b) => a - b)
  if (knots.length === 0) return 0
  const value = (k: number) => offsets[strikeKey(k)] ?? 0
  if (strike <= knots[0]) return value(knots[0])
  if (strike >= knots[knots.length - 1]) return value(knots[knots.length - 1])
  let hi = 1
  while (knots[hi] < strike) hi++
  const lo = knots[hi - 1]
  const w = (Math.log(strike) - Math.log(lo)) / (Math.log(knots[hi]) - Math.log(lo))
  return value(lo) + w * (value(knots[hi]) - value(lo))
}

/** The published adjustment of the frame, as knots. */
export function frameOffsets(center: PanelCenter | null | undefined): Offsets {
  const out: Offsets = {}
  const strikes = center?.adjustStrikes ?? []
  const offsets = center?.adjustOffsets ?? []
  strikes.forEach((strike, index) => { out[strikeKey(strike)] = offsets[index] })
  return out
}

/** Linear interpolation of {@code ys} over ascending {@code xs} in ln x, flat outside. */
function interpLog(xs: number[], ys: number[], x: number) {
  const n = xs.length
  if (n === 0) return NaN
  if (x <= xs[0]) return ys[0]
  if (x >= xs[n - 1]) return ys[n - 1]
  let hi = 1
  while (xs[hi] < x) hi++
  const w = (Math.log(x) - Math.log(xs[hi - 1])) / (Math.log(xs[hi]) - Math.log(xs[hi - 1]))
  return ys[hi - 1] + w * (ys[hi] - ys[hi - 1])
}

export type PreviewCurve = { strikes: number[]; center: number[]; theta: number[] }

/**
 * The curve a draft would give, drawn on the client from the trader's own numbers: the
 * published fitted centre plus the draft offsets, through the grid and every chain strike so a
 * one-strike offset shows at full height. The real curve only ever comes from the centre service.
 */
export function previewCurve(center: PanelCenter | null | undefined, draft: Offsets,
                             chainStrikes: number[]): PreviewCurve | null {
  const strikes = center?.strikes
  const shown = center?.center
  const theta = center?.thetaC
  if (!strikes || !shown || !theta || strikes.length === 0) return null
  const raw = center?.centerRaw ?? shown
  const lo = strikes[0]
  const hi = strikes[strikes.length - 1]
  const points = [...new Set([...strikes, ...chainStrikes.filter((k) => k >= lo && k <= hi)])].sort((a, b) => a - b)
  return {
    strikes: points,
    center: points.map((k) => interpLog(strikes, raw, k) + offsetAt(draft, chainStrikes, k)),
    theta: points.map((k) => interpLog(strikes, theta, k)),
  }
}

/**
 * Whether a quote crosses the band of a draft centre: the row's published centre with the
 * frame's offset taken out and the draft's put in. {@code sell}: bid IV above the upper edge.
 */
export function previewCross(row: OptionQuoteRow, frame: Offsets, draft: Offsets, chainStrikes: number[]) {
  if (row.centerVol == null || row.bandVol == null) return { sell: false, buy: false }
  const centre = row.centerVol - offsetAt(frame, chainStrikes, row.strike) + offsetAt(draft, chainStrikes, row.strike)
  return {
    sell: row.bidVol != null && row.bidVol - centre > row.bandVol,
    buy: row.askVol != null && centre - row.askVol > row.bandVol,
  }
}

const adjustPath = (chainId: string) => `/api/v1/option-panel/centre-adjustments/${encodeURIComponent(chainId)}`

function isAdjustEvent(value: Record<string, unknown>): value is { type: string; chainId: string; current: CentreAdjustmentVersion | null } {
  return value.type === 'centre_adjustments' && typeof value.chainId === 'string'
}

export type AdjustSubmit = {
  offsets: Offsets
  batch: Record<string, unknown> | null
  expiryKind: ExpiryKind
  expiryDay: string | null
  reason: string
}

/**
 * One chain's confirmed centre adjustments, kept current from the `centre_adjustments`
 * WebSocket event the control plane sends on each confirmation and each centre-service receipt.
 */
export function useCentreAdjustments(chainId: string | undefined) {
  const [current, setCurrent] = useState<CentreAdjustmentVersion | null>(null)
  const [history, setHistory] = useState<CentreAdjustmentVersion[]>([])
  const [loaded, setLoaded] = useState(false)
  const [error, setError] = useState('')

  const reload = useCallback((id: string, isCurrent: () => boolean = () => true) => {
    apiGet<{ current: CentreAdjustmentVersion | null }>(adjustPath(id))
      .then((body) => { if (isCurrent()) { setCurrent(body.current); setLoaded(true) } })
      .catch((ex) => { if (isCurrent()) setError(ex instanceof Error ? ex.message : '中枢微调加载失败') })
    apiGet<CentreAdjustmentVersion[]>(`${adjustPath(id)}/history?limit=100`)
      .then((rows) => { if (isCurrent()) setHistory(rows) })
      .catch((ex) => { if (isCurrent()) setError(ex instanceof Error ? ex.message : '微调历史加载失败') })
  }, [])

  useEffect(() => {
    if (!chainId) return
    let cancelled = false
    reload(chainId, () => !cancelled)
    return () => { cancelled = true }
  }, [chainId, reload])

  const latest = useRef(chainId)
  latest.current = chainId
  useMarketEvent((payload) => {
    if (!isAdjustEvent(payload) || payload.chainId !== latest.current) return
    setCurrent(payload.current)
    reload(payload.chainId)
  })

  const submit = useCallback(async (change: AdjustSubmit) => {
    if (!chainId) throw new Error('没有品种月份')
    await apiPut(adjustPath(chainId), { baseRevision: current?.revision ?? 0, ...change })
    reload(chainId)
  }, [chainId, current, reload])

  return { current, history, loaded, error, submit }
}
