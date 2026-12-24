import { useCallback, useEffect, useRef, useState } from 'react'
import { apiGet, apiPut } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'

/** docs/architecture/33 §3: what one option sub-strategy may do. */
export type LegMode = 'ACTIVE' | 'CLOSE_ONLY' | 'HALT' | 'FLATTEN'

export const LEG_MODE_LABELS: Record<LegMode, string> = {
  ACTIVE: '开平',
  CLOSE_ONLY: '只平',
  HALT: '停止',
  FLATTEN: '平仓',
}

export const LEG_BLOCK_LABELS: Record<string, string> = {
  HALTED: '已停止',
  FLATTENING: '平仓中',
  FLATTENED: '已平仓',
  CLOSE_ONLY: '只平',
  NOT_LIVE: '非交易时段',
  OPENS_BLOCKED: '开仓被禁',
  NO_CENTRE: '无中枢',
  OUT_OF_POOL: '不在报价池',
  LOTS_FULL: '手数已满',
}

/** A stored control; maxLots / lotQty null mean the strategy version's own values. */
export type LegControlRow = {
  instrumentId: string
  mode: LegMode
  maxLots: number | null
  lotQty: number | null
  thetaMult: number
  revision: number
  reason: string
  operator: string
  updatedAt: string
}

/** What the strategy reported for one contract; computed by the runtime, shown as is. */
export type LegStatus = {
  instrumentId: string
  underlying: string
  call: boolean
  strike: number
  mode: LegMode
  position: number
  pending: boolean
  excessBuy: number | null
  excessSell: number | null
  block: string
}

/** Options at the instant C curve's vol ({@code pnl}) and at quote mids ({@code pnlMid}), fees deducted. */
export type DeskOrder = {
  account_id: string
  instrument_id: string
  order_key: string
  side: string
  price: number
  status: string
  error_msg?: string
}

export type ChainPnl = {
  accountId: string
  quoteState: 'EMPTY' | 'ACTIVE' | 'CLOSE_ONLY' | 'BLOCKED'
  quoting: number
  legCount: number
  chainId: string
  pnl: number
  pnlMid: number
  realized: number
  fees: number
  /** false: a position has no price at all, the numbers leave it out */
  marked: boolean
  /** option contracts valued at mid because the curve had no value for them */
  offCurve: number
}

export type LegControlState = {
  strategyId: string
  revision: number
  fetchedRevision: number
  appliedRevision: number
  reportedAt: string | null
  orsId: string | null
  chains: string[]
  orders: DeskOrder[]
  legs: LegStatus[]
  /** Each chain's period PnL as the strategy computed it. */
  pnl: ChainPnl[]
  controls: LegControlRow[]
}

export type LegControlHistory = {
  id: number
  revision: number
  instrumentId: string
  before: Partial<LegControlRow> | null
  after: Partial<LegControlRow>
  reason: string
  operator: string
  requestId: string
  submittedAt: string | null
  receivedAt: string | null
  appliedAt: string | null
  rejectedReason: string | null
  timeoutAt: string | null
}

export type LegControlChange = {
  instrumentId: string
  mode: LegMode
  maxLots: number | null
  lotQty: number | null
  thetaMult: number
}

/** Stage of one history row as the receipt table shows it. */
export function receiptStage(row: LegControlHistory): 'APPLIED' | 'REJECTED' | 'TIMEOUT' | 'RECEIVED' | 'SUBMITTED' {
  if (row.rejectedReason) return 'REJECTED'
  if (row.appliedAt) return 'APPLIED'
  if (row.timeoutAt) return 'TIMEOUT'
  if (row.receivedAt) return 'RECEIVED'
  return 'SUBMITTED'
}

const strategyPath = (strategyId: string) => `/api/v1/strategies/${encodeURIComponent(strategyId)}/leg-controls`

export function isLegControlEvent(value: Record<string, unknown>): value is LegControlState & { type: string } {
  return value.type === 'leg_controls' && typeof value.strategyId === 'string' && Array.isArray(value.controls)
}

/**
 * The controls of the strategies trading one chain, kept current from the
 * `leg_controls` WebSocket event the control plane sends on every change and
 * every strategy receipt. Nothing here is computed: the receipt carries the
 * runtime's own status per contract.
 */
export function useLegControls(chainId: string | undefined, preferred: string | null) {
  const [strategies, setStrategies] = useState<string[]>([])
  const [strategyId, setStrategyId] = useState<string | null>(null)
  const [state, setState] = useState<LegControlState | null>(null)
  const [history, setHistory] = useState<LegControlHistory[]>([])
  const [error, setError] = useState('')

  useEffect(() => {
    if (!chainId) return
    let cancelled = false
    apiGet<{ strategyId: string }[]>(`/api/v1/leg-controls?chain=${encodeURIComponent(chainId)}`)
      .then((rows) => {
        if (cancelled) return
        const ids = rows.map((row) => row.strategyId)
        setStrategies(ids)
        setStrategyId((current) => preferred ? (ids.includes(preferred) ? preferred : null) : (current && ids.includes(current) ? current : ids[0] ?? null))
      })
      .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '子策略加载失败') })
    return () => { cancelled = true }
  }, [chainId, preferred])

  const reloadHistory = useCallback((id: string) => {
    apiGet<LegControlHistory[]>(`${strategyPath(id)}/history?limit=200`)
      .then(setHistory)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '指令历史加载失败'))
  }, [])

  const reloadState = useCallback((id: string, isCurrent: () => boolean = () => true) => {
    apiGet<LegControlState>(strategyPath(id))
      .then((next) => { if (isCurrent()) setState(next) })
      .catch((ex) => { if (isCurrent()) setError(ex instanceof Error ? ex.message : '子策略加载失败') })
  }, [])

  useEffect(() => {
    if (!strategyId) return
    let cancelled = false
    reloadState(strategyId, () => !cancelled)
    reloadHistory(strategyId)
    return () => { cancelled = true }
  }, [strategyId, reloadState, reloadHistory])

  const latest = useRef<LegControlState | null>(null)
  latest.current = state
  useMarketEvent((payload) => {
    if (!isLegControlEvent(payload) || payload.strategyId !== strategyId) return
    const current = latest.current
    // a receipt that moves a revision forward changes the receipt table too
    if (!current || current.revision !== payload.revision || current.fetchedRevision !== payload.fetchedRevision
      || current.appliedRevision !== payload.appliedRevision) {
      reloadHistory(payload.strategyId)
    }
    setState(payload)
  })

  const submit = useCallback(async (changes: LegControlChange[], reason: string) => {
    if (!strategyId) throw new Error('这个品种月份没有运行中的策略')
    await apiPut(strategyPath(strategyId), { reason, changes })
    // the WebSocket event usually arrives first; reading back makes the pending mark certain
    reloadState(strategyId)
    reloadHistory(strategyId)
  }, [strategyId, reloadState, reloadHistory])

  return { strategies, strategyId, setStrategyId, state: state?.strategyId === strategyId ? state : null, history, error, submit }
}
