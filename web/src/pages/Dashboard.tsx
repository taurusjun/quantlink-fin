import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet } from '../api/client'
import { scopedTickKey, useMarketData } from '../hooks/useMarketData'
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
import RefreshIcon from '@mui/icons-material/Refresh'

type Strategy = {
  id: string
  name: string
  strategyType: string
  target?: string | null
  status: string
  strategyStatus: string
  deploymentStatus: string
  deploymentState?: string | null
  version: string
  currentVersion?: string | null
  accountId?: string | null
  accountName?: string | null
  counterpartyId?: string | null
  counterpartyName?: string | null
  positionQty?: number
  openOrders?: number
  unassignedCount?: number
  exchanges?: string[]
  pnl?: number | null
  pnlSource?: string | null
  pnlAsOf?: string | null
  indicators?: Indicator[]
}

type Account = {
  id: string
  name: string
  counterpartyId?: string | null
  counterpartyName?: string | null
  balance?: number
  available?: number
  margin?: number
  positionRows?: number
}

type RuntimeRiskReport = {
  accountId: string
  available?: boolean
  utilization?: number | null
  asOf?: string
}

type Overview = {
  generatedAt: string
  strategies: Strategy[]
  accounts: Account[]
  summary: {
    strategyCount: number
    accountCount: number
    unassignedCount: number
    unassignedQty: number
    orderCount?: number
    fillCount?: number
    rejectCount?: number
    recentRejectCount?: number
    lastRejectAt?: string | null
    rejectReason?: string | null
    blockingAlertCount?: number
    blockingAlertReason?: string | null
  }
}

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol?: string
  strategy_id?: string | null
  unit?: string
  value?: number | null
  status?: string | null
  value_ts?: string | null
}

function statusColor(status?: string | null): 'success' | 'warning' | 'error' | 'default' {
  const value = (status ?? '').toUpperCase()
  if (['ACTIVE', 'RUNNING', 'VALIDATED', 'BOUND', 'LIVE'].includes(value)) return 'success'
  if (['FAILED', 'ERROR', 'MISMATCH', 'FENCED', 'STOPPED'].includes(value)) return 'error'
  if (['PENDING', 'DEPLOYING', 'DRAFT', 'INACTIVE', 'PARTIAL', 'STALE'].includes(value)) return 'warning'
  return 'default'
}

function money(value: unknown) {
  if (value == null || !Number.isFinite(Number(value))) return '—'
  return Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}

function pnlColor(value: unknown) {
  const number = Number(value)
  if (!Number.isFinite(number) || number === 0) return 'text.secondary'
  return number > 0 ? 'success.main' : 'error.main'
}

export default function Dashboard() {
  const navigate = useNavigate()
  const kiosk = new URLSearchParams(window.location.search).get('kiosk') === '1'
  const [riskReports, setRiskReports] = useState<RuntimeRiskReport[]>([])
  const { alerts } = useStrategyAlerts(30_000)
  const {
    strategyPnl,
    indicators: liveIndicators,
    accountSnapshots,
    accountPositions,
    ticks,
    portfolio,
    connected,
  } = useMarketData()
  const [overview, setOverview] = useState<Overview | null>(null)
  const accountKey = (overview?.accounts ?? []).map((account) => account.id).join(',')
  useEffect(() => {
    if (!accountKey) { setRiskReports([]); return }
    let cancelled = false
    Promise.all(accountKey.split(',').map((accountId) =>
      apiGet<RuntimeRiskReport>(
        `/api/v1/strategy-runtime/risk-report?accountId=${encodeURIComponent(accountId)}`)
        .catch(() => null)))
      .then((rows) => { if (!cancelled) setRiskReports(rows.filter((row): row is RuntimeRiskReport =>
        Boolean(row && row.available))) })
    return () => { cancelled = true }
  }, [accountKey])
  const riskUtilization = riskReports.reduce(
    (max, row) => Math.max(max, Number(row.utilization ?? 0)), 0)
  const riskWarnCount = riskReports.filter(
    (row) => Number(row.utilization ?? 0) >= 0.8).length

  const [indicators, setIndicators] = useState<Indicator[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [lastLoadedAt, setLastLoadedAt] = useState('')

  const load = () => {
    setLoading(true)
    setError('')
    Promise.all([
      apiGet<Overview>('/api/v1/strategy-center/overview'),
      apiGet<Indicator[]>('/api/v1/indicators'),
    ])
      .then(([nextOverview, nextIndicators]) => {
        setOverview(nextOverview)
        setIndicators(nextIndicators)
        setLastLoadedAt(new Date().toLocaleTimeString('zh-CN'))
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '驾驶舱数据加载失败'))
      .finally(() => setLoading(false))
  }

  useEffect(() => {
    load()
  }, [])

  const strategies = overview?.strategies ?? []
  const strategyPnlRows = useMemo(() => strategies.map((strategy) => {
    const live = strategyPnl[strategy.id]
    const source = live?.source ?? strategy.pnlSource ?? 'NO_AGENT_DATA'
    const pnl = source === 'AGENT' ? live?.pnl ?? strategy.pnl ?? null : null
    return { strategy, live, source, pnl }
  }), [strategies, strategyPnl])

  const agentPnl = useMemo(() => {
    const agentRows = strategyPnlRows.filter((row) => row.source === 'AGENT' && row.pnl != null)
    if (agentRows.length === 0) return null
    return agentRows.reduce((sum, row) => sum + Number(row.pnl), 0)
  }, [strategyPnlRows])
  const portfolioAgeMs = portfolio?.asOf
    ? Math.max(0, Date.now() - new Date(portfolio.asOf).getTime()) : null
  const portfolioColor = portfolioAgeMs == null ? 'default'
    : portfolioAgeMs > 5000 ? 'error' : portfolioAgeMs > 1000 ? 'warning' : 'success'

  const coveredAccounts = Object.keys(accountSnapshots).length
  const accountCount = portfolio?.accountCount ?? overview?.summary.accountCount ?? 0
  const equity = portfolio?.equity
    ?? Object.values(accountSnapshots).reduce((sum, row) => sum + row.equity, 0)
  const available = portfolio?.available
    ?? Object.values(accountSnapshots).reduce((sum, row) => sum + row.available, 0)
  const margin = portfolio?.margin
    ?? Object.values(accountSnapshots).reduce((sum, row) => sum + row.margin, 0)
  const snapshotPartial = accountCount > 0 && coveredAccounts < accountCount
  const accountHint = accountCount > 0
    ? `覆盖 ${coveredAccounts}/${accountCount}${snapshotPartial ? '（部分）' : ''}`
    : '等待账户快照'
  const activeStrategies = strategies.filter((strategy) =>
    String((strategy as { runState?: string }).runState
      ?? strategy.deploymentState ?? strategy.deploymentStatus ?? '').toUpperCase() === 'ACTIVE').length

  if (loading && !overview) return <PageSkeleton cards={4} />

  return (
    <Stack spacing={kiosk ? 1 : 2} data-testid="dashboard-page" data-kiosk={kiosk ? 'true' : undefined}>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={1}>
        <Box sx={{ display: kiosk ? 'none' : 'block' }}>
          <Typography variant="h5">交易驾驶舱</Typography>
          <Typography variant="caption" color="text.secondary">
            策略交易台 · Agent PnL / 指标 / 账户走 WebSocket · {connected ? 'WS 已连接' : 'WS 未连接'}
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small" color={portfolioColor}
            label={`账户快照 ${portfolio?.snapshotCount ?? coveredAccounts}/${accountCount} · ${portfolio?.source ?? 'WAITING'}${portfolioAgeMs == null ? '' : ` · ${Math.round(portfolioAgeMs / 1000)}s`}`} />
          <Chip size="small" color={connected ? 'success' : 'error'} label={connected ? 'WS' : 'NO WS'} />
          <Button size="small" startIcon={<RefreshIcon />} onClick={load}>刷新</Button>
        </Stack>
      </Stack>

      {error && <Alert severity="error">{error}</Alert>}
      {((overview?.summary.recentRejectCount ?? 0)
        + (overview?.summary.blockingAlertCount ?? 0)) > 0 && (
        <Alert severity="error"
          action={<Button color="inherit" size="small" onClick={() => navigate('/orders')}>去订单页</Button>}>
          近 5 分钟交易阻塞
          {' '}{(overview?.summary.blockingAlertCount ?? 0)
            + (overview?.summary.recentRejectCount ?? 0)} 次
          {(overview?.summary.rejectReason ?? overview?.summary.blockingAlertReason)
            ? `：${overview?.summary.rejectReason ?? overview?.summary.blockingAlertReason}` : ''}
        </Alert>
      )}
      {!connected && (
        <Alert severity="error">
          行情/事件 WebSocket 已断开：报价、Agent PnL 与账户快照可能过期。交易前请刷新并确认柜台状态。
        </Alert>
      )}

      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(auto-fit, minmax(180px, 1fr))' }, gap: 1.5 }}>
        <Metric label="策略" value={`${strategies.length}`} hint={`${activeStrategies} 个运行中`} />
        <Metric label="风控额度" value={riskReports.length ? `${(riskUtilization * 100).toFixed(0)}%` : '—'}
          tone={riskUtilization >= 1 ? 'error.main' : riskUtilization >= 0.8 ? 'warning.main' : undefined}
          hint={riskReports.length
            ? `${riskWarnCount} 个账户 ≥80% · 运行体上报`
            : '等待运行体上报'}
          onClick={() => navigate('/manual-book')} />
        <Metric label="今日委托" value={`${overview?.summary.orderCount ?? 0}`}
          tone={(overview?.summary.rejectCount ?? 0) > 0 ? 'error.main' : undefined}
          hint={`成交 ${overview?.summary.fillCount ?? 0} · 拒单 ${overview?.summary.rejectCount ?? 0}`
            + ((overview?.summary.blockingAlertCount ?? 0) > 0
              ? ` · 阻塞 ${overview?.summary.blockingAlertCount}` : '')} />
        <Metric label="Agent 策略 PnL" value={agentPnl == null ? '—' : money(agentPnl)}
          tone={agentPnl == null ? 'text.secondary' : pnlColor(agentPnl)}
          hint={agentPnl == null ? '等待 Agent 事件' : '来自策略运行体'} />
        <Metric label="未归属" value={`${overview?.summary.unassignedCount ?? 0} / ${overview?.summary.unassignedQty ?? 0} 手`}
          tone={(overview?.summary.unassignedCount ?? 0) > 0 ? 'warning.main' : undefined}
          hint="点击下钻认领"
          onClick={() => navigate('/strategy-center?tab=unassigned')} />
        <Metric label="柜台权益" value={equity == null ? '—' : `${snapshotPartial ? '~' : ''}${money(equity)}`}
          hint={`${accountHint} · 可用 ${money(available)} · 保证金 ${money(margin)}`} />
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', lg: 'minmax(0, 1fr) 340px' }, gap: 2 }}>
        <Stack spacing={2}>
          <Stack direction="row" justifyContent="space-between" alignItems="center">
            <Box>
              <Typography variant="subtitle1">策略交易台</Typography>
              <Typography variant="caption" color="text.secondary">
                以策略为单位看合约、PnL、持仓、指标和健康 · 快照 {lastLoadedAt || '-'}
              </Typography>
            </Box>
            <Button size="small" onClick={() => navigate('/strategy-center')}>打开策略中心</Button>
          </Stack>

          {strategyPnlRows.length === 0 && (
            <Card variant="outlined"><CardContent>
              <Typography color="text.secondary">没有可见策略，请检查账户权限或部署绑定。</Typography>
            </CardContent></Card>
          )}

          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', md: 'repeat(2, minmax(0, 1fr))' }, gap: 1.5 }}>
            {strategyPnlRows.map(({ strategy, live, source, pnl }) => (
              <StrategyCard key={strategy.id} strategy={strategy} live={live}
                source={source} pnl={pnl} indicators={indicators}
                liveIndicators={liveIndicators} alerts={alerts.filter((alert) => alert.strategy_id === strategy.id)}
                onOpen={() => navigate(`/strategy-center?strategyId=${encodeURIComponent(strategy.id)}`)} />
            ))}
          </Box>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle1" sx={{ mb: 1 }}>策略 PnL 对比</Typography>
              {strategyPnlRows.filter((row) => row.pnl != null).length === 0 ? (
                <Typography variant="body2" color="text.secondary">等待 Agent PnL 事件。</Typography>
              ) : (
                <Stack spacing={1}>
                  {strategyPnlRows.map(({ strategy, pnl }) => {
                    const max = Math.max(1, ...strategyPnlRows.map((row) => Math.abs(Number(row.pnl ?? 0))))
                    const width = Math.min(100, Math.abs(Number(pnl ?? 0)) / max * 100)
                    return (
                      <Stack key={strategy.id} direction="row" spacing={1} alignItems="center">
                        <Typography variant="caption" sx={{ width: 180, flexShrink: 0 }} noWrap>{strategy.name}</Typography>
                        <Box sx={{ flex: 1, height: 10, bgcolor: 'action.hover', borderRadius: 1, overflow: 'hidden' }}>
                          <Box sx={{ height: '100%', width: `${width}%`,
                            bgcolor: Number(pnl ?? 0) >= 0 ? 'success.main' : 'error.main' }} />
                        </Box>
                        <Typography variant="caption" sx={{ width: 90, textAlign: 'right' }} color={pnlColor(pnl)}>
                          {money(pnl)}
                        </Typography>
                      </Stack>
                    )
                  })}
                </Stack>
              )}
            </CardContent>
          </Card>
        </Stack>

        <Stack spacing={2}>
          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle1" sx={{ mb: 1 }}>账户与风险</Typography>
              <Table size="small">
                <TableHead><TableRow>
                  <TableCell>账户 / 规则</TableCell>
                  <TableCell align="right">权益</TableCell>
                  <TableCell align="right">持仓</TableCell>
                </TableRow></TableHead>
                <TableBody>
                  {(overview?.accounts ?? []).map((account) => {
                    const snapshot = accountSnapshots[account.id]
                    return (
                      <TableRow key={account.id}>
                        <TableCell>
                          <Typography variant="body2">{account.name}</Typography>
                          <Typography variant="caption" color="text.secondary">
                            {account.counterpartyName ?? account.counterpartyId ?? '-'}
                          </Typography>
                        </TableCell>
                        <TableCell align="right">{snapshot ? money(snapshot.equity) : '—'}</TableCell>
                        <TableCell align="right">{account.positionRows ?? 0}</TableCell>
                      </TableRow>
                    )
                  })}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle1" sx={{ mb: 1 }}>账户持仓 / 行情数据龄</Typography>
              <Table size="small">
                <TableHead><TableRow>
                  <TableCell>账户 / 合约</TableCell>
                  <TableCell align="right">净</TableCell>
                  <TableCell align="right">均价</TableCell>
                  <TableCell align="right">柜台最新</TableCell>
                  <TableCell align="right">龄</TableCell>
                </TableRow></TableHead>
                <TableBody>
                  {Object.values(accountPositions)
                    .filter((position) => position.longQty !== 0 || position.shortQty !== 0)
                    .sort((left, right) => `${left.accountId}:${left.instrumentId}`
                      .localeCompare(`${right.accountId}:${right.instrumentId}`))
                    .map((position) => {
                      const tick = position.counterpartyId && position.exchange
                        ? ticks[scopedTickKey(position.counterpartyId, position.exchange,
                          position.instrumentId)]
                        : undefined
                      const ageMs = tick?.timestampMs
                        ? Math.max(0, Date.now() - tick.timestampMs) : null
                      return (
                        <TableRow key={`${position.accountId}:${position.instrumentId}`}>
                          <TableCell>
                            <Typography variant="body2">{position.instrumentId}</Typography>
                            <Typography variant="caption" color="text.secondary">
                              {position.accountId} · {position.counterpartyId ?? '-'} · {position.exchange ?? '-'}
                            </Typography>
                          </TableCell>
                          <TableCell align="right">{position.longQty - position.shortQty}</TableCell>
                          <TableCell align="right">{money(position.avgPrice)}</TableCell>
                          <TableCell align="right">{tick?.lastPrice ? money(tick.lastPrice) : 'N/A'}</TableCell>
                          <TableCell align="right">
                            {ageMs == null ? 'N/A' : `${Math.round(ageMs / 1000)}s`}
                          </TableCell>
                        </TableRow>
                      )
                    })}
                  {Object.values(accountPositions).length === 0 && (
                    <TableRow><TableCell colSpan={5}>等待账户持仓快照</TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                <Typography variant="subtitle1">策略提醒</Typography>
                <Chip size="small" color={alerts.length ? 'warning' : 'default'} label={alerts.length} />
              </Stack>
              {alerts.length === 0 && <Typography variant="body2" color="text.secondary">暂无新提醒</Typography>}
              <Stack spacing={1}>
                {alerts.slice(0, 5).map((alert) => (
                  <Box key={alert.alert_id}>
                    <Typography variant="body2">{alert.strategy_name ?? alert.strategy_id} · {alert.instrument_id}</Typography>
                    <Typography variant="caption" color="text.secondary">
                      {alert.side} {alert.qty} @ {money(alert.price)} · {alert.reason}
                    </Typography>
                  </Box>
                ))}
              </Stack>
            </CardContent>
          </Card>

          <Card variant="outlined">
            <CardContent>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="subtitle1">数据健康</Typography>
                <Chip size="small" color={connected ? 'success' : 'error'} label={connected ? 'LIVE' : 'DISCONNECTED'} />
              </Stack>
              <Stack spacing={0.6} sx={{ mt: 1 }}>
                <Typography variant="caption">策略 PnL：Agent 事件，控制面不重算</Typography>
                <Typography variant="caption">账户快照：{portfolio?.snapshotCount ?? coveredAccounts}/{accountCount}，缺失显示 PARTIAL</Typography>
                <Typography variant="caption">指标：WebSocket 增量；无样本显示 NO_HISTORY/NO_QUOTE</Typography>
              </Stack>
            </CardContent>
          </Card>
        </Stack>
      </Box>
    </Stack>
  )
}

function Metric({ label, value, hint, tone, onClick }: {
  label: string
  value: string | number
  hint?: string
  tone?: string
  onClick?: () => void
}) {
  return (
    <Card variant="outlined" onClick={onClick}
      sx={onClick ? { cursor: 'pointer', '&:hover': { borderColor: 'primary.main' } } : undefined}>
      <CardContent sx={{ py: 1.4, '&:last-child': { pb: 1.4 } }}>
        <Typography variant="caption" color="text.secondary">{label}</Typography>
        <Typography variant="h5" color={tone} sx={{ my: 0.4, fontVariantNumeric: 'tabular-nums' }}>{value}</Typography>
        {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
      </CardContent>
    </Card>
  )
}

function StrategyCard({ strategy, live, source, pnl, indicators, liveIndicators, alerts, onOpen }: {
  strategy: Strategy
  live?: { asOf?: string; source?: string; positions?: Array<Record<string, unknown>> }
  source: string
  pnl: number | null
  indicators: Indicator[]
  liveIndicators: Record<string, { value?: number | null; status?: string; timestampMs?: number }>
  alerts: Array<{ alert_id: number }>
  onOpen: () => void
}) {
  const strategyIndicators = (strategy.indicators?.length
    ? strategy.indicators
    : indicators.filter((indicator) => indicator.strategy_id === strategy.id)).slice(0, 3)
  const rawDeployment = strategy.deploymentState ?? strategy.deploymentStatus
  const deployment = String(rawDeployment).toUpperCase() === 'ACTIVE' ? '已激活'
    : String(rawDeployment).toUpperCase() === 'FAILED' ? '激活失败'
      : ['UNDEPLOYED', 'UNBOUND'].includes(String(rawDeployment).toUpperCase()) ? '未部署' : '未激活'
  const asOf = live?.asOf ?? strategy.pnlAsOf
  const ageMs = asOf ? Math.max(0, Date.now() - new Date(asOf).getTime()) : null
  const ageTone = ageMs == null ? 'text.disabled' : ageMs > 5000 ? 'error.main' : ageMs > 1000 ? 'warning.main' : 'text.secondary'
  return (
    <Card variant="outlined" sx={{ borderLeft: 4, borderLeftColor: pnl == null ? 'divider' : pnl >= 0 ? 'success.main' : 'error.main' }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
          <Box>
            <Typography variant="body1" fontWeight={700}>{strategy.name}</Typography>
            <Typography variant="caption" color="text.secondary">{strategy.id} · {strategy.strategyType}</Typography>
          </Box>
          <Chip size="small" label={deployment} color={statusColor(deployment)} />
        </Stack>

        <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1.2 }}>
          <Typography variant="h5" color={pnl == null ? 'text.secondary' : pnlColor(pnl)}>
            {money(pnl)}
          </Typography>
          <Chip size="small" variant="outlined"
            label={source === 'AGENT' ? 'Agent 实时' : source === 'CONTROL_PLANE_ESTIMATE' ? '估算' : '无 Agent 数据'}
            color={source === 'AGENT' ? 'success' : source === 'CONTROL_PLANE_ESTIMATE' ? 'warning' : 'default'} />
        </Stack>
        <Typography variant="caption" color={ageTone}>
          {asOf ? `${live?.asOf ? '最近' : '快照'} ${new Date(asOf).toLocaleTimeString('zh-CN')}` : '等待运行体事件'}
          {ageMs == null ? '' : ` · ${Math.round(ageMs / 1000)}s`}
        </Typography>

        <Divider sx={{ my: 1.2 }} />
        <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 0.6, mb: 1 }}>
          <Typography variant="body2">标的：{strategy.target ?? '未配置'}</Typography>
          <Typography variant="body2">持仓：{strategy.positionQty ?? 0}</Typography>
          <Typography variant="body2">规则：{strategy.counterpartyName ?? strategy.counterpartyId ?? '-'}</Typography>
          <Typography variant="body2">账户：{strategy.accountName ?? strategy.accountId ?? '未绑定'}</Typography>
          <Typography variant="body2">挂单：{strategy.openOrders ?? 0}</Typography>
          <Typography variant="body2">版本：{strategy.currentVersion ?? strategy.version}</Typography>
        </Box>

        <Stack direction="row" spacing={0.6} flexWrap="wrap" sx={{ mb: 1 }}>
          {strategyIndicators.map((indicator) => {
            const current = liveIndicators[indicator.id]
            const value = current?.value ?? indicator.value
            const status = current?.status ?? indicator.status
            const ts = current?.timestampMs
              ?? (indicator.value_ts ? new Date(indicator.value_ts).getTime() : null)
            const ageMs = ts ? Math.max(0, Date.now() - ts) : null
            const tone = status === 'OK' && ageMs != null && ageMs > 5000 ? 'error'
              : status === 'OK' && ageMs != null && ageMs > 1000 ? 'warning'
                : statusColor(status)
            return (
              <Chip key={indicator.id} size="small" variant="outlined"
                color={tone}
                label={`${indicator.name}: ${value == null ? 'N/A' : `${value}${indicator.unit ?? ''}`}${ageMs == null ? '' : ` · ${Math.round(ageMs / 1000)}s`}`} />
            )
          })}
          {strategyIndicators.length === 0 && <Chip size="small" variant="outlined" label="指标未配置" />}
        </Stack>

        <Stack direction="row" justifyContent="space-between" alignItems="center">
          <Stack direction="row" spacing={0.6}>
            {alerts.length > 0 && <Chip size="small" color="warning" label={`提醒 ${alerts.length}`} />}
            {(strategy.exchanges ?? []).map((exchange) => <Chip key={exchange} size="small" label={exchange} />)}
          </Stack>
          <Button size="small" onClick={onOpen}>查看策略</Button>
        </Stack>
      </CardContent>
    </Card>
  )
}
