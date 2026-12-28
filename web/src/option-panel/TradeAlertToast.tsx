import { fillIv, offsetLabel, type FillDetails } from './fill'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Box, Button, Card, CardContent, IconButton, Stack, Typography } from '@mui/material'
import CloseIcon from '@mui/icons-material/Close'
import { apiGet } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import { deskPalette } from '../vol-desk/theme'

/** One fill as GET /api/v1/trades/page returns it. */
type TradeRow = FillDetails & {
  account_id: string
  trade_id: string
  client_order_id: number
  strategy_id: string | null
  instrument_id: string
  side: string
  price: number
  qty: number
  fee: number
  /** Asia/Shanghai, 'YYYY-MM-DD HH:MM:SS'. */
  created_at: string
}

const tradeKey = (row: TradeRow) => JSON.stringify([row.account_id, row.trade_id])

type TradePage = { items: TradeRow[]; total: number }

const PAGE = '/api/v1/trades/page?page=1&size=50'

/** ag2702C6500 / ag2702-P-6500 / ag2702 → ag2702 */
export function chainOf(instrumentId: string): string | null {
  const match = /^[A-Za-z]+\d{4}/.exec(instrumentId)
  return match ? match[0] : null
}

type Notice = { trade: TradeRow; chain: string | null }

/**
 * A small window in the corner when a fill lands, so the trader can decide what
 * to do with the centre by hand; nothing here sends an order. The trades list
 * is read once on mount as the baseline, then once per `strategy-view/trade`
 * event the control plane broadcasts (the event carries no trade details), and
 * after a reconnect, for the fills missed meanwhile.
 */
export function TradeAlertToast() {
  const navigate = useNavigate()
  const [notices, setNotices] = useState<Notice[]>([])
  const seen = useRef<Set<string> | null>(null)
  const loading = useRef(false)
  const queued = useRef(false)
  const pending = useRef<number | null>(null)

  const reload = useCallback(() => {
    if (loading.current) { queued.current = true; return }
    loading.current = true
    apiGet<TradePage>(PAGE)
      .then((page) => {
        const baseline = seen.current
        if (baseline == null) {
          // the first read is history, not news
          seen.current = new Set(page.items.map(tradeKey))
          return
        }
        const fresh: TradeRow[] = []
        for (const row of page.items) {
          if (baseline.has(tradeKey(row))) continue
          baseline.add(tradeKey(row))
          fresh.push(row)
        }
        const byId = new Map(page.items.map(row => [tradeKey(row), row]))
        setNotices((current) => [
          ...fresh.map((trade) => ({ trade, chain: chainOf(trade.instrument_id) })),
          ...current.map((notice) => ({ ...notice, trade: byId.get(tradeKey(notice.trade)) ?? notice.trade })),
        ].slice(0, 5))
      })
      .catch(() => { /* the next event or a reload tries again */ })
      .finally(() => {
        loading.current = false
        if (queued.current) { queued.current = false; reload() }
      })
  }, [])

  useEffect(() => { reload() }, [reload])

  // several fills arrive together: one read shows them all
  useEffect(() => () => { if (pending.current != null) window.clearTimeout(pending.current) }, [])
  useMarketEvent((payload) => {
    if (pending.current != null || !(payload.type === 'fill_iv' || payload.type === 'market_connected'
      || (payload.type === 'strategy-view' && payload.reason === 'trade'))) return
    pending.current = window.setTimeout(() => { pending.current = null; reload() }, 300)
  })

  const dismiss = (tradeId: string) =>
    setNotices((current) => current.filter((notice) => tradeKey(notice.trade) !== tradeId))
  const open = (notice: Notice) => {
    dismiss(tradeKey(notice.trade))
    navigate(notice.chain
      ? `/option-panel/${encodeURIComponent(notice.chain)}?tab=adjust&instrument=${encodeURIComponent(notice.trade.instrument_id)}&strategy=${encodeURIComponent(notice.trade.strategy_id ?? "")}`
      : '/option-panel')
  }

  if (notices.length === 0) return null
  return (
    <Box data-testid="trade-alert"
      sx={{ position: 'fixed', right: 16, bottom: 16, zIndex: (theme) => theme.zIndex.snackbar, width: 320 }}>
      <Stack spacing={1}>
        {notices.map((notice) => {
          const { trade } = notice
          const buy = trade.side.toUpperCase().startsWith('B')
          return (
            <Card key={tradeKey(trade)} variant="outlined"
              sx={{ borderColor: deskPalette.warn, boxShadow: 6, bgcolor: deskPalette.card }}>
              <CardContent sx={{ p: 1.5, '&:last-child': { pb: 1.5 } }}>
                <Stack direction="row" alignItems="center" spacing={1}>
                  <Typography variant="subtitle2" sx={{ fontWeight: 700, flex: 1 }}>
                    新成交 · {trade.created_at.slice(11)}
                  </Typography>
                  <IconButton size="small" aria-label="关闭" onClick={() => dismiss(tradeKey(trade))}>
                    <CloseIcon fontSize="inherit" />
                  </IconButton>
                </Stack>
                <Typography variant="body2" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                  {trade.instrument_id} ·{' '}
                  <span style={{ color: buy ? deskPalette.buy : deskPalette.sell, fontWeight: 700 }}>
                    {buy ? '买' : '卖'}
                  </span>
                  {' '}{offsetLabel(trade.offset_flag)}
                </Typography>
                <Typography variant="body2" sx={{ my: 1, p: 1, bgcolor: deskPalette.canvas }}>
                  {Number(trade.price)} × {trade.qty} 手　 成交时 IV　<b>{fillIv(trade.fill_iv)}</b>
                </Typography>
                <Typography variant="caption" color="text.secondary">
                  {trade.strategy_id ?? '—'} · 策略不会自动对价平，请手动核对中枢
                </Typography>
                <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
                  <Button size="small" variant="contained" onClick={() => open(notice)}>去调中枢</Button>
                  <Button size="small" onClick={() => dismiss(tradeKey(trade))}>关闭</Button>
                </Stack>
              </CardContent>
            </Card>
          )
        })}
      </Stack>
    </Box>
  )
}
