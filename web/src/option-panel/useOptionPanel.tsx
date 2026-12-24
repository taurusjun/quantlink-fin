import { useEffect, useRef, useState } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { fetchChain, fetchChains, isOptionPanelChain } from './api'
import type { OptionPanelChain, OptionPanelChainSummary } from './types'

/** One second clock so market ages keep moving between events. */
export function useSecondClock() {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1_000)
    return () => window.clearInterval(timer)
  }, [])
  return now
}

export function useMonths() {
  const pending = useRef(new Map<string, OptionPanelChainSummary>())
  const timer = useRef<number | undefined>(undefined)
  useEffect(() => () => { window.clearTimeout(timer.current); timer.current = undefined }, [])
  const [chains, setChains] = useState<OptionPanelChainSummary[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const [epoch, reconnect] = useState(0)
  useEffect(() => {
    let active = true
    fetchChains().then(rows => {
      if (!active) return
      setChains(current => {
        const loadedAt = new Date().toISOString()
        const next = new Map(rows.map(row => [row.chain_id, { ...row, received_at: loadedAt }]))
        for (const row of current) {
          const stored = next.get(row.chain_id)
          if (!stored || Date.parse(row.published_at) > Date.parse(stored.published_at)) next.set(row.chain_id, row)
        }
        return [...next.values()]
      })
      setError('')
    }).catch(ex => { if (active) setError(String(ex)) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  }, [epoch])
  useMarketEvent(frame => {
    if (frame.type === 'market_connected') reconnect(n => n + 1)
    if (!isOptionPanelChain(frame) || !Number.isFinite(frame.publishedAt)) return
    const previous = pending.current.get(frame.chainId)
    if (previous && Date.parse(previous.published_at) > frame.publishedAt) return
    pending.current.set(frame.chainId, {
      chain_id: frame.chainId, underlying_id: frame.chainId, trading_day: frame.tradingDay,
      expiry_date: frame.expiryDate, version: frame.version, contract_count: frame.options.length,
      published_at: new Date(frame.publishedAt).toISOString(), received_at: new Date().toISOString(),
      ageMs: frame.ageMs ?? Math.max(0, Date.now() - frame.publishedAt),
    })
    if (timer.current != null) return
    timer.current = window.setTimeout(() => {
      timer.current = undefined
      const batch = pending.current
      pending.current = new Map()
      setChains(rows => {
        const next = new Map(rows.map(row => [row.chain_id, row]))
        for (const [id, update] of batch) {
          const old = next.get(id)
          if (!old || Date.parse(old.published_at) <= Date.parse(update.published_at)) next.set(id, update)
        }
        return [...next.values()]
      })
      setError('')
      setLoading(false)
    }, 100)
  })
  return { chains, loading, error }
}

// The socket is shared. Only the visible month retains a detailed frame.
export function useOptionPanelChain(chainId: string | undefined) {
  const [snapshot, setSnapshot] = useState<{ chain: OptionPanelChain; receivedAt: number }>()
  const [error, setError] = useState('')
  const [epoch, reconnect] = useState(0)
  function accept(chain: OptionPanelChain) {
    if (chain.chainId !== chainId) return
    const receivedAt = Date.now() - Math.max(0, chain.ageMs ?? (Date.now() - chain.publishedAt))
    setSnapshot(old => old && old.chain.chainId === chainId && old.chain.publishedAt >= chain.publishedAt
      ? old : { chain, receivedAt })
    setError('')
  }
  useMarketEvent(frame => {
    if (frame.type === 'market_connected') reconnect(n => n + 1)
    if (isOptionPanelChain(frame)) accept(frame)
  })
  useEffect(() => {
    if (!chainId) return
    let active = true
    fetchChain(chainId).then(chain => { if (active) accept(chain) })
      .catch(ex => { if (active) setError(String(ex)) })
    return () => { active = false }
  }, [chainId, epoch])
  return { chain: snapshot?.chain ?? null, receivedAt: snapshot?.receivedAt ?? null, error }
}
