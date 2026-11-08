import { useCallback, useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { apiGet, apiPost, fetchWsTicket } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import { useStrategyAlerts, type StrategyAlert } from '../hooks/useStrategyAlerts'
import { formatDateTime } from '../utils/format'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TablePagination,
  TableRow,
  Tab,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'

type StrategySummary = {
  id: string
  name: string
  status: string
  deployment_status: string
  deployment_id?: number
  strategy_type: string
}

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol: string
  unit: string
  value: number | null
  status: string | null
  value_ts: string | null
}

type Order = {
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  filled_qty: number
  status: string
  venue: string
  created_at: string
}

type Trade = {
  trade_id: string
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  created_at: string
}

type Shadow = {
  id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  signal: string
  status: string
  created_at: string
}

type NetPosition = {
  instrumentId: string
  netQty: number
  longQty: number
  shortQty: number
  avgPrice: number
}

type StrategyViewData = {
  strategy: {
    id: string
    name: string
    strategy_type: string
    status: string
    version: string
    target: string | null
    deployment_status: string
    deployment_id?: number
    target_ors_id?: string | null
  }
  stats: {
    orderCount: number
    filledOrderCount: number
    tradeCount: number
    shadowCount: number
    indicatorCount: number
    realizedPnl: number
    fees: number
    netPositions: NetPosition[]
  }
  reconciliation?: {
    scope: string
    passed: boolean
    issues: Array<{ type: string; detail?: string }>
    lastSuccessAt: string | null
    consecutiveFailures: number
  }
  indicators: Indicator[]
  orders: Order[]
  trades: Trade[]
  shadowOrders: Shadow[]
  pair?: {
    strategyId: string
    orsId: string | null
    state_json: string
    updated_at: string
  }
}

const statusColor: Record<string, 'success' | 'warning' | 'default' | 'error'> = {
  ACTIVE: 'success',
  INACTIVE: 'warning',
  UNDEPLOYED: 'default',
  FAILED: 'error',
  SHADOW: 'warning',
  DRAFT: 'default',
  STOPPED: 'default',
  OK: 'success',
  WARN: 'warning',
  CRIT: 'error',
}

type PairSnapshot = {
  leg1?: string
  leg2?: string
  spread?: number
  avgSpread?: number
  leg1Bid?: number
  leg1Ask?: number
  leg2Bid?: number
  leg2Ask?: number
  leg1Net?: number
  leg2Net?: number
  pairPosition?: number
  unpairedQty?: number
  entrySpread?: number
  exitSpread?: number
  avgSpreadAway?: number
  tickSize?: number
  mode?: string
  entryPending?: boolean
  entrySide?: string
  openOrders?: number
}

function parsePairState(value: string | undefined): PairSnapshot {
  if (!value) return {}
  try {
    return JSON.parse(value) as PairSnapshot
  } catch {
    return {}
  }
}

function PairStrategyPage({
  data,
  pair,
  alerts,
  onStatus,
  onAck,
  statusBusy,
  lastUpdated,
  wsConnected,
}: {
  data: StrategyViewData
  pair: PairSnapshot
  alerts: StrategyAlert[]
  onStatus: () => void
  onAck: () => void
  statusBusy: boolean
  lastUpdated: string
  wsConnected: boolean
}) {
  const longPair = Math.min(pair.leg1Net ?? 0, -(pair.leg2Net ?? 0))
  const shortPair = Math.min(-(pair.leg1Net ?? 0), pair.leg2Net ?? 0)
  const pairPosition = pair.pairPosition ?? (longPair > 0 ? longPair : -shortPair)
  const deviation = (pair.spread ?? 0) - (pair.avgSpread ?? 0)
  const deviationTicks = deviation / (pair.tickSize || 1)
  const unread = alerts.filter((alert) => alert.status === 'NEW')
  const instrument1 = pair.leg1 ?? '腿1'
  const instrument2 = pair.leg2 ?? '腿2'
  const [tab, setTab] = useState('overview')
  const mid = (bid?: number, ask?: number) => num(((bid ?? 0) + (ask ?? 0)) / 2)

  return (
    <Stack spacing={2}>
      <Card variant="outlined" sx={{
        background: 'linear-gradient(135deg, rgba(91,76,255,0.10), rgba(38,166,154,0.05))',
      }}>
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1.5}>
            <Box>
              <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                <Typography variant="h5">{data.strategy.id}</Typography>
                <Chip size="small" color={statusColor[data.strategy.deployment_status] ?? 'default'}
                  label={data.strategy.deployment_status} />
                <Chip size="small" variant="outlined" label="PAIR" />
                <Chip size="small" variant="outlined" label={data.strategy.version} />
              </Stack>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.75 }}>
                {instrument1} / {instrument2} · 两腿价差均值回归 · {pair.mode ?? data.strategy.deployment_status}
              </Typography>
            </Box>
            <Stack direction="row" spacing={1} alignItems="center">
              <Chip size="small" color={wsConnected ? 'success' : 'warning'} variant="outlined"
                label={`${wsConnected ? 'WS 实时' : 'WS 重连中'} · ${lastUpdated || '等待'}`} />
              <Button size="small" variant="outlined" onClick={onStatus} disabled={statusBusy}>
                {data.strategy.deployment_status === 'ACTIVE' ? '停止报价' : '激活策略'}
              </Button>
            </Stack>
          </Stack>
        </CardContent>
      </Card>

      <Tabs value={tab} variant="scrollable" allowScrollButtonsMobile
        onChange={(_, value) => setTab(value)}>
        <Tab value="overview" label="概览" />
        <Tab value="risk" label="指标/提醒" />
        <Tab value="orders" label="持仓/订单" />
        <Tab value="config" label="配置/部署" />
      </Tabs>

      <Box id="sv-overview" sx={{ display: tab === 'overview' ? 'grid' : 'none', gridTemplateColumns: { xs: '1fr', lg: '1fr 1.2fr 1fr' }, gap: 1.5 }}>
        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="subtitle2">腿1 · {instrument1}</Typography>
              <Chip size="small" variant="outlined" label={`净 ${pair.leg1Net ?? 0}`} />
            </Stack>
            <Typography variant="h5" sx={{ mt: 1 }}>{mid(pair.leg1Bid, pair.leg1Ask)}</Typography>
            <Stack direction="row" spacing={2} sx={{ mt: 0.5 }}>
              <Typography variant="body2" color="text.secondary">Bid {num(pair.leg1Bid)}</Typography>
              <Typography variant="body2" color="text.secondary">Ask {num(pair.leg1Ask)}</Typography>
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined" sx={{ borderColor: 'primary.main' }}>
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="subtitle2">价差 · {instrument1} − {instrument2}</Typography>
              <Chip size="small" color={Math.abs(deviationTicks) >= (pair.entrySpread ?? 0) ? 'warning' : 'default'}
                label={`${deviation >= 0 ? '+' : ''}${num(deviation)}`} />
            </Stack>
            <Typography sx={{ fontSize: 34, fontWeight: 800, mt: 0.5 }}>
              {num(pair.spread)}
            </Typography>
            <Stack direction="row" spacing={2} sx={{ mt: 0.5 }}>
              <Typography variant="body2" color="text.secondary">均值 {num(pair.avgSpread)}</Typography>
              <Typography variant="body2" color="text.secondary">偏离 {num(deviationTicks)} tick</Typography>
            </Stack>
            <Divider sx={{ my: 1.25 }} />
            <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
              <Chip size="small" variant="outlined" label={`entry ${num(pair.entrySpread)}`} />
              <Chip size="small" variant="outlined" label={`exit ${num(pair.exitSpread)}`} />
              <Chip size="small" variant="outlined" label={`away ${num(pair.avgSpreadAway, 0)}`} />
              <Chip size="small" variant="outlined" label={`tick ${num(pair.tickSize)}`} />
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="subtitle2">腿2 · {instrument2}</Typography>
              <Chip size="small" variant="outlined" label={`净 ${pair.leg2Net ?? 0}`} />
            </Stack>
            <Typography variant="h5" sx={{ mt: 1 }}>{mid(pair.leg2Bid, pair.leg2Ask)}</Typography>
            <Stack direction="row" spacing={2} sx={{ mt: 0.5 }}>
              <Typography variant="body2" color="text.secondary">Bid {num(pair.leg2Bid)}</Typography>
              <Typography variant="body2" color="text.secondary">Ask {num(pair.leg2Ask)}</Typography>
            </Stack>
          </CardContent>
        </Card>
      </Box>

      <Box id="sv-risk" sx={{ display: tab === 'risk' ? 'grid' : 'none', gridTemplateColumns: { xs: 'repeat(2, 1fr)', md: 'repeat(5, 1fr)' }, gap: 1.5 }}>
        {[
          ['价差持仓', String(pairPosition)],
          ['未对冲', String(pair.unpairedQty ?? 0)],
          ['挂单数', String(pair.openOrders ?? 0)],
          ['成交/订单', `${data.stats.filledOrderCount}/${data.stats.orderCount}`],
          ['已实现盈亏', num(data.stats.realizedPnl)],
          ['手续费', num(data.stats.fees)],
        ].map(([label, value]) => (
          <Card key={label} variant="outlined">
            <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
              <Typography variant="caption" color="text.secondary">{label}</Typography>
              <Typography sx={{ fontSize: 22, fontWeight: 700 }}>{value}</Typography>
            </CardContent>
          </Card>
        ))}
      </Box>

      <Box id="sv-config" sx={{ display: tab === 'config' || tab === 'risk' ? 'grid' : 'none', gridTemplateColumns: { xs: '1fr', lg: '1.4fr 0.6fr' }, gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
              <Typography variant="subtitle2">PAIR 指标</Typography>
              <Chip size="small" color={unread.length ? 'warning' : 'default'} label={`${alerts.length} 条今日触发`} />
            </Stack>
            <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1 }}>
              {[
                ['价差偏离', num(deviation)],
                ['偏离 tick', num(deviationTicks)],
                ['腿1 中间价', mid(pair.leg1Bid, pair.leg1Ask)],
                ['腿2 中间价', mid(pair.leg2Bid, pair.leg2Ask)],
              ].map(([label, value]) => (
                <Box key={label} sx={{ p: 1, borderRadius: 1, bgcolor: 'action.hover' }}>
                  <Typography variant="caption" color="text.secondary">{label}</Typography>
                  <Typography sx={{ fontWeight: 700 }}>{value}</Typography>
                </Box>
              ))}
            </Box>
            <Divider sx={{ my: 1.5 }} />
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="subtitle2">触发提醒</Typography>
              {unread.length > 0 && (
                <Button size="small" onClick={onAck} disabled={statusBusy}>确认提醒</Button>
              )}
            </Stack>
            {unread.length === 0 && (
              <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
                暂无未确认提醒
              </Typography>
            )}
            {unread.slice(0, 3).map((alert) => (
              <Stack key={alert.alert_id} direction="row" justifyContent="space-between" sx={{ mt: 1 }}>
                <Typography variant="body2">
                  {alert.instrument_id} {alert.side} {alert.qty}@{alert.price.toFixed(2)} · {alert.reason}
                </Typography>
                <Chip size="small" color={alert.status === 'NEW' ? 'warning' : 'default'} label={alert.status} />
              </Stack>
            ))}
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>PAIR 配置摘要</Typography>
            {[
              ['腿1', instrument1],
              ['腿2', instrument2],
              ['价差方向', `${instrument1} − ${instrument2}`],
              ['状态', pair.mode ?? data.strategy.deployment_status],
              ['更新时间', data.pair?.updated_at
                ? formatDateTime(data.pair?.updated_at) : '—'],
            ].map(([label, value]) => (
              <Stack key={label} direction="row" justifyContent="space-between" sx={{ mb: 1 }}>
                <Typography variant="body2" color="text.secondary">{label}</Typography>
                <Typography variant="body2">{value}</Typography>
              </Stack>
            ))}
            <Button size="small" href="/strategies" sx={{ mt: 1, px: 0 }}>编辑 PAIR 参数</Button>
          </CardContent>
        </Card>
      </Box>

      <Box id="sv-orders" sx={{ display: tab === 'orders' ? 'grid' : 'none', gridTemplateColumns: { xs: '1fr', xl: '1fr 1fr' }, gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>最近订单</Typography>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>合约</TableCell><TableCell>方向</TableCell>
                  <TableCell align="right">价格</TableCell><TableCell align="right">成交</TableCell>
                  <TableCell>状态</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.orders.slice(0, 6).map((order) => (
                  <TableRow key={order.client_order_id} hover>
                    <TableCell>{order.instrument_id}</TableCell>
                    <TableCell>{order.side}</TableCell>
                    <TableCell align="right">{order.price.toFixed(2)}</TableCell>
                    <TableCell align="right">{order.filled_qty}/{order.qty}</TableCell>
                    <TableCell><Chip size="small" label={order.status} /></TableCell>
                  </TableRow>
                ))}
                {data.orders.length === 0 && <TableRow><TableCell colSpan={5} align="center">暂无订单</TableCell></TableRow>}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>最近成交</Typography>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>合约</TableCell><TableCell>方向</TableCell>
                  <TableCell align="right">价格</TableCell><TableCell align="right">数量</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.trades.slice(0, 6).map((trade) => (
                  <TableRow key={trade.trade_id} hover>
                    <TableCell>{trade.instrument_id}</TableCell>
                    <TableCell>{trade.side}</TableCell>
                    <TableCell align="right">{trade.price.toFixed(2)}</TableCell>
                    <TableCell align="right">{trade.qty}</TableCell>
                  </TableRow>
                ))}
                {data.trades.length === 0 && <TableRow><TableCell colSpan={4} align="center">暂无成交</TableCell></TableRow>}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}

function num(value: number | null | undefined, digits = 2) {
  if (value === null || value === undefined) return '—'
  return value.toFixed(digits)
}

export default function StrategyView() {
  const [params, setParams] = useSearchParams()
  const [strategies, setStrategies] = useState<StrategySummary[]>([])
  const [selected, setSelected] = useState(params.get('strategy') ?? '')
  const [data, setData] = useState<StrategyViewData | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [lastUpdated, setLastUpdated] = useState('')
  const [statusOpen, setStatusOpen] = useState(false)
  const [approvedChanges, setApprovedChanges] = useState<Array<Record<string, unknown>>>([])
  const [approvalId, setApprovalId] = useState('')
  const ackLock = useRef(false)
  const [statusBusy, setStatusBusy] = useState(false)
  const { alerts, ack } = useStrategyAlerts(5000)
  const [historyAlerts, setHistoryAlerts] = useState<import('../hooks/useStrategyAlerts').StrategyAlert[]>([])
  const [orderPage, setOrderPage] = useState(0)
  const [tradePage, setTradePage] = useState(0)
  const [orderSize, setOrderSize] = useState(20)
  const [tradeSize, setTradeSize] = useState(20)
  const [wsConnected, setWsConnected] = useState(false)
  const requestRef = useRef(0)

  useEffect(() => {
    const requested = params.get('strategy')
    if (!requested && alerts.length > 0) {
      const id = alerts[0].strategy_id
      setSelected(id)
      setParams({ strategy: id }, { replace: true })
    }
  }, [alerts, params, setParams])

  useEffect(() => {
    void apiGet<StrategySummary[]>('/api/v1/strategies')
      .then((rows) => {
        setStrategies(rows)
        setSelected((current) => current || rows[0]?.id || '')
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载策略失败'))
  }, [])

  const load = useCallback(async (initial: boolean) => {
    if (!selected) return
    const requestId = ++requestRef.current
    try {
      const result = await apiGet<StrategyViewData>(
        `/api/v1/strategies/${encodeURIComponent(selected)}/view?orderPage=${orderPage + 1}`
        + `&orderSize=${orderSize}&tradePage=${tradePage + 1}&tradeSize=${tradeSize}`)
      if (requestId !== requestRef.current) return
      setData(result)
      setLastUpdated(new Date().toLocaleTimeString('zh-CN', { hour12: false }))
      setError('')
    } catch (ex) {
      if (requestId === requestRef.current && initial) {
        setError(ex instanceof Error ? ex.message : '加载策略视图失败')
      }
    } finally {
      if (initial && requestId === requestRef.current) setLoading(false)
    }
  }, [selected, orderPage, orderSize, tradePage, tradeSize])

  useEffect(() => {
    setOrderPage(0)
    setTradePage(0)
  }, [selected])

  useEffect(() => {
    if (!selected) return
    setData(null)
    setLoading(true)
    setError('')
    void load(true)
    return () => { requestRef.current++ }
  }, [selected, load])

  useEffect(() => {
    if (!selected) return
    let cancelled = false
    let socket: WebSocket | null = null
    let retryTimer: number | undefined
    let refreshTimer: number | undefined
    let fallbackTimer: number | undefined

    const scheduleRefresh = () => {
      if (refreshTimer) window.clearTimeout(refreshTimer)
      refreshTimer = window.setTimeout(() => { void load(false) }, 250)
    }

    const connect = async () => {
      if (cancelled) return
      try {
        await fetchWsTicket()
      } catch {
        if (!cancelled) retryTimer = window.setTimeout(connect, 2000)
        return
      }
      if (cancelled) return
      const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
      socket = new WebSocket(`${protocol}://${window.location.host}/ws/market`)
      socket.onopen = () => {
        setWsConnected(true)
        if (fallbackTimer) window.clearInterval(fallbackTimer)
        void load(false)
      }
      socket.onclose = () => {
        setWsConnected(false)
        if (!cancelled) {
          retryTimer = window.setTimeout(connect, 2000)
          if (!fallbackTimer) fallbackTimer = window.setInterval(() => { void load(false) }, 5000)
        }
      }
      socket.onerror = () => socket?.close()
      socket.onmessage = (event) => {
        try {
          const payload = JSON.parse(event.data) as {
            type?: string
            id?: string
            strategyId?: string
            value?: number
            status?: string
            timestampMs?: number
          }
          if (payload.type === 'indicator' && payload.id) {
            setData((current) => current ? {
              ...current,
              indicators: current.indicators.map((indicator) => indicator.id === payload.id ? {
                ...indicator,
                value: payload.value ?? indicator.value,
                status: payload.status ?? indicator.status,
                value_ts: payload.timestampMs
                  ? formatDateTime(payload.timestampMs)
                  : indicator.value_ts,
              } : indicator),
            } : current)
            setLastUpdated(new Date().toLocaleTimeString('zh-CN', { hour12: false }))
            return
          }
          if (payload.type === 'strategy-view') {
            if (!payload.strategyId || payload.strategyId === selected) scheduleRefresh()
            return
          }
        } catch {
          // ignore malformed websocket frames
        }
      }
    }

    connect()
    return () => {
      cancelled = true
      if (retryTimer) window.clearTimeout(retryTimer)
      if (refreshTimer) window.clearTimeout(refreshTimer)
      if (fallbackTimer) window.clearInterval(fallbackTimer)
      socket?.close()
    }
  }, [selected, load])

  const loadHistory = useCallback(async () => {
    if (!selected) return
    try {
      const rows = await apiGet<import('../hooks/useStrategyAlerts').StrategyAlert[]>(
        '/api/v1/strategy/alerts?status=ALL&today=true&limit=100')
      setHistoryAlerts(rows.filter((alert) => alert.strategy_id === selected))
    } catch {
      setHistoryAlerts([])
    }
  }, [selected])

  useEffect(() => {
    void loadHistory()
  }, [loadHistory])

  useEffect(() => {
    if (!statusOpen) return
    const deploymentId = data?.strategy.deployment_id
    if (!deploymentId) return
    void apiGet<Array<Record<string, unknown>>>('/api/v1/approvals?status=APPROVED')
      .then((rows) => setApprovedChanges(rows.filter((row) =>
        String(row.action) === 'DEPLOY_ACTIVATE'
        && String(row.target) === String(deploymentId))))
      .catch(() => setApprovedChanges([]))
    setApprovalId('')
  }, [statusOpen, data?.strategy.deployment_id])

  const pair = parsePairState(data?.pair?.state_json)
  const pairDeviation = (pair.spread ?? 0) - (pair.avgSpread ?? 0)
  const pairDeviationTicks = pairDeviation / (pair.tickSize || 1)
  // The banner must always use the live NEW poll. historyAlerts is a
  // point-in-time snapshot for the "today triggered" count only.
  const selectedAlerts = alerts.filter((alert) => alert.strategy_id === selected)
  const unreadAlerts = selectedAlerts.filter((alert) => alert.status === 'NEW')
  const latestAlert = unreadAlerts[0]

  const ackTriggered = async () => {
    if (ackLock.current) return
    ackLock.current = true
    setStatusBusy(true)
    const ids = Array.from(new Set(selectedAlerts.filter((item) => item.status === 'NEW').map((item) => item.alert_id)))
    try {
      for (const id of ids) {
        await ack(id)
      }
      await loadHistory()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '确认提醒失败')
    } finally {
      ackLock.current = false
      setStatusBusy(false)
    }
  }

  const changeStatus = async () => {
    if (!data) return
    if (!data.strategy.deployment_id) {
      setError('策略尚未部署到 Agent，请先在策略列表部署')
      setStatusOpen(false)
      return
    }
    const action = data.strategy.deployment_status === 'ACTIVE' ? 'deactivate' : 'activate'
    setStatusBusy(true)
    setError('')
    try {
      await apiPost(`/api/v1/strategy-deployments/${data.strategy.deployment_id}/${action}`, {},
        approvalId ? { 'X-Approval-Id': approvalId } : undefined)
      setStatusOpen(false)
      await load(false)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '更新策略部署状态失败')
    } finally {
      setStatusBusy(false)
    }
  }

  if (loading && !data) return <PageSkeleton cards={6} />

  return (
    <Stack spacing={2} data-testid="strategy-view-page">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1.5}>
        <Box>
          <Stack direction="row" spacing={1} alignItems="center">
            <Typography variant="h5">策略详情</Typography>
            {historyAlerts.length > 0 && (
              <Chip size="small" variant="outlined" label={`今日已触发 ${historyAlerts.length}`} />
            )}
          </Stack>
          <Stack direction="row" spacing={1} alignItems="center">
            <Typography variant="caption" color="text.secondary">
              以策略为主体：关联指标、订单、成交、净头寸与已实现盈亏
            </Typography>
            <Chip
              size="small"
              color={wsConnected ? 'success' : 'warning'}
              variant="outlined"
              label={`${wsConnected ? 'WS 实时' : 'WS 重连中'} · ${lastUpdated || '等待'}`}
            />
          </Stack>
        </Box>
        <Button size="small" variant="text" onClick={() => window.location.assign('/strategies')}>
          ← 策略中心
        </Button>
        <TextField
          select
          size="small"
          label="选择策略"
          value={selected}
          onChange={(event) => {
            const id = event.target.value
            setSelected(id)
            setParams({ strategy: id })
          }}
          sx={{ minWidth: 260 }}
        >
          {strategies.map((strategy) => (
            <MenuItem key={strategy.id} value={strategy.id}>
              {strategy.id} · {strategy.deployment_status}
            </MenuItem>
          ))}
        </TextField>
      </Stack>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {data?.reconciliation && !data.reconciliation.passed && (
        <Alert severity="error" data-testid="strategy-reconciliation-failure">
          本地对账失败：{data.reconciliation.issues.map((issue) => issue.detail ?? issue.type).join('；')}
          {data.reconciliation.lastSuccessAt
            ? ` · 最近成功 ${formatDateTime(data.reconciliation.lastSuccessAt)}` : ''}
          {' · 连续失败 '}{data.reconciliation.consecutiveFailures} 次
        </Alert>
      )}

      {unreadAlerts.length > 0 && (
        <Alert
          severity="warning"
          action={(
            <Stack direction="row" spacing={1}>
              <Button color="inherit" size="small" disabled={statusBusy}
                onClick={() => void ackTriggered()}>
                确认提醒
              </Button>
              {data?.strategy.deployment_id
                && (data.strategy.deployment_status === 'INACTIVE'
                  || data.strategy.deployment_status === 'FAILED') && (
                <Button color="inherit" size="small" disabled={statusBusy}
                  onClick={() => setStatusOpen(true)}>
                  手动激活
                </Button>
              )}
            </Stack>
          )}
        >
          策略已触发：{latestAlert?.instrument_id} {latestAlert?.side} {latestAlert?.qty}@{latestAlert?.price.toFixed(2)} ·
          {' '}{latestAlert?.reason} · 当前状态 {data?.strategy.deployment_status ?? 'UNDEPLOYED'}
        </Alert>
      )}

      {data && data.strategy.strategy_type === 'futures_pair' && (
        <PairStrategyPage
          data={data}
          pair={pair}
          alerts={selectedAlerts}
          onStatus={() => setStatusOpen(true)}
          onAck={() => void ackTriggered()}
          statusBusy={statusBusy}
          lastUpdated={lastUpdated}
          wsConnected={wsConnected}
        />
      )}

      {data && data.strategy.strategy_type !== 'futures_pair' && (
        <>
          {data.strategy.strategy_type === 'futures_pair' && (
            <Card variant="outlined" sx={{ borderColor: 'warning.main' }}>
              <CardContent>
                <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                  <Typography variant="h6">PAIR 价差策略</Typography>
                  <Chip size="small" color="warning" label="两腿专用视图" />
                  <Chip size="small" variant="outlined" label={`${pair.leg1 ?? '—'} / ${pair.leg2 ?? '—'}`} />
                  <Chip size="small" color={data.strategy.deployment_status === 'ACTIVE' ? 'success' : 'warning'}
                    label={data.strategy.deployment_status} />
                  {pair.entryPending && <Chip size="small" color="info" label={`腿1挂单中 ${pair.entrySide}`} />}
                  <Box sx={{ flex: 1 }} />
                  {data.strategy.deployment_status !== 'ACTIVE' && (
                    <Button size="small" variant="contained" color="success"
                      onClick={() => setStatusOpen(true)}>手动激活</Button>
                  )}
                </Stack>
                <Divider sx={{ my: 1.5 }} />
                <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(5, minmax(0, 1fr))', gap: 1.5 }}>
                  {[
                    ['当前价差', num(pair.spread, 2)],
                    ['价差均值', num(pair.avgSpread, 2)],
                    ['价差持仓', String(pair.pairPosition ?? 0)],
                    ['未对冲', String(pair.unpairedQty ?? 0)],
                    ['AVG_SPREAD_AWAY', num(pair.avgSpreadAway, 0)],
                  ].map(([label, value]) => (
                    <Box key={label} sx={{ p: 1.25, borderRadius: 1, bgcolor: 'action.hover' }}>
                      <Typography variant="caption" color="text.secondary">{label}</Typography>
                      <Typography sx={{ fontSize: 20, fontWeight: 700 }}>{value}</Typography>
                    </Box>
                  ))}
                </Box>
                <Divider sx={{ my: 1.5 }} />
                <Typography variant="subtitle2" sx={{ mb: 1 }}>PAIR 指标</Typography>
                <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.5 }}>
                  {[
                    ['价差偏离', num(pairDeviation, 2)],
                    ['偏离 tick', num(pairDeviationTicks, 2)],
                    ['腿1 中间价', num(((pair.leg1Bid ?? 0) + (pair.leg1Ask ?? 0)) / 2, 2)],
                    ['腿2 中间价', num(((pair.leg2Bid ?? 0) + (pair.leg2Ask ?? 0)) / 2, 2)],
                  ].map(([label, value]) => (
                    <Box key={label} sx={{ p: 1.25, borderRadius: 1, border: 1, borderColor: 'divider' }}>
                      <Typography variant="caption" color="text.secondary">{label}</Typography>
                      <Typography sx={{ fontSize: 18, fontWeight: 700 }}>{value}</Typography>
                    </Box>
                  ))}
                </Box>
                <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 1.5, mt: 1.5 }}>
                  {[
                    ['腿1', pair.leg1 ?? '—', pair.leg1Bid, pair.leg1Ask, pair.leg1Net],
                    ['腿2', pair.leg2 ?? '—', pair.leg2Bid, pair.leg2Ask, pair.leg2Net],
                  ].map(([label, instrument, bid, ask, net]) => (
                    <Card key={String(label)} variant="outlined">
                      <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                        <Stack direction="row" justifyContent="space-between">
                          <Typography variant="subtitle2">{label} · {instrument}</Typography>
                          <Chip size="small" variant="outlined" label={`净 ${net ?? 0}`} />
                        </Stack>
                        <Stack direction="row" spacing={2} sx={{ mt: 0.75 }}>
                          <Typography variant="body2">Bid {num(bid as number | undefined)}</Typography>
                          <Typography variant="body2">Ask {num(ask as number | undefined)}</Typography>
                        </Stack>
                      </CardContent>
                    </Card>
                  ))}
                </Box>
                <Divider sx={{ my: 1.5 }} />
                <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap>
                  <Typography variant="caption">entry {num(pair.entrySpread)}</Typography>
                  <Typography variant="caption">exit {num(pair.exitSpread)}</Typography>
                  <Typography variant="caption">tick {num(pair.tickSize)}</Typography>
                  <Typography variant="caption">挂单 {pair.openOrders ?? 0}</Typography>
                  <Typography variant="caption" color="text.secondary">
                    状态更新 {data.pair?.updated_at ? formatDateTime(data.pair?.updated_at) : '—'}
                  </Typography>
                </Stack>
              </CardContent>
            </Card>
          )}

          <Card variant="outlined">
            <CardContent>
              <Stack direction="row" spacing={1.5} alignItems="center" flexWrap="wrap" useFlexGap>
                <Typography variant="h6">{data.strategy.id}</Typography>
                <Chip size="small" color={statusColor[data.strategy.deployment_status] ?? 'default'} label={data.strategy.deployment_status} />
                <Chip size="small" variant="outlined" label={data.strategy.strategy_type} />
                <Chip size="small" variant="outlined" label={data.strategy.version} />
                <Chip size="small" variant="outlined"
                  label={data.strategy.strategy_type === 'futures_pair'
                    ? `${pair.leg1 ?? '—'} / ${pair.leg2 ?? '—'}`
                    : `标的 ${data.strategy.target ?? '—'}`} />
                <Box sx={{ flex: 1 }} />
                {data.strategy.deployment_status === 'ACTIVE' ? (
                  <Button size="small" variant="outlined" color="error" onClick={() => setStatusOpen(true)}>
                    停止报价
                  </Button>
                ) : (
                  <Button size="small" variant="contained" color="success" onClick={() => setStatusOpen(true)}>
                    激活策略
                  </Button>
                )}
              </Stack>
              <Divider sx={{ my: 1.5 }} />
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(6, minmax(0, 1fr))', gap: 1.5 }}>
                {[
                  [data.strategy.strategy_type === 'futures_pair' ? 'PAIR 指标' : '关联指标',
                    data.strategy.strategy_type === 'futures_pair' ? '4' : String(data.stats.indicatorCount)],
                  ['已成交/订单', `${data.stats.filledOrderCount}/${data.stats.orderCount}`],
                  ['成交', String(data.stats.tradeCount)],
                  ['影子信号', String(data.stats.shadowCount)],
                  ['已实现盈亏', num(data.stats.realizedPnl)],
                  ['手续费', num(data.stats.fees)],
                ].map(([label, value]) => (
                  <Card key={label} variant="outlined">
                    <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                      <Typography variant="caption" color="text.secondary">{label}</Typography>
                      <Typography sx={{ fontSize: 22, fontWeight: 700 }}>{value}</Typography>
                    </CardContent>
                  </Card>
                ))}
              </Box>
              <Stack direction="row" spacing={1} sx={{ mt: 1.5, flexWrap: 'wrap' }} useFlexGap>
                {data.stats.netPositions.length === 0 ? (
                  <Chip size="small" variant="outlined" label="净头寸 0" />
                ) : data.stats.netPositions.map((position) => (
                  <Chip
                    key={position.instrumentId}
                    size="small"
                    color={position.netQty >= 0 ? 'success' : 'error'}
                    variant="outlined"
                    label={`${position.instrumentId} ${position.netQty > 0 ? '+' : ''}${position.netQty} @ ${num(position.avgPrice)}`}
                  />
                ))}
              </Stack>
            </CardContent>
          </Card>

          {data.strategy.strategy_type !== 'futures_pair' && (
          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>关联指标</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>指标</TableCell>
                    <TableCell>类型</TableCell>
                    <TableCell>品种</TableCell>
                    <TableCell align="right">值</TableCell>
                    <TableCell>状态</TableCell>
                    <TableCell>时间</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.indicators.length === 0 && (
                    <TableRow><TableCell colSpan={6} align="center">未关联指标</TableCell></TableRow>
                  )}
                  {data.indicators.map((indicator) => (
                    <TableRow key={indicator.id} hover>
                      <TableCell>{indicator.name}</TableCell>
                      <TableCell>{indicator.indicator_type}</TableCell>
                      <TableCell>{indicator.symbol}</TableCell>
                      <TableCell align="right">{num(indicator.value)} {indicator.unit}</TableCell>
                      <TableCell><Chip size="small" color={statusColor[indicator.status ?? ''] ?? 'default'} label={indicator.status ?? 'N/A'} /></TableCell>
                      <TableCell>{indicator.value_ts ?? '—'}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </CardContent>
          </Card>
          )}

          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', xl: '1fr 1fr' }, gap: 2 }}>
            <Card variant="outlined">
              <CardContent>
                <Typography variant="subtitle2" sx={{ mb: 1 }}>最近订单</Typography>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>时间</TableCell>
                      <TableCell>合约</TableCell>
                      <TableCell>方向</TableCell>
                      <TableCell align="right">价格</TableCell>
                      <TableCell align="right">已成交</TableCell>
                      <TableCell>状态</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {data.orders.length === 0 && (
                      <TableRow><TableCell colSpan={6} align="center">该策略暂无带 strategy_id 的订单</TableCell></TableRow>
                    )}
                    {data.orders.map((order) => (
                      <TableRow key={order.client_order_id} hover>
                        <TableCell>{order.created_at}</TableCell>
                        <TableCell>{order.instrument_id}</TableCell>
                        <TableCell>{order.side === 'B' ? 'BUY' : 'SELL'}</TableCell>
                        <TableCell align="right">{num(order.price)}</TableCell>
                        <TableCell align="right">{order.filled_qty}/{order.qty}</TableCell>
                        <TableCell><Chip size="small" color={statusColor[order.status] ?? 'default'} label={order.status} /></TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
                <TablePagination
                  component="div"
                  count={data.stats.orderCount}
                  page={orderPage}
                  onPageChange={(_, page) => setOrderPage(page)}
                  rowsPerPage={orderSize}
                  onRowsPerPageChange={(event) => { setOrderSize(Number(event.target.value)); setOrderPage(0) }}
                  rowsPerPageOptions={[10, 20, 50]}
                  labelRowsPerPage="每页"
                  labelDisplayedRows={({ from, to, count }) => `${from}-${to} / ${count}`}
                />
              </CardContent>
            </Card>

            <Card variant="outlined">
              <CardContent>
                <Typography variant="subtitle2" sx={{ mb: 1 }}>最近成交</Typography>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>时间</TableCell>
                      <TableCell>合约</TableCell>
                      <TableCell>方向</TableCell>
                      <TableCell align="right">价格</TableCell>
                      <TableCell align="right">数量</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {data.trades.length === 0 && (
                      <TableRow><TableCell colSpan={5} align="center">该策略暂无成交</TableCell></TableRow>
                    )}
                    {data.trades.map((trade) => (
                      <TableRow key={trade.trade_id} hover>
                        <TableCell>{trade.created_at}</TableCell>
                        <TableCell>{trade.instrument_id}</TableCell>
                        <TableCell>{trade.side === 'B' ? 'BUY' : 'SELL'}</TableCell>
                        <TableCell align="right">{num(trade.price)}</TableCell>
                        <TableCell align="right">{trade.qty}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
                <TablePagination
                  component="div"
                  count={data.stats.tradeCount}
                  page={tradePage}
                  onPageChange={(_, page) => setTradePage(page)}
                  rowsPerPage={tradeSize}
                  onRowsPerPageChange={(event) => { setTradeSize(Number(event.target.value)); setTradePage(0) }}
                  rowsPerPageOptions={[10, 20, 50]}
                  labelRowsPerPage="每页"
                  labelDisplayedRows={({ from, to, count }) => `${from}-${to} / ${count}`}
                />
              </CardContent>
            </Card>
          </Box>

          <Card variant="outlined">
            <CardContent>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>影子信号</Typography>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>时间</TableCell>
                    <TableCell>合约</TableCell>
                    <TableCell>方向</TableCell>
                    <TableCell align="right">价格</TableCell>
                    <TableCell align="right">数量</TableCell>
                    <TableCell>信号</TableCell>
                    <TableCell>状态</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.shadowOrders.length === 0 && (
                    <TableRow><TableCell colSpan={7} align="center">暂无影子信号</TableCell></TableRow>
                  )}
                  {data.shadowOrders.map((shadow) => (
                    <TableRow key={shadow.id} hover>
                      <TableCell>{shadow.created_at}</TableCell>
                      <TableCell>{shadow.instrument_id}</TableCell>
                      <TableCell>{shadow.side === 'B' ? 'BUY' : 'SELL'}</TableCell>
                      <TableCell align="right">{num(shadow.price)}</TableCell>
                      <TableCell align="right">{shadow.qty}</TableCell>
                      <TableCell>{shadow.signal}</TableCell>
                      <TableCell><Chip size="small" label={shadow.status} /></TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </CardContent>
          </Card>
        </>
      )}

      <Dialog open={statusOpen} onClose={() => !statusBusy && setStatusOpen(false)} fullWidth maxWidth="xs">
        <DialogTitle>
          {data?.strategy.deployment_status === 'ACTIVE' ? '停止报价' : '激活策略'}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mt: 1 }}>
            {data?.strategy.deployment_status === 'ACTIVE'
              ? `停止 ${data?.strategy.id} 报价：不再产生新订单，保留现有仓位，不自动平仓。`
              : `激活 ${data?.strategy.id} 后从下一 tick 恢复报价；不会先平仓。请确认部署、限额和账户正确。`}
          </Typography>
          {data?.strategy.deployment_status !== 'ACTIVE' && approvedChanges.length > 0 && (
            <TextField select fullWidth size="small" label="LIVE 审批" value={approvalId}
              onChange={(event) => setApprovalId(event.target.value)} sx={{ mt: 2 }}>
              <MenuItem value="">不指定（SHADOW 可省略）</MenuItem>
              {approvedChanges.map((row) => (
                <MenuItem key={String(row.approval_id)} value={String(row.approval_id)}>
                  #{String(row.approval_id)} · {String(row.requested_by)} → {String(row.approved_by)}
                </MenuItem>
              ))}
            </TextField>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setStatusOpen(false)} disabled={statusBusy}>取消</Button>
          <Button
            variant="contained"
            color={data?.strategy.deployment_status === 'ACTIVE' ? 'error' : 'success'}
            onClick={() => void changeStatus()}
            disabled={statusBusy}
          >
            {data?.strategy.deployment_status === 'ACTIVE' ? '确认停止报价' : '确认激活'}
          </Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
