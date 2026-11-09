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
  accountId: string
  symbol: string
  type: string
  net: number
  avg: number
  pnl: number | null
  delta: number | null
  gamma: number | null
  vega: number | null
  theta: number | null
  stale: boolean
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
  snapshotCount?: number
  accountCount?: number
  snapshotAsOf?: string | null
  positions: Array<{
    accountId: string
    instrumentId: string
    type: string
    netQty: number
    avgPrice: number
    lastPrice: number | null
    pnl: number | null
    delta: number | null
    gamma: number | null
    vega: number | null
    theta: number | null
    stale: boolean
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

function effectiveStatus(status: string | null, ts: string | null) {
  if (!ts) return 'STALE'
  if (Date.now() - new Date(ts).getTime() > 10_000) return 'STALE'
  return status
}

export default function Dashboard() {
  const navigate = useNavigate()
  const { alerts } = useStrategyAlerts(5000)
  const [environment, setEnvironment] = useState('ENV?')
  const [positions, setPositions] = useState<PositionRow[]>([])
  const [source, setSource] = useState<'API' | 'OFFLINE' | 'ERROR'>('API')
  const [dataError, setDataError] = useState('')
  const [indicators, setIndicators] = useState<IndicatorRow[]>([])
  const [indicatorsLoaded, setIndicatorsLoaded] = useState(false)
  const [portfolioLoaded, setPortfolioLoaded] = useState(false)
  const { indicators: liveIndicators, accountSnapshots, accountPositions } = useMarketData()
  const [portfolio, setPortfolio] = useState<ApiPortfolio | null>(null)
  const [strategies, setStrategies] = useState<StrategyRow[]>([])
  const [events, setEvents] = useState<AuditRow[]>([])

  useEffect(() => {
    apiGet<{ environment?: string }>('/api/v1/system/status')
      .then((status) => setEnvironment(status.environment ?? 'ENV?'))
      .catch(() => setEnvironment('ENV?'))
  }, [])

  useEffect(() => {
    let cancelled = false
    const load = () => {
      apiGetOrCache<ApiPortfolio>('/api/v1/portfolio/live', 'portfolio')
        .then((result) => {
          if (cancelled) return
          setPortfolio(result.data)
          setPositions(result.data.positions.map((row) => ({
            accountId: row.accountId,
            symbol: row.instrumentId,
            type: row.type === 'OPTION' ? '期权' : '期货',
            net: row.netQty,
            avg: row.avgPrice,
            pnl: row.pnl,
            delta: row.delta,
            gamma: row.gamma,
            vega: row.vega,
            theta: row.theta,
            stale: row.stale,
          })))
          setSource(result.source === 'OFFLINE' ? 'OFFLINE' : 'API')
        })
        .catch(() => {
          if (cancelled) return
          setPositions([])
          setSource('ERROR')
          setDataError('组合快照不可用，禁止基于此页面交易')
        })
        .finally(() => setPortfolioLoaded(true))
    }
    void load()
    return () => { cancelled = true }
  }, [])

  useEffect(() => {
    let cancelled = false
    apiGetOrCache<IndicatorRow[]>('/api/v1/indicators', 'indicators')
      .then((result) => { if (!cancelled) setIndicators(result.data) })
      .catch(() => {
        if (!cancelled) {
          setIndicators([])
          setDataError('指标数据不可用')
        }
      })
      .finally(() => { if (!cancelled) setIndicatorsLoaded(true) })
    return () => { cancelled = true }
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

  useEffect(() => {
    const snapshots = Object.values(accountSnapshots)
    if (snapshots.length === 0) return
    setPortfolio((current) => {
      if (!current) return current
      return {
        ...current,
        balance: snapshots.reduce((sum, row) => sum + row.equity, 0),
        available: snapshots.reduce((sum, row) => sum + row.available, 0),
        margin: snapshots.reduce((sum, row) => sum + row.margin, 0),
        source: snapshots.length < (current.accountCount ?? 0) ? 'PARTIAL' : 'LIVE',
        snapshotCount: snapshots.length,
        snapshotAsOf: snapshots
          .map((row) => row.asOf)
          .filter(Boolean)
          .sort()
          .at(-1) ?? current.snapshotAsOf,
      }
    })
  }, [accountSnapshots])

  useEffect(() => {
    const rows = Object.values(accountPositions)
    if (rows.length === 0) return
    setPositions(rows.map((row) => ({
      accountId: row.accountId,
      symbol: row.instrumentId,
      type: '期货',
      net: row.longQty - row.shortQty,
      avg: row.avgPrice,
      pnl: null,
      delta: null,
      gamma: null,
      vega: null,
      theta: null,
      stale: false,
    })))
  }, [accountPositions])

  if (!indicatorsLoaded || !portfolioLoaded) {
    return <PageSkeleton cards={4} />
  }

  return (
    <Stack spacing={2} data-testid="dashboard-page">
      <Box>
        <Typography variant="h5">交易驾驶舱</Typography>
        <Stack direction="row" spacing={1} alignItems="center">
          <Typography variant="caption" color="text.secondary">
            {environment} · 数据源：{portfolio?.source ?? source}
            {portfolio?.accountCount ? ` · 柜台快照 ${portfolio.snapshotCount ?? 0}/${portfolio.accountCount}` : ''}
            {portfolio?.snapshotAsOf ? ` · ${new Date(portfolio.snapshotAsOf).toLocaleTimeString('zh-CN')}` : ''}
          </Typography>
          <Chip size="small"
            color={['LIVE', 'API'].includes(portfolio?.source ?? source) ? 'success'
              : ['PARTIAL', 'OFFLINE'].includes(portfolio?.source ?? source) ? 'warning' : 'error'}
            label={portfolio?.source ?? source} />
        </Stack>
      </Box>

      {dataError && <Alert severity="error">{dataError}</Alert>}

      <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 2 }}>
        {(portfolio ? [
          { label: '组合 Delta', value: portfolio.delta.toFixed(1), hint: '阈值 200', tone: Math.abs(portfolio.delta) < 200 ? 'success' as const : 'warning' as const },
          { label: '组合 Vega', value: portfolio.vega.toFixed(1), hint: '阈值 5000', tone: Math.abs(portfolio.vega) < 5000 ? 'success' as const : 'warning' as const },
          { label: '柜台权益', value: portfolio.balance.toLocaleString('zh-CN', { maximumFractionDigits: 2 }), hint: `快照 ${portfolio.snapshotCount ?? 0}/${portfolio.accountCount ?? 0}`, tone: portfolio.source === 'PARTIAL' ? 'warning' as const : 'success' as const },
          { label: '保证金占用', value: portfolio.balance > 0 ? `${(portfolio.margin / portfolio.balance * 100).toFixed(1)}%` : '—', hint: `可用 ${portfolio.available.toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`, tone: (portfolio.balance > 0 && portfolio.margin / portfolio.balance > 0.8 ? 'warning' : 'success') as 'warning' | 'success' },
        ] : []).map((m) => (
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
                  <TableRow key={`${p.accountId}:${p.symbol}`} hover>
                    <TableCell>{p.symbol}</TableCell>
                    <TableCell>{p.type}</TableCell>
                    <TableCell align="right">{p.net}</TableCell>
                    <TableCell align="right">{p.avg.toFixed(2)}</TableCell>
                    <TableCell align="right" sx={{ color: p.pnl == null ? 'text.secondary'
                    : p.pnl >= 0 ? 'success.main' : 'error.main' }}>
                      {p.stale || p.pnl == null ? '—' : p.pnl.toFixed(2)}
                    </TableCell>
                    <TableCell align="right">{p.stale || p.delta == null ? '—' : p.delta.toFixed(1)}</TableCell>
                    <TableCell align="right">{p.stale || p.vega == null ? '—' : p.vega.toFixed(1)}</TableCell>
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
