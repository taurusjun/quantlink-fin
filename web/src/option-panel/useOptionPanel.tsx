import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { fetchChain, isOptionPanelChain } from './api'
import type { OptionPanelChain } from './types'

type LiveMap = Record<string, { chain: OptionPanelChain; receivedAt: number }>

const LiveContext = createContext<LiveMap>({})

/** One second clock so market ages keep moving between events. */
export function useSecondClock() {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1_000)
    return () => window.clearInterval(timer)
  }, [])
  return now
}

/**
 * Single subscription to the global WebSocket for the whole panel. It only
 * keeps the newest `option_panel` event per chain; every page falls back to its
 * stored HTTP snapshot until the first event arrives.
 */
export function OptionPanelProvider({ children }: { children: ReactNode }) {
  const [live, setLive] = useState<LiveMap>({})
  useMarketEvent((payload) => {
    if (!isOptionPanelChain(payload)) return
    setLive((current) => ({
      ...current,
      [payload.chainId]: { chain: payload, receivedAt: Date.now() },
    }))
  })
  return <LiveContext.Provider value={live}>{children}</LiveContext.Provider>
}

/**
 * The chain to show: the live event when there is one, the stored snapshot
 * otherwise, refreshed on mount so a reload while the socket is quiet still
 * shows data.
 */
export function useOptionPanelChain(chainId: string | undefined): {
  chain: OptionPanelChain | null
  receivedAt: number | null
  error: string
} {
  const live = useContext(LiveContext)
  const [stored, setStored] = useState<{ chain: OptionPanelChain; receivedAt: number } | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    if (!chainId) return
    let cancelled = false
    fetchChain(chainId)
      .then((chain) => { if (!cancelled) setStored({ chain, receivedAt: Date.now() }) })
      .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '快照加载失败') })
    return () => { cancelled = true }
  }, [chainId])

  return useMemo(() => {
    if (!chainId) return { chain: null, receivedAt: null, error: '' }
    const current = live[chainId]
    if (current) return { chain: current.chain, receivedAt: current.receivedAt, error: '' }
    return {
      chain: stored?.chain ?? null,
      receivedAt: stored?.receivedAt ?? null,
      error,
    }
  }, [live, stored, chainId, error])
}
