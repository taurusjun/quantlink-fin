import { fillIv, offsetLabel, type FillDetails } from './fill'
import { useCallback, useEffect, useRef, useState } from 'react'
import {
  Alert, Card, CardContent, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography,
} from '@mui/material'
import { apiGet } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import { deskPalette } from '../vol-desk/theme'

export type SessionTrade = FillDetails & {
  trade_id: string
  client_order_id: number
  strategy_id: string | null
  instrument_id: string
  side: string
  price: number
  qty: number
  fee: number
  traded_at: number
}

export type SessionTrades = {
  sessionStart: number
  nextSessionStart: number | null
  items: SessionTrade[]
  truncated: boolean
}

const shanghai = (ms: number, options: Intl.DateTimeFormatOptions) =>
  new Date(ms).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false, ...options })

/**
 * The chain's fills since the session began. Read again when the control plane says a fill was
 * stored, and when the next session starts; never polled.
 */
export function useSessionTrades(chainId: string | undefined, strategyId: string | null) {
  const [trades, setTrades] = useState<SessionTrades | null>(null)
  const [error, setError] = useState('')
  const request = useRef(0)
  const load = useCallback(() => {
    if (!chainId) return
    const mine = ++request.current
    const filter = strategyId ? `?strategyId=${encodeURIComponent(strategyId)}` : ''
    apiGet<SessionTrades>(`/api/v1/option-panel/${encodeURIComponent(chainId)}/session-trades${filter}`)
      .then((next) => { if (mine === request.current) { setTrades(next); setError('') } })
      .catch((ex) => { if (mine === request.current) setError(ex instanceof Error ? ex.message : '成交加载失败') })
  }, [chainId, strategyId])

  useEffect(() => {
    setTrades(null)
    load()
    return () => { request.current++ }
  }, [load])

  const next = trades?.nextSessionStart ?? null
  useEffect(() => {
    // a timer longer than 24 days fires at once; no session break is that long
    const wait = next == null ? 0 : next - Date.now() + 1_000
    if (wait <= 0 || wait > 2_000_000_000) return
    const timer = window.setTimeout(load, wait)
    return () => window.clearTimeout(timer)
  }, [next, load])

  // several fills arrive together: one read shows them all
  const pending = useRef<number | null>(null)
  useEffect(() => () => {
    if (pending.current != null) window.clearTimeout(pending.current)
    pending.current = null
  }, [load])
  useMarketEvent((payload) => {
    if (payload.type === 'fill_iv' && strategyId && payload.strategyId !== strategyId) return
    if (pending.current != null || !(payload.type === 'fill_iv' || payload.type === 'market_connected'
      || (payload.type === 'strategy-view' && payload.reason === 'trade'))) return
    pending.current = window.setTimeout(() => { pending.current = null; load() }, 300)
  })
  return { trades, error }
}

export function SessionTradesCard({ trades, error }: { trades: SessionTrades | null; error: string }) {
  return (
    <Card variant="outlined" sx={{ borderColor: deskPalette.border }}>
      <CardContent sx={{ p: 0, '&:last-child': { pb: 0 } }}>
        <Typography variant="body2" color="text.secondary" sx={{ px: 2, py: 1 }}>
          {trades
            ? `本 session 自 ${shanghai(trades.sessionStart, { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })} 起 · ${trades.truncated ? '只显示最近 ' : ''}${trades.items.length} 笔`
            : error ? '' : '读取中'}
        </Typography>
        {error && <Alert severity="error">{error}</Alert>}
        <TableContainer sx={{ maxHeight: 420 }}>
          <Table size="small" stickyHeader sx={{ '& th, & td': { px: 0.7, py: 0.6, fontSize: 13, whiteSpace: 'nowrap' } }} data-testid="session-trades">
            <TableHead>
              <TableRow>
                <TableCell>时间</TableCell><TableCell>合约</TableCell><TableCell>买卖</TableCell><TableCell>开/平</TableCell>
                <TableCell align="right">价格</TableCell><TableCell align="right">手数</TableCell>
                <TableCell align="right">成交时 IV</TableCell><TableCell align="right">手续费</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {trades?.items.length === 0 && (
                <TableRow><TableCell colSpan={8} sx={{ color: deskPalette.textSecondary }}>本 session 还没有成交</TableCell></TableRow>
              )}
              {trades?.items.map((row) => {
                const buy = row.side.toUpperCase().startsWith('B')
                return (
                  <TableRow key={`${row.trade_id}-${row.client_order_id}-${row.traded_at}`} hover
                    sx={{ '& td': { fontVariantNumeric: 'tabular-nums' } }}>
                    <TableCell>{shanghai(row.traded_at, { hour: '2-digit', minute: '2-digit', second: '2-digit' })}</TableCell>
                    <TableCell>{row.instrument_id}</TableCell>
                    <TableCell sx={{ color: buy ? deskPalette.buy : deskPalette.sell, fontWeight: 600 }}>{buy ? '买' : '卖'}</TableCell>
                    <TableCell>{offsetLabel(row.offset_flag)}</TableCell>
                    <TableCell align="right">{Number(row.price)}</TableCell>
                    <TableCell align="right">{row.qty}</TableCell>
                    <TableCell align="right"><b>{fillIv(row.fill_iv)}</b></TableCell>
                    <TableCell align="right">{Number(row.fee).toFixed(2)}</TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </TableContainer>
      </CardContent>
    </Card>
  )
}
