import { useCallback, useEffect, useRef, useState } from 'react'
import { apiGet, apiPost } from '../api/client'

export type StrategyAlert = {
  alert_id: number
  strategy_id: string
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

  useEffect(() => {
    mounted.current = true
    void reload()
    const timer = window.setInterval(() => { void reload() }, pollMs)
    return () => {
      mounted.current = false
      window.clearInterval(timer)
    }
  }, [reload, pollMs])

  const ack = useCallback(async (id: number) => {
    await apiPost(`/api/v1/strategy/alerts/${id}/ack`, {})
    await reload()
  }, [reload])

  return { alerts, count: alerts.length, loaded, reload, ack }
}
