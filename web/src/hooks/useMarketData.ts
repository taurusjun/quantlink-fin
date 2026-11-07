import { useEffect, useState } from 'react'
import { isOfflineDemo } from '../api/client'

export type MarketTick = {
  instrumentId: string
  lastPrice: number
  bidPrice: number
  askPrice: number
  bidQty: number
  askQty: number
  timestampMs: number
  source: string
  changePct: number
  type?: string
}

export type MarketIndicator = {
  id: string
  value: number
  unit: string
  status: string
  timestampMs: number
}

export type StrategySignal = {
  strategyId: string
  status: string
  signal: string
  price: number
  spreadTicks: number
  emaDelta: number
  updatedAt: number
}

export function useMarketData() {
  const [ticks, setTicks] = useState<Record<string, MarketTick>>({})
  const [indicators, setIndicators] = useState<Record<string, MarketIndicator>>({})
  const [signals, setSignals] = useState<Record<string, StrategySignal>>({})
  const [connected, setConnected] = useState(false)

  useEffect(() => {
    if (isOfflineDemo() || !localStorage.getItem('qf_basic_auth')) {
      setConnected(false)
      return
    }
    let cancelled = false
    let socket: WebSocket | null = null
    let timer: number | undefined

    const load = async () => {
      try {
        const token = localStorage.getItem('qf_basic_auth')
        const headers: Record<string, string> = token
          ? { Authorization: `Basic ${token}` }
          : {}
        const response = await fetch('/api/v1/market/ticks', { headers })
        if (!response.ok) return
        const rows = (await response.json()) as MarketTick[]
        if (!cancelled) {
          setTicks(Object.fromEntries(rows.map((row) => [row.instrumentId, row])))
        }
      } catch {
        // offline / not logged in yet
      }
    }

    const connect = () => {
      if (cancelled) return
      const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
      socket = new WebSocket(`${protocol}://${window.location.host}/ws/market`)
      socket.onopen = () => setConnected(true)
      socket.onclose = () => {
        setConnected(false)
        if (!cancelled) timer = window.setTimeout(connect, 2000)
      }
      socket.onerror = () => socket?.close()
      socket.onmessage = (event) => {
        try {
          const payload = JSON.parse(event.data) as never as {
            type?: string
            instrumentId?: string
            id?: string
            strategyId?: string
          }
          if (payload.type === 'indicator' && payload.id) {
            const indicator = payload as never as MarketIndicator
            setIndicators((current) => ({ ...current, [indicator.id]: indicator }))
          } else if (payload.type === 'strategy' && payload.strategyId) {
            const signal = payload as never as StrategySignal
            setSignals((current) => ({ ...current, [signal.strategyId]: signal }))
          } else if (payload.type === 'tick' && payload.instrumentId) {
            const tick = payload as never as MarketTick
            setTicks((current) => ({ ...current, [tick.instrumentId]: tick }))
          }
        } catch {
          // ignore malformed
        }
      }
    }

    void load()
    connect()
    return () => {
      cancelled = true
      if (timer) window.clearTimeout(timer)
      socket?.close()
    }
  }, [])

  return { ticks, indicators, signals, connected }
}
