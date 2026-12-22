import { apiPost } from '../api/client'
import type { PanelFit } from './types'

/** Futures move in percent; the rest in vol points, skew and curvature per 10% of ln(K/F). */
export type StressParams = {
  forwardPct: number
  atm: number
  skew: number
  curvature: number
  /** true: each strike keeps its vol when the futures move; false: the curve moves along */
  stickyStrike: boolean
}

export const ZERO_STRESS: StressParams = { forwardPct: 0, atm: 0, skew: 0, curvature: 0, stickyStrike: false }

export type StressRow = {
  instrumentId: string
  call: boolean | null
  strike: number | null
  position: number
  ivNow: number | null
  ivStress: number | null
  priceNow: number
  priceStress: number
  pnlChange: number
  clamped: boolean
}

/** Computed by the strategy process, which owns the position. */
export type StressResult = {
  requestId: string
  chainId: string
  asOf: number
  curveAt: number
  forwardNow: number
  forwardStress: number
  pnlChange: number
  rows: StressRow[]
  error: string
}

export function runStress(strategyId: string, chainId: string, params: StressParams) {
  return apiPost<StressResult>(`/api/v1/strategies/${encodeURIComponent(strategyId)}/stress`, { chainId, ...params })
}

function interpolate(x: number, xs: number[], ys: number[]) {
  if (x <= xs[0]) return ys[0]
  if (x >= xs[xs.length - 1]) return ys[ys.length - 1]
  let low = 0
  let high = xs.length - 1
  while (high - low > 1) {
    const middle = (low + high) >> 1
    if (xs[middle] <= x) low = middle
    else high = middle
  }
  return ys[low] + ((ys[high] - ys[low]) * (x - xs[low])) / (xs[high] - xs[low])
}

/** The instant C curve as published, by strike; null while there is none. */
export function instantAt(fit: PanelFit | null | undefined): ((strike: number) => number) | null {
  if (!fit?.fitted || !fit.instant || !fit.forward) return null
  const { k, instant, forward } = fit
  return (strike) => interpolate(Math.log(strike / forward), k, instant)
}

/** The curve the sliders describe, for drawing only: the PnL comes from the strategy. */
export function stressedAt(fit: PanelFit | null | undefined, params: StressParams): ((strike: number) => number) | null {
  const base = instantAt(fit)
  if (!base || !fit?.instant || !fit.forward) return null
  const { k, instant } = fit
  const after = fit.forward * (1 + params.forwardPct / 100)
  return (strike) => {
    const moneyness = Math.log(strike / after)
    const x = moneyness / 0.1
    const level = params.stickyStrike ? base(strike) : interpolate(moneyness, k, instant)
    return Math.max(0.01, level + (params.atm + params.skew * x + params.curvature * x * x) / 100)
  }
}
