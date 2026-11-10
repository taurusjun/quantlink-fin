import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { fetchWsTicket, isOfflineDemo } from '../api/client'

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

export type AccountSnapshot = {
  accountId: string
  equity: number
  available: number
  margin: number
  commission: number
  deposit: number
  withdraw: number
  asOf: string
  source: string
}

export type AccountPosition = {
  accountId: string
  instrumentId: string
  exchange: string
  counterpartyId: string
  longQty: number
  shortQty: number
  avgPrice: number
  source: string
}

export type PortfolioEvent = {
  equity: number
  available: number
  margin: number
  accountCount: number
  snapshotCount: number
  source: string
  asOf: string
}

export type StrategyPnl = {
  strategyId: string
  asOf: string
  cashFlow: number
  marketValue: number
  realized?: number
  unrealized?: number
  fees: number
  pnl: number
  source: string
  markSource?: string
  stale?: boolean
  positions?: Array<Record<string, unknown>>
}

type MarketData = {
  ticks: Record<string, MarketTick>
  indicators: Record<string, MarketIndicator>
  signals: Record<string, StrategySignal>
  strategyPnl: Record<string, StrategyPnl>
  accountSnapshots: Record<string, AccountSnapshot>
  accountPositions: Record<string, AccountPosition>
  portfolio: PortfolioEvent | null
  connected: boolean
}

const MarketDataContext = createContext<MarketData | null>(null)

/**
 * One WebSocket for the whole application. Pages consume this provider instead
 * of opening their own connections, so hidden tabs do not create duplicate
 * market subscriptions.
 */
type WsListener = (payload: Record<string, unknown>) => void
const wsListeners = new Set<WsListener>()

/**
 * P1-07: pages subscribe to the single global socket instead of polling.
 * Handlers receive every decoded event; filter by `payload.type`.
 */
export function useMarketEvent(handler: WsListener) {
  const ref = useRef(handler)
  ref.current = handler
  useEffect(() => {
    const listener: WsListener = (payload) => ref.current(payload)
    wsListeners.add(listener)
    return () => { wsListeners.delete(listener) }
  }, [])
}

export function MarketDataProvider({ children }: { children: ReactNode }) {
  const [ticks, setTicks] = useState<Record<string, MarketTick>>({})
  const [indicators, setIndicators] = useState<Record<string, MarketIndicator>>({})
  const [signals, setSignals] = useState<Record<string, StrategySignal>>({})
  const [strategyPnl, setStrategyPnl] = useState<Record<string, StrategyPnl>>({})
  const [accountSnapshots, setAccountSnapshots] = useState<Record<string, AccountSnapshot>>({})
  const [accountPositions, setAccountPositions] = useState<Record<string, AccountPosition>>({})
  const [portfolio, setPortfolio] = useState<PortfolioEvent | null>(null)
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

    const connect = async () => {
      if (cancelled) return
      try {
        await fetchWsTicket()
      } catch {
        if (!cancelled) timer = window.setTimeout(connect, 2000)
        return
      }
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
          wsListeners.forEach((listener) => {
            try { listener(payload as unknown as Record<string, unknown>) } catch { /* ignore */ }
          })
          if (payload.type === 'indicator' && payload.id) {
            const indicator = payload as never as MarketIndicator
            setIndicators((current) => ({ ...current, [indicator.id]: indicator }))
          } else if (payload.type === 'strategy' && payload.strategyId) {
            const signal = payload as never as StrategySignal
            setSignals((current) => ({ ...current, [signal.strategyId]: signal }))
          } else if (payload.type === 'strategy_pnl' && payload.strategyId) {
            const pnl = payload as never as StrategyPnl
            setStrategyPnl((current) => ({ ...current, [pnl.strategyId]: pnl }))
          } else if (payload.type === 'account_snapshot' && (payload as never as AccountSnapshot).accountId) {
            const account = payload as never as AccountSnapshot
            setAccountSnapshots((current) => ({ ...current, [account.accountId]: account }))
          } else if (payload.type === 'account_position' && (payload as never as AccountPosition).accountId) {
            const position = payload as never as AccountPosition
            setAccountPositions((current) => ({
              ...current,
              [`${position.accountId}:${position.instrumentId}`]: position,
            }))
          } else if (payload.type === 'portfolio') {
            setPortfolio(payload as never as PortfolioEvent)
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
    void connect()
    return () => {
      cancelled = true
      if (timer) window.clearTimeout(timer)
      socket?.close()
    }
  }, [])

  return (
    <MarketDataContext.Provider value={{ ticks, indicators, signals, strategyPnl,
      accountSnapshots, accountPositions, portfolio, connected }}>
      {children}
    </MarketDataContext.Provider>
  )
}

export function useMarketData() {
  const value = useContext(MarketDataContext)
  if (!value) throw new Error('useMarketData must be used inside MarketDataProvider')
  return value
}
