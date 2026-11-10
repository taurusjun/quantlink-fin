import { useEffect, useMemo, useRef, useState } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { apiGet } from '../api/client'
import {
  Alert, Box, Card, CardContent, Chip, MenuItem, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material'
import { formatDateTime } from '../utils/format'

type Account = {
  id: string
  name: string
  balance: number
  available: number
  margin: number
}

type Position = {
  instrument_id: string
  long_qty: number
  short_qty: number
  today_long: number
  today_short: number
  yesterday_long: number
  yesterday_short: number
  long_avg_price: number
  short_avg_price: number
}

type Trade = {
  trade_id: string
  instrument_id: string
  side: string
  price: number
  qty: number
  fee: number
  trading_day: string
  created_at: string
}

type Settlement = {
  trading_day: string
  total_pnl: number
  margin: number
  created_at: string
}

type Summary = {
  account: Account
  positions: Position[]
  trades: Trade[]
  settlements: Settlement[]
}

function num(value: number | null | undefined, digits = 2) {
  return value == null ? '—' : Number(value).toLocaleString('zh-CN', { maximumFractionDigits: digits })
}

export default function Accounting() {
  const [accounts, setAccounts] = useState<Account[]>([])
  const [accountId, setAccountId] = useState('')
  const [summary, setSummary] = useState<Summary | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    apiGet<Account[]>('/api/v1/accounts/config')
      .then((rows) => {
        setAccounts(rows)
        setAccountId((current) => current || rows[0]?.id || '')
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载账户失败'))
  }, [])

  // P1-07: refresh on the global WS event instead of a 5s poll.
  const [reloadTick, setReloadTick] = useState(0)
  const reloadTimer = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    if (payload.type !== 'account_snapshot' && payload.type !== 'strategy-view') return
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
    reloadTimer.current = window.setTimeout(() => setReloadTick((n) => n + 1), 1000)
  })
  useEffect(() => () => {
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
  }, [])

  useEffect(() => {
    if (!accountId) return
    let cancelled = false
    const load = () => {
      apiGet<Summary>(`/api/v1/accounting/summary?accountId=${encodeURIComponent(accountId)}`)
        .then((data) => { if (!cancelled) { setSummary(data); setError('') } })
        .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '加载账务失败') })
    }
    void load()
    return () => { cancelled = true }
  }, [accountId, reloadTick])

  const account = summary?.account
  const totals = useMemo(() => {
    const fee = summary?.trades.reduce((sum, row) => sum + Number(row.fee ?? 0), 0) ?? 0
    return { fee }
  }, [summary])

  return (
    <Stack spacing={2} data-testid="accounting-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">账务与结算</Typography>
          <Typography variant="caption" color="text.secondary">
            账户权益、可用、占用、today/yesterday 持仓、逐笔手续费与结算历史
          </Typography>
        </Box>
        <TextField select size="small" label="账户" value={accountId}
          onChange={(event) => setAccountId(event.target.value)} sx={{ minWidth: 220 }}>
          {accounts.map((row) => (
            <MenuItem key={row.id} value={row.id}>{row.id} · {row.name}</MenuItem>
          ))}
        </TextField>
      </Stack>
      {error && <Alert severity="error">{error}</Alert>}
      {!account && !error && <Alert severity="info">暂无账户数据</Alert>}

      {account && (
        <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.5 }}>
          {[
            ['账户权益', num(account.balance)],
            ['可用资金', num(account.available)],
            ['占用保证金', num(account.margin)],
            ['区间手续费', num(totals.fee)],
          ].map(([label, value]) => (
            <Card key={label} variant="outlined">
              <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                <Typography variant="caption" color="text.secondary">{label}</Typography>
                <Typography sx={{ fontSize: 22, fontWeight: 700 }}>{value}</Typography>
              </CardContent>
            </Card>
          ))}
        </Box>
      )}

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>持仓 today / yesterday</Typography>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>合约</TableCell><TableCell align="right">多</TableCell>
              <TableCell align="right">空</TableCell><TableCell align="right">今多</TableCell>
              <TableCell align="right">今空</TableCell><TableCell align="right">昨多</TableCell>
              <TableCell align="right">昨空</TableCell><TableCell align="right">多均价</TableCell>
              <TableCell align="right">空均价</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {summary?.positions.map((row) => (
                <TableRow key={row.instrument_id}>
                  <TableCell>{row.instrument_id}</TableCell>
                  <TableCell align="right">{row.long_qty}</TableCell>
                  <TableCell align="right">{row.short_qty}</TableCell>
                  <TableCell align="right">{row.today_long}</TableCell>
                  <TableCell align="right">{row.today_short}</TableCell>
                  <TableCell align="right">{row.yesterday_long}</TableCell>
                  <TableCell align="right">{row.yesterday_short}</TableCell>
                  <TableCell align="right">{num(row.long_avg_price, 4)}</TableCell>
                  <TableCell align="right">{num(row.short_avg_price, 4)}</TableCell>
                </TableRow>
              ))}
              {!summary?.positions.length && (
                <TableRow><TableCell colSpan={9} align="center">无持仓</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>最近成交与手续费</Typography>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>时间</TableCell><TableCell>合约</TableCell><TableCell>方向</TableCell>
              <TableCell align="right">价格</TableCell><TableCell align="right">数量</TableCell>
              <TableCell align="right">手续费</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {summary?.trades.map((row) => (
                <TableRow key={row.trade_id}>
                  <TableCell>{formatDateTime(row.created_at)}</TableCell>
                  <TableCell>{row.instrument_id}</TableCell>
                  <TableCell><Chip size="small" color={row.side === 'B' ? 'success' : 'error'} label={row.side} /></TableCell>
                  <TableCell align="right">{num(row.price, 4)}</TableCell>
                  <TableCell align="right">{row.qty}</TableCell>
                  <TableCell align="right">{num(row.fee, 4)}</TableCell>
                </TableRow>
              ))}
              {!summary?.trades.length && (
                <TableRow><TableCell colSpan={6} align="center">无成交</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>结算历史</Typography>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>交易日</TableCell><TableCell align="right">总盈亏</TableCell>
              <TableCell align="right">保证金</TableCell><TableCell>结算时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {summary?.settlements.map((row) => (
                <TableRow key={String(row.trading_day)}>
                  <TableCell>{String(row.trading_day)}</TableCell>
                  <TableCell align="right">{num(row.total_pnl)}</TableCell>
                  <TableCell align="right">{num(row.margin)}</TableCell>
                  <TableCell>{formatDateTime(row.created_at)}</TableCell>
                </TableRow>
              ))}
              {!summary?.settlements.length && (
                <TableRow><TableCell colSpan={4} align="center">无结算记录</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
    </Stack>
  )
}
