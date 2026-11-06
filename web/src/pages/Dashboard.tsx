import { useEffect, useState } from 'react'
import { apiGetOrCache } from '../api/client'
import { useMarketData } from '../hooks/useMarketData'
import {
  Box,
  Card,
  CardContent,
  Chip,
  Divider,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material'

const metrics = [
  { label: '组合 Delta', value: '+128.4', hint: '限额 ±200', tone: 'success' as const },
  { label: '组合 Vega', value: '-3,240', hint: '限额 ±5,000', tone: 'success' as const },
  { label: '当日 PNL', value: '+12,840.00', hint: '已实现 +4,120 / 浮盈 +8,720', tone: 'success' as const },
  { label: '保证金占用', value: '38.2%', hint: '可用 1,236,400', tone: 'warning' as const },
]

const mockPositions = [
  { symbol: 'au2612', type: '期货', net: 2, avg: 918.42, pnl: 1820.0 },
  { symbol: 'au2612C920', type: '期权', net: -6, avg: 8.12, pnl: -420.0 },
  { symbol: 'au2612P900', type: '期权', net: 4, avg: 5.36, pnl: 680.0 },
  { symbol: 'ag2612', type: '期货', net: -1, avg: 7821.0, pnl: -310.0 },
]

type PositionRow = {
  symbol: string
  type: string
  net: number
  avg: number
  pnl: number
}

type IndicatorRow = {
  id: string
  name: string
  unit: string
  value: number | null
  status: string | null
  color: string
  value_ts: string | null
}

const mockIndicators: IndicatorRow[] = [
  { id: 'iv_atm_au', name: 'AU 平值 IV', unit: '%', value: 19.2, status: 'OK', color: '#f5a623', value_ts: new Date().toISOString() },
  { id: 'iv_rank_au', name: 'AU IV Rank', unit: '0-100', value: 63.5, status: 'OK', color: '#4fc3f7', value_ts: new Date().toISOString() },
  { id: 'rr25_au', name: 'AU 25Δ RR', unit: 'vol pt', value: 1.8, status: 'OK', color: '#ab47bc', value_ts: new Date().toISOString() },
  { id: 'spread_au', name: 'AU 盘口价差', unit: 'tick', value: 1, status: 'OK', color: '#26a69a', value_ts: new Date().toISOString() },
  { id: 'delta_pf', name: '组合 Delta', unit: '元', value: 128.4, status: 'OK', color: '#ffb74d', value_ts: new Date().toISOString() },
  { id: 'vega_pf', name: '组合 Vega', unit: '元/vol', value: -3240, status: 'WARN', color: '#ef5350', value_ts: new Date().toISOString() },
]

type ApiPosition = {
  instrument_id: string
  long_qty: number
  short_qty: number
  avg_price: number
}

export default function Dashboard() {
  const [positions, setPositions] = useState<PositionRow[]>(mockPositions)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [indicators, setIndicators] = useState<IndicatorRow[]>(mockIndicators)
  const { indicators: liveIndicators } = useMarketData()

  useEffect(() => {
    let cancelled = false
    apiGetOrCache<ApiPosition[]>('/api/v1/positions', 'positions')
      .then((result) => {
        const rows = result.data
        if (cancelled || rows.length === 0) return
        setPositions(rows.map((row) => ({
          symbol: row.instrument_id,
          type: /[CP]\d+$/.test(row.instrument_id) ? '期权' : '期货',
          net: row.long_qty - row.short_qty,
          avg: Number(row.avg_price),
          pnl: 0,
        })))
        setSource(result.source)
      })
      .catch(() => setSource('MOCK'))
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    let cancelled = false
    apiGetOrCache<IndicatorRow[]>('/api/v1/indicators', 'indicators')
      .then((result) => { if (!cancelled) setIndicators(result.data) })
      .catch(() => { if (!cancelled) setIndicators(mockIndicators) })
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    setIndicators((current) => current.map((row) => {
      const live = liveIndicators[row.id]
      if (!live) return row
      return { ...row, value: live.value, status: live.status, value_ts: new Date(live.timestampMs).toISOString() }
    }))
  }, [liveIndicators])

  return (
    <Stack spacing={2} data-testid="dashboard-page">
      <Box>
        <Typography variant="h5">交易驾驶舱</Typography>
        <Stack direction="row" spacing={1} alignItems="center">
          <Typography variant="caption" color="text.secondary">
            SIM · 数据源：Replay + SyntheticOptionChain
          </Typography>
          <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'default'} label={source} />
        </Stack>
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 2 }}>
        {metrics.map((m) => (
          <Card key={m.label} variant="outlined">
            <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
              <Typography variant="caption" color="text.secondary">
                {m.label}
              </Typography>
              <Typography variant="h6" sx={{ my: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {m.value}
              </Typography>
              <Chip size="small" color={m.tone} label={m.hint} variant="outlined" />
            </CardContent>
          </Card>
        ))}
      </Box>

      <Box>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="subtitle1">关键指标</Typography>
          <Typography variant="caption" color="text.secondary">
            同一 indicator_id 被驾驶舱/期权链/策略共同引用
          </Typography>
        </Stack>
        <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(6, minmax(0, 1fr))', gap: 2 }}>
          {indicators.slice(0, 6).map((indicator) => (
            <Card key={indicator.id} variant="outlined">
              <CardContent sx={{ py: 1.25, '&:last-child': { pb: 1.25 } }}>
                <Stack direction="row" justifyContent="space-between" alignItems="center">
                  <Typography variant="caption" color="text.secondary" noWrap>
                    {indicator.name}
                  </Typography>
                  <Chip
                    size="small"
                    label={indicator.status ?? 'N/A'}
                    color={indicator.status === 'OK' ? 'success' : indicator.status === 'WARN' ? 'warning' : 'default'}
                    sx={{ height: 18, fontSize: 10 }}
                  />
                </Stack>
                <Stack direction="row" alignItems="baseline" spacing={0.5} sx={{ mt: 0.5 }}>
                  <Typography sx={{ fontSize: 24, fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>
                    {indicator.value === null ? '—' : indicator.value.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}
                  </Typography>
                  <Typography variant="caption" color="text.secondary">{indicator.unit}</Typography>
                </Stack>
                <Typography variant="caption" color="text.secondary">
                  {indicator.value_ts ? new Date(indicator.value_ts).toLocaleTimeString('zh-CN') : '无数据'}
                </Typography>
              </CardContent>
            </Card>
          ))}
        </Box>
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1.2fr 0.8fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 1 }}>
              <Typography variant="subtitle1">当前持仓</Typography>
              <Chip size="small" label={`${positions.length} 个合约`} />
            </Stack>
            <Divider sx={{ mb: 1 }} />
            <Table size="small" data-testid="position-table">
              <TableHead>
                <TableRow>
                  <TableCell>合约</TableCell>
                  <TableCell>类型</TableCell>
                  <TableCell align="right">净持仓</TableCell>
                  <TableCell align="right">均价</TableCell>
                  <TableCell align="right">浮动 PNL</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {positions.map((p) => (
                  <TableRow key={p.symbol} hover>
                    <TableCell>{p.symbol}</TableCell>
                    <TableCell>{p.type}</TableCell>
                    <TableCell align="right">{p.net}</TableCell>
                    <TableCell align="right">{p.avg.toFixed(2)}</TableCell>
                    <TableCell align="right" sx={{ color: p.pnl >= 0 ? 'success.main' : 'error.main' }}>
                      {p.pnl.toFixed(2)}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" sx={{ mb: 1 }}>
              策略状态
            </Typography>
            <Divider sx={{ mb: 1 }} />
            <Stack spacing={1.5}>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">option_quoting / au2612</Typography>
                <Chip size="small" color="success" label="ACTIVE" />
              </Stack>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">simple_hedging / au2612</Typography>
                <Chip size="small" color="success" label="ACTIVE" />
              </Stack>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">futures_pair / ag2612</Typography>
                <Chip size="small" color="default" label="SHADOW" />
              </Stack>
              <Divider />
              <Typography variant="caption" color="text.secondary">
                最近事件
              </Typography>
              <Typography variant="body2">09:29:58 期权报价更新 au2612C920 8.10/8.18</Typography>
              <Typography variant="body2">09:29:57 期货对冲成交 au2612 SELL 1 @ 918.4</Typography>
              <Typography variant="body2">09:29:55 组合 Delta 超过阈值，触发对冲</Typography>
            </Stack>
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}
