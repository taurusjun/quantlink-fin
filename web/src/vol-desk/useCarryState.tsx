import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { isCarryState } from './api'
import type { CarryStateEvent, DraftPreview, ExpirySnapshot } from './types'

/** A runner snapshot is considered live for this long; after that the UI says STALE. */
export const LIVE_TTL_MS = 5_000

export type StrategyLive = {
  state: CarryStateEvent
  receivedAt: number
}

type LiveMap = Record<string, StrategyLive>

const LiveContext = createContext<LiveMap>({})

/** One second clock shared by the desk pages so ages keep moving between events. */
export function useSecondClock() {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1_000)
    return () => window.clearInterval(timer)
  }, [])
  return now
}

/**
 * Single subscription to the global WebSocket. It only keeps the newest
 * `carry_state` per strategy; pages fall back to their HTTP snapshot until the
 * first event arrives.
 */
export function CarryStateProvider({ children }: { children: ReactNode }) {
  const [live, setLive] = useState<LiveMap>({})
  useMarketEvent((payload) => {
    if (!isCarryState(payload)) return
    setLive((current) => ({
      ...current,
      [payload.strategyId]: { state: payload, receivedAt: Date.now() },
    }))
  })
  return <LiveContext.Provider value={live}>{children}</LiveContext.Provider>
}

export function useStrategyLive(strategyId: string | undefined): StrategyLive | null {
  const live = useContext(LiveContext)
  if (!strategyId) return null
  return live[strategyId] ?? null
}

export type ExpiryLive = {
  expiry: ExpirySnapshot | null
  stale: boolean
  /** Age of the WebSocket event, or null when only the HTTP snapshot is known. */
  ageMs: number | null
  version: string | null
  mode: string | null
}

/**
 * Merges the WebSocket snapshot over the HTTP one. `stale` is true when the
 * runner has not published within {@link LIVE_TTL_MS} or the snapshot itself is
 * flagged stale by the control plane.
 */
export function useExpiryLive(strategyId: string, expiry: number,
                              fallback: ExpirySnapshot | null,
                              fallbackStale: boolean): ExpiryLive {
  const live = useStrategyLive(strategyId)
  const now = useSecondClock()
  return useMemo(() => {
    if (!live) {
      return { expiry: fallback, stale: fallbackStale, ageMs: null, version: null, mode: null }
    }
    const age = Math.max(0, now - live.receivedAt)
    const current = live.state.expiries.find((row) => row.expiry === expiry) ?? null
    return {
      expiry: current ?? fallback,
      stale: age > LIVE_TTL_MS || Boolean(live.state.stale) || (!current && fallbackStale),
      ageMs: age,
      version: live.state.version ?? null,
      mode: live.state.mode ?? null,
    }
  }, [live, fallback, fallbackStale, expiry, now])
}

/**
 * The runner previews the currently saved draft with each snapshot. A preview
 * only applies to the draft hash it was computed for.
 */
export function useDraftPreview(live: StrategyLive | null, expiry: number,
                                draftHash: string | null | undefined): DraftPreview | null {
  if (!live || !draftHash) return null
  return live.state.drafts?.find(
    (row) => row.expiry === expiry && row.draftHash === draftHash) ?? null
}
