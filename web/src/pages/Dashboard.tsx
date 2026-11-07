import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet, apiGetOrCache } from '../api/client'
import { useMarketData } from '../hooks/useMarketData'
import { useStrategyAlerts } from '../hooks/useStrategyAlerts'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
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
  { label: '组合浮动 PNL', value: '+12,840.00', hint: '已实现 +4,120 / 浮盈 +8,720', tone: 'success' as const },
  { label: '保证金占用', value: '38.2%', hint: '可用 1,236,400', tone: 'warning' as const },
]

const mockPositions: PositionRow[] = [
  { symbol: 'au2612', type: '期货', net: 2, avg: 918.42, pnl: 1820.0, delta: 2000, gamma: 0, vega: 0, theta: 0 },
  { symbol: 'au2612C920', type: '期权', net: -6, avg: 8.12, pnl: -420.0, delta: -2700, gamma: -10, vega: -720, theta: 20 },
  { symbol: 'au2612P900', type: '期权', net: 4, avg: 5.36, pnl: 680.0, delta: -1600, gamma: 8, vega: 480, theta: -12 },
  { symbol: 'ag2612', type: '期货', net: -1, avg: 7821.0, pnl: -310.0, delta: -15, gamma: 0, vega: 0, theta: 0 },
]

type StrategyRow = {
  id: string
  name?: string
  strategy_type: string
  status: string
  deployment_status?: string
  target?: string | null
}

type AuditRow = {
  actor: string
  action: string
  target: string
  created_at: string
}

type PositionRow = {
  symbol: string
  type: string
  net: number
  avg: number
  pnl: number
  delta: number
  gamma: number
  vega: number
  theta: number
}

type CalendarStatus = {
  available: boolean
  today: string
  todayTradingDay: boolean
  nextTradingDay: string
  nextGapDays: number | null
  nightSessionOk: boolean
}

type ApiPortfolio = {
  balance: number
  available: number
  margin: number
  pnl: number
  delta: number
  gamma: number
  vega: number
  theta: number
  source: string
  positions: Array<{
    instrumentId: string
    type: string
    netQty: number
    avgPrice: number
    lastPrice: number
    pnl: number
    delta: number
    gamma: number
    vega: number
    theta: number
  }>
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

function effectiveStatus(status: string | null, ts: string | null) {
  if (!ts) return 'STALE'
  if (Date.now() - new Date(ts).getTime() > 10_000) return 'STALE'
  return status
}

export default function Dashboard() {
  const navigate = useNavigate()
  const { alerts } = useStrategyAlerts(5000)
  const [calendar, setCalendar] = useState<CalendarStatus | null>(null)
  const [positions, setPositions] = useState<PositionRow[]>([])
  const [positionsLoaded, setPositionsLoaded] = useState(false)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [indicators, setIndicators] = useState<IndicatorRow[]>([])
  const [indicatorsLoaded, setIndicatorsLoaded] = useState(false)
  const [portfolioLoaded, setPortfolioLoaded] = useState(false)
  const { indicators: liveIndicators } = useMarketData()
  const [portfolio, setPortfolio] = useState<ApiPortfolio | null>(null)
  const [strategies, setStrategies] = useState<StrategyRow[]>([])
  const [events, setEvents] = useState<AuditRow[]>([])

  useEffect(() => {
    let cancelled = false
    const load = () => {
      apiGetOrCache<ApiPortfolio>('/api/v1/portfolio/live', 'portfolio')
        .then((result) => {
          if (cancelled) return
          setPortfolio(result.data)
          setPositions(result.data.positions.map((row) => ({
            symbol: row.instrumentId,
            type: row.type === 'OPTION' ? '期权' : '期货',
            net: row.netQty,
            avg: row.avgPrice,
            pnl: row.pnl,
            delta: row.delta,
            gamma: row.gamma,
            vega: row.vega,
            theta: row.theta,
          })))
          setSource(result.source === 'OFFLINE' ? 'OFFLINE' : 'API')
        })
        .catch(() => { setPositions(mockPositions) })
        .finally(() => setPortfolioLoaded(true))
    }
    void load()
    const timer = window.setInterval(load, 2000)
    return () => { cancelled = true; window.clearInterval(timer) }
  }, [])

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
          delta: 0,
          gamma: 0,
          vega: 0,
          theta: 0,
        })))
        setSource(result.source)
      })
      .catch(() => { setPositions(mockPositions); setSource('MOCK') })
      .finally(() => setPositionsLoaded(true))
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    let cancelled = false
    apiGetOrCache<IndicatorRow[]>('/api/v1/indicators', 'indicators')
      .then((result) => { if (!cancelled) setIndicators(result.data) })
      .catch(() => { if (!cancelled) setIndicators(mockIndicators) })
      .finally(() => { if (!cancelled) setIndicatorsLoaded(true) })
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    void apiGet<CalendarStatus>('/api/v1/calendar/status')
      .then(setCalendar)
      .catch(() => setCalendar(null))
  }, [])

  useEffect(() => {
    let cancelled = false
    void apiGetOrCache<StrategyRow[]>('/api/v1/strategies', 'strategies')
      .then((result) => { if (!cancelled) setStrategies(result.data) })
      .catch(() => { if (!cancelled) setStrategies([]) })
    void apiGetOrCache<AuditRow[]>('/api/v1/audit', 'audit')
      .then((result) => { if (!cancelled) setEvents(result.data) })
      .catch(() => { if (!cancelled) setEvents([]) })
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    setIndicators((current) => current.map((row) => {
      const live = liveIndicators[row.id]
      if (!live) return row
      return { ...row, value: live.value, status: live.status, value_ts: new Date(live.timestampMs).toISOString() }
    }))
  }, [liveIndicators])

  if (!positionsLoaded || !indicatorsLoaded || !portfolioLoaded) {
    return <PageSkeleton cards={4} />
  }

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

      {calendar && (
        <Alert
          severity={calendar.todayTradingDay ? 'info' : 'warning'}
          action={<Button size="small" color="inherit" onClick={() => navigate('/calendar')}>查看日历</Button>}
        >
          {calendar.todayTradingDay
            ? `今天是交易日 · 下一交易日 ${calendar.nextTradingDay}（${calendar.nextGapDays ?? '—'} 天后）· ${calendar.nightSessionOk ? '夜盘允许' : '夜盘取消'}`
            : `今天休市 · 下一交易日 ${calendar.nextTradingDay || '无'}（${calendar.nextGapDays ?? '—'} 天后）`}
        </Alert>
      )}

      <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 2 }}>
        {(portfolio ? [
          { label: '组合 Delta', value: portfolio.delta.toFixed(1), hint: `Gamma ${portfolio.gamma.toFixed(2)}`, tone: Math.abs(portfolio.delta) < 200 ? 'success' as const : 'warning' as const },
          { label: '组合 Vega', value: portfolio.vega.toFixed(1), hint: `Theta ${portfolio.theta.toFixed(1)}`, tone: Math.abs(portfolio.vega) < 5000 ? 'success' as const : 'warning' as const },
          { label: '组合浮动 PNL', value: portfolio.pnl.toLocaleString('zh-CN', { maximumFractionDigits: 2 }), hint: `权益 ${portfolio.balance.toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`, tone: portfolio.pnl >= 0 ? 'success' as const : 'error' as const },
          { label: '保证金占用', value: `${(portfolio.margin / portfolio.balance * 100).toFixed(1)}%`, hint: `可用 ${portfolio.available.toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`, tone: 'warning' as const },
        ] : metrics).map((m) => (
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
                    label={effectiveStatus(indicator.status, indicator.value_ts) ?? 'N/A'}
                    color={effectiveStatus(indicator.status, indicator.value_ts) === 'OK' ? 'success'
                      : effectiveStatus(indicator.status, indicator.value_ts) === 'WARN' ? 'warning'
                      : effectiveStatus(indicator.status, indicator.value_ts) === 'CRIT' ? 'error' : 'default'}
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
                  <TableCell align="right">Delta</TableCell>
                  <TableCell align="right">Vega</TableCell>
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
                    <TableCell align="right">{p.delta.toFixed(1)}</TableCell>
                    <TableCell align="right">{p.vega.toFixed(1)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
              <Typography variant="subtitle1">策略提醒</Typography>
              <Chip
                size="small"
                color={alerts.length ? 'warning' : 'default'}
                label={`${alerts.length} 条待处理`}
              />
            </Stack>
            <Divider sx={{ mb: 1 }} />
            {alerts.slice(0, 3).map((alert) => (
              <Stack key={alert.alert_id} direction="row" justifyContent="space-between" sx={{ mb: 0.75 }}>
                <Typography variant="body2">
                  {alert.strategy_id} · {alert.instrument_id} {alert.side} {alert.qty}@{alert.price.toFixed(2)}
                </Typography>
                <Typography variant="caption" color="text.secondary">
                  {new Date(alert.created_at).toLocaleTimeString('zh-CN')}
                </Typography>
              </Stack>
            ))}
            {alerts.length === 0 && (
              <Typography variant="body2" color="text.secondary">暂无 INACTIVE 策略触发</Typography>
            )}
            {alerts.length > 0 && (
              <Button size="small" sx={{ mt: 1, px: 0 }} onClick={() => navigate('/strategy-view')}>
                查看并处理触发策略
              </Button>
            )}
            <Divider sx={{ my: 1.5 }} />
            <Typography variant="subtitle1" sx={{ mb: 1 }}>
              策略状态
            </Typography>
            <Divider sx={{ mb: 1 }} />
            <Stack spacing={1.5}>
              {strategies.slice(0, 4).map((strategy) => (
                <Stack key={strategy.id} direction="row" justifyContent="space-between">
                  <Typography variant="body2">
                    {strategy.strategy_type} / {strategy.target ?? '-'}
                  </Typography>
                  <Chip
                    size="small"
                    color={strategy.deployment_status === 'ACTIVE' ? 'success'
                      : strategy.deployment_status === 'INACTIVE' ? 'warning'
                        : strategy.deployment_status === 'FAILED' ? 'error' : 'default'}
                    label={strategy.deployment_status ?? 'UNDEPLOYED'}
                  />
                </Stack>
              ))}
              {strategies.length === 0 && (
                <Typography variant="body2" color="text.secondary">暂无策略</Typography>
              )}
              <Divider />
              <Typography variant="caption" color="text.secondary">
                最近事件
              </Typography>
              {events.slice(0, 3).map((event, index) => (
                <Typography key={`${event.created_at}-${index}`} variant="body2">
                  {new Date(event.created_at).toLocaleTimeString('zh-CN', { hour12: false })}{' '}
                  {event.action} {event.target}
                </Typography>
              ))}
              {events.length === 0 && (
                <Typography variant="body2" color="text.secondary">暂无事件</Typography>
              )}
            </Stack>
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}
