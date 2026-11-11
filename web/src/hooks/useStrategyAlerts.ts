import { useCallback, useEffect, useRef, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import { useMarketEvent } from './useMarketData'

export type StrategyAlert = {
  alert_id: number
  strategy_id: string
  strategy_name?: string | null
  ors_id: string | null
  account_id: string | null
  instrument_id: string
  side: string
  price: number
  qty: number
  reason: string
  status: string
  created_at: string
  acked_at: string | null
  acked_by: string
}

export function useStrategyAlerts(pollMs = 5000) {
  const [alerts, setAlerts] = useState<StrategyAlert[]>([])
  const [loaded, setLoaded] = useState(false)
  const mounted = useRef(true)

  const reload = useCallback(async () => {
    try {
      const rows = await apiGet<StrategyAlert[]>('/api/v1/strategy/alerts?status=NEW&limit=100')
      if (mounted.current) {
        setAlerts(rows)
        setLoaded(true)
      }
    } catch {
      if (mounted.current) setLoaded(true)
    }
  }, [])

  // P1-07: alerts arrive over the global WS. `pollMs` is kept as the debounce
  // window so existing callers keep compiling without a periodic fetch.
  const debounce = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    if (payload.type !== 'alert' && payload.type !== 'strategy-view') return
    if (debounce.current) window.clearTimeout(debounce.current)
    debounce.current = window.setTimeout(() => { void reload() }, Math.min(pollMs, 1000))
  })

  useEffect(() => {
    mounted.current = true
    void reload()
    return () => {
      mounted.current = false
      if (debounce.current) window.clearTimeout(debounce.current)
    }
  }, [reload])

  const ack = useCallback(async (id: number) => {
    await apiPost(`/api/v1/strategy/alerts/${id}/ack`, {})
    await reload()
  }, [reload])

  return { alerts, count: alerts.length, loaded, reload, ack }
}
