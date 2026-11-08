import { useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { apiGet, apiPost, fetchWsTicket } from '../api/client'
import { useVenues } from '../hooks/useVenues'
import PageSkeleton from '../components/PageSkeleton'
import { Alert, Box, Button, Card, CardContent, Chip, Divider, LinearProgress, Stack, Typography } from '@mui/material'

type TelemetryStatus = {
  sessions: number
  states: Record<string, string>
  runtime?: Record<string, Record<string, number>>
  clickhouse?: {
    enabled: boolean
    database: string
    written?: number
    dropped?: number
    queue?: number
  }
}

type Health = {
  status: string
  service?: string
  time?: string
}

type SystemStatus = {
  environment?: string
  controlPlane?: string
  agentOnline?: boolean
  orsRunning?: boolean
  marketFresh?: boolean
  marketAgeMs?: number
  simVenue?: {
    venueId?: string
    accountId?: string
    sequence?: number
    sequenceGap?: number
    journalBytes?: number
    ordersReceived?: number
    ordersRejected?: number
    tradesFilled?: number
    lastMatchLatencyMs?: number
    maxMatchLatencyMs?: number
    snapshotAgeMs?: number
    duplicateOrders?: number
    backpressureEvents?: number
    persistenceErrors?: number
    lastPersistenceError?: string
    journalLagMs?: number
    lastEventAgeMs?: number
    lastEventAt?: number
    healthAt?: number
    connected?: boolean
    orders?: number
    positions?: number
    error?: string
  } | null
}

type SystemAlert = {
  id: number
  name: string
  severity: string
  status: string
  message: string
  runbook_url: string
}

type ScopedStatus = {
  scope_type: string
  scope_id: string
  passed: boolean
  issue_count: number
  issues_json: string
  updated_at: string
}

type Consistency = {
  passed: boolean
  issueCount: number
  issues: Array<{ type: string; instrumentId: string; detail: string; severity: string }>
}

type VenueReconResult = {
  passed: boolean
  scope: string
  available: boolean
  localOrders: number
  venueOrders: number
  differences: string[]
}

type VenueRecon = {
  simLocal: VenueReconResult
  simVenue: VenueReconResult
}

function parseReconIssues(json: string) {
  try {
    const rows = JSON.parse(json)
    return Array.isArray(rows) ? rows : []
  } catch {
    return []
  }
}

function Sparkline({ values }: { values: number[] }) {
  if (values.length === 0) return <Typography variant="caption" color="text.secondary">—</Typography>
  const max = Math.max(...values, 1)
  const points = values.map((value, index) => `${(index / Math.max(1, values.length - 1)) * 100},${28 - (value / max) * 26}`).join(' ')
  return (
    <svg viewBox="0 0 100 30" preserveAspectRatio="none" style={{ width: '100%', height: 28 }}>
      <polyline points={points} fill="none" stroke="currentColor" strokeWidth="1.5" vectorEffect="non-scaling-stroke" />
    </svg>
  )
}

export default function Monitoring() {
  const [telemetry, setTelemetry] = useState<TelemetryStatus | null>(null)
  const [health, setHealth] = useState<Health | null>(null)
  const [system, setSystem] = useState<SystemStatus | null>(null)
  const [apiError, setApiError] = useState('')
  const [paused, setPaused] = useState(false)
  const [history, setHistory] = useState<number[]>([])
  const pausedRef = useRef(false)
  const [consistency, setConsistency] = useState<Consistency | null>(null)
  const [scoped, setScoped] = useState<ScopedStatus[]>([])
  const [venueRecon, setVenueRecon] = useState<VenueRecon | null>(null)
  const [systemAlerts, setSystemAlerts] = useState<SystemAlert[]>([])
  const [loading, setLoading] = useState(true)
  const { venues } = useVenues()
  const kiosk = new URLSearchParams(useLocation().search).get('kiosk') === '1'

  useEffect(() => {
    let cancelled = false
    let socket: WebSocket | null = null
    const connect = async () => {
      try {
        await fetchWsTicket()
        if (cancelled) return
        const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
        socket = new WebSocket(`${protocol}//${window.location.host}/ws/telemetry`)
        socket.onmessage = () => {
          if (pausedRef.current) return
          apiGet<TelemetryStatus>('/api/v1/telemetry/status')
            .then((status) => { if (!cancelled) setTelemetry(status) })
            .catch(() => {})
        }
      } catch {
        // fail closed; telemetry panels stay at their last explicit state
      }
    }
    void connect()
    apiGet<TelemetryStatus>('/api/v1/telemetry/status')
      .then((status) => { if (!cancelled) setTelemetry(status) })
      .catch(() => { if (!cancelled) setTelemetry(null) })
    apiGet<Consistency>('/api/v1/reconciliation/consistency')
      .then((result) => { if (!cancelled) setConsistency(result) })
      .catch(() => { if (!cancelled) setConsistency(null) })
    apiGet<ScopedStatus[]>('/api/v1/reconciliation/status')
      .then((result) => { if (!cancelled) setScoped(result) })
      .catch(() => { if (!cancelled) setScoped([]) })
    apiGet<VenueRecon>('/api/v1/reconciliation/venue')
      .then((result) => { if (!cancelled) setVenueRecon(result) })
      .catch(() => { if (!cancelled) setVenueRecon(null) })
    apiGet<SystemAlert[]>('/api/v1/system-alerts?status=OPEN')
      .then((result) => { if (!cancelled) setSystemAlerts(result) })
      .catch(() => { if (!cancelled) setSystemAlerts([]) })
    Promise.all([
      fetch('/api/v1/health')
        .then((response) => response.ok ? response.json() : null)
        .then((status) => { if (!cancelled) setHealth(status as Health | null) })
        .catch(() => { if (!cancelled) setHealth(null) }),
      apiGet<SystemStatus>('/api/v1/system/status')
        .then((status) => { if (!cancelled) setSystem(status) })
        .catch((ex) => {
          if (!cancelled) {
            setSystem(null)
            setApiError(ex instanceof Error ? ex.message : '系统状态不可用')
          }
        }),
    ]).finally(() => { if (!cancelled) setLoading(false) })
    return () => {
      cancelled = true
      socket?.close()
    }
  }, [])

  useEffect(() => { pausedRef.current = paused }, [paused])
  useEffect(() => {
    const timer = window.setInterval(() => {
      if (pausedRef.current) return
      apiGet<SystemStatus>('/api/v1/system/status').then(setSystem).catch(() => setSystem(null))
      apiGet<Consistency>('/api/v1/reconciliation/consistency').then(setConsistency).catch(() => setConsistency(null))
      apiGet<ScopedStatus[]>('/api/v1/reconciliation/status').then(setScoped).catch(() => setScoped([]))
      apiGet<VenueRecon>('/api/v1/reconciliation/venue').then(setVenueRecon).catch(() => setVenueRecon(null))
      apiGet<SystemAlert[]>('/api/v1/system-alerts?status=OPEN').then(setSystemAlerts).catch(() => setSystemAlerts([]))
      apiGet<TelemetryStatus>('/api/v1/telemetry/status').then(setTelemetry).catch(() => setTelemetry(null))
    }, 5000)
    return () => window.clearInterval(timer)
  }, [])
  useEffect(() => {
    if (!telemetry) return
    const values = Object.values(telemetry.runtime ?? {})
    const p99 = values.length ? Math.max(...values.map((row) => Number(row.tickToDecisionP99Ns ?? 0))) / 1_000_000 : 0
    setHistory((current) => [...current, p99].slice(-60))
  }, [telemetry])


  const actSystemAlert = async (id: number, action: 'ack' | 'silence') => {
    try {
      if (action === 'silence') {
        await apiPost(`/api/v1/system-alerts/${id}/silence`, { minutes: 30 })
      } else {
        await apiPost(`/api/v1/system-alerts/${id}/ack`, {})
      }
      setSystemAlerts(await apiGet<SystemAlert[]>('/api/v1/system-alerts?status=OPEN'))
    } catch (ex) {
      setApiError(ex instanceof Error ? ex.message : '系统告警操作失败')
    }
  }

  if (loading) return <PageSkeleton cards={6} />

  const firing = telemetry ? Object.entries(telemetry.states).filter(([, state]) => state === 'FIRING') : []
  const runtime = Object.values(telemetry?.runtime ?? {})
  const runtimeP99Ms = runtime.length
    ? Math.max(...runtime.map((row) => Number(row.tickToDecisionP99Ns ?? 0))) / 1_000_000
    : null
  const queueDepth = runtime.length
    ? Math.max(...runtime.map((row) => Number(row.runnerQueueDepth ?? 0)))
    : null
  const backpressure = runtime.reduce((sum, row) => sum + Number(row.aeronBackpressure ?? 0), 0)
  const clickhouse = telemetry?.clickhouse
  const services = [
    { name: 'Control Plane', status: system?.controlPlane === 'UP' ? 'HEALTHY' : 'DOWN',
      detail: health?.time ? `健康检查 ${new Date(health.time).toLocaleTimeString('zh-CN')}` : '健康检查不可达' },
    { name: 'Runtime Agent', status: system?.agentOnline ? 'ONLINE' : 'OFFLINE',
      detail: system ? `agentOnline=${system.agentOnline}` : 'system/status 不可用' },
    { name: 'ORS', status: system?.orsRunning ? 'RUNNING' : 'STOPPED',
      detail: system ? `orsRunning=${system.orsRunning}` : 'system/status 不可用' },
    ...(system?.simVenue ? [{
      name: 'Sim Venue',
      status: system.simVenue.connected ? 'RUNNING' : 'DOWN',
      detail: system.simVenue.error
        ? `health error: ${system.simVenue.error}`
        : `seq=${system.simVenue.sequence ?? '—'} · gap=${system.simVenue.sequenceGap ?? 0} · match=${system.simVenue.lastMatchLatencyMs ?? '—'}ms · reject=${system.simVenue.ordersRejected ?? 0} · trades=${system.simVenue.tradesFilled ?? 0} · journalLag=${system.simVenue.journalLagMs ?? '—'}ms · snapshotAge=${system.simVenue.snapshotAgeMs ?? '—'}ms`
    }] : []),
    { name: 'Market', status: system?.marketFresh ? 'FRESH' : 'STALE',
      detail: system?.marketAgeMs == null ? '行情年龄未知' : `行情年龄 ${system.marketAgeMs} ms` },
    ...venues.map((item) => ({
      name: item.name,
      status: item.enabled ? 'ENABLED' : 'DISABLED',
      detail: item.detail,
    })),
  ]
  return (
    <Stack spacing={2} data-testid="monitoring-page">
      <Box>
        <Typography variant="h5">系统监控</Typography>
        <Stack direction="row" spacing={1} alignItems="center">
          <Typography variant="caption" color="text.secondary">
            {system?.environment ?? 'ENV?'} · 真实服务状态
          </Typography>
          <Chip size="small" color={telemetry ? 'success' : 'default'} label={telemetry ? 'API' : 'DOWN'} />
          {telemetry && <Chip size="small" variant="outlined" label={`WS ${telemetry.sessions}`} />}
          <Chip size="small" clickable variant="outlined" label={paused ? '继续刷新' : '暂停刷新'}
            onClick={() => setPaused((value) => !value)} />
          {firing.length > 0 && <Chip size="small" color="error" label={`告警 ${firing.length}`} />}
        </Stack>
      </Box>
      {apiError && <Alert severity="error">{apiError}</Alert>}

      <Box sx={{ display: 'grid', gridTemplateColumns: kiosk ? 'repeat(2, minmax(0, 1fr))' : 'repeat(3, minmax(0, 1fr))', gap: 2 }}>
        {services.map((s) => (
          <Card key={s.name} variant="outlined">
            <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="body2">{s.name}</Typography>
                <Chip size="small"
                  color={['HEALTHY', 'ONLINE', 'RUNNING', 'FRESH', 'ENABLED'].includes(s.status)
                    ? 'success' : 'error'}
                  label={s.status} />
              </Stack>
              <Typography variant="caption" color="text.secondary">
                {s.detail}
              </Typography>
            </CardContent>
          </Card>
        ))}
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              关键指标
            </Typography>
            <Stack spacing={1.5}>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">Runtime p99 延迟</Typography>
                  <Typography variant="caption">
                    {runtimeP99Ms == null ? '未接入' : `${runtimeP99Ms.toFixed(2)} ms`}
                  </Typography>
                </Stack>
                <LinearProgress variant="determinate"
                  value={runtimeP99Ms == null ? 0 : Math.min(100, runtimeP99Ms / 20 * 100)} />
                <Box sx={{ color: 'primary.main', height: 28 }}><Sparkline values={history} /></Box>
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">Aeron 队列 / 背压</Typography>
                  <Typography variant="caption">
                    {queueDepth == null ? '未接入' : `${queueDepth} / ${backpressure}`}
                  </Typography>
                </Stack>
                <LinearProgress variant="determinate"
                  value={queueDepth == null ? 0 : Math.min(100, queueDepth / 100 * 100)} color="success" />
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">ClickHouse 遥测</Typography>
                  <Typography variant="caption">
                    {clickhouse?.enabled
                      ? `${clickhouse.written ?? 0} 条 / 队列 ${clickhouse.queue ?? 0}`
                      : '未接入'}
                  </Typography>
                </Stack>
                <LinearProgress variant="determinate"
                  value={clickhouse?.enabled ? 100 : 0} color="warning" />
              </Box>
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
              <Typography variant="subtitle2">系统告警</Typography>
              <Button size="small" href="/system-alerts">全部</Button>
            </Stack>
            <Divider sx={{ mb: 1 }} />
            <Stack spacing={1}>
              {systemAlerts.slice(0, 5).map((alert) => (
                <Stack key={alert.id} spacing={0.5}>
                  <Stack direction="row" spacing={1} alignItems="center">
                    <Chip size="small" color={alert.severity === 'P0' ? 'error' : 'warning'}
                      label={alert.severity} />
                    <Typography variant="body2" sx={{ flex: 1 }}>{alert.name}: {alert.message}</Typography>
                  </Stack>
                  <Stack direction="row" spacing={0.5}>
                    <Button size="small" onClick={() => void actSystemAlert(alert.id, 'ack')}>确认</Button>
                    <Button size="small" color="warning"
                      onClick={() => void actSystemAlert(alert.id, 'silence')}>静默30m</Button>
                    <Button size="small" href={alert.runbook_url.replace('/runbooks/system-alerts.md', '/runbooks/system-alerts')} target="_blank">Runbook</Button>
                  </Stack>
                </Stack>
              ))}
              {systemAlerts.length === 0 && (
                <Typography variant="body2" color="text.secondary">暂无系统告警</Typography>
              )}
            </Stack>
            <Divider sx={{ my: 1.5 }} />
            <Typography variant="subtitle2" sx={{ mb: 1 }}>遥测状态</Typography>
            <Stack spacing={1.2}>
              {firing.map(([name]) => (
                <Stack key={name} direction="row" spacing={1} alignItems="center">
                  <Chip size="small" label="ALERT" color="error" />
                  <Typography variant="body2" sx={{ flex: 1 }}>
                    {name} 触发阈值
                  </Typography>
                </Stack>
              ))}
              {firing.length === 0 && (
                <Typography variant="body2" color="text.secondary">暂无告警</Typography>
              )}
            </Stack>
          </CardContent>
        </Card>
      </Box>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="subtitle2">策略级对账 Gate</Typography>
            <Chip size="small" color={scoped.length === 0 ? 'default' : scoped.every((row) => row.passed) ? 'success' : 'warning'}
              label={scoped.length === 0 ? '未接入' : `${scoped.filter((row) => !row.passed).length} 个失败`} />
          </Stack>
          <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
            {scoped.map((row) => (
              <Chip key={`${row.scope_type}:${row.scope_id}`} size="small"
                color={row.passed ? 'success' : 'error'}
                label={`${row.scope_id} ${row.passed ? 'PASS' : `FAIL(${row.issue_count})`}`}
                title={row.issues_json} />
            ))}
            {scoped.length === 0 && <Typography variant="body2" color="text.secondary">无策略级对账状态</Typography>}
          </Stack>
          {scoped.filter((row) => !row.passed).flatMap((row) =>
            parseReconIssues(row.issues_json).map((issue: { type?: string; detail?: string }, index: number) => (
              <Typography key={`${row.scope_id}-${index}`} variant="caption" color="error" sx={{ display: 'block', mt: 0.75 }}>
                {row.scope_id} · {issue.detail ?? issue.type}
              </Typography>
            )))}
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="subtitle2">持仓/成交一致性对账</Typography>
            <Chip
              size="small"
              color={consistency?.passed ? 'success' : consistency ? 'warning' : 'default'}
              label={consistency ? (consistency.passed ? '一致' : `${consistency.issueCount} 个差异`) : '未接入'}
            />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          {!consistency && <Typography variant="body2" color="text.secondary">对账接口不可用</Typography>}
          {consistency?.passed && <Typography variant="body2" color="text.secondary">持仓与成交推算一致</Typography>}
          {consistency?.issues.map((issue, index) => (
            <Stack key={`${issue.type}-${index}`} direction="row" spacing={1} alignItems="center" sx={{ mb: 0.75 }}>
              <Chip size="small" color={issue.severity === 'P0' ? 'error' : 'warning'} label={issue.severity} />
              <Typography variant="body2" sx={{ flex: 1 }}>
                {issue.instrumentId} · {issue.detail}
              </Typography>
            </Stack>
          ))}
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="subtitle2">场所级对账</Typography>
            <Chip size="small"
              color={!venueRecon ? 'default' : venueRecon.simLocal.passed && venueRecon.simVenue.passed ? 'success' : 'warning'}
              label={!venueRecon ? '未接入'
                : venueRecon.simLocal.passed && venueRecon.simVenue.passed ? '全部一致' : '存在差异'} />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          {!venueRecon && <Typography variant="body2" color="text.secondary">场所对账接口不可用</Typography>}
          {venueRecon && [venueRecon.simLocal, venueRecon.simVenue].map((row) => (
            <Box key={row.scope} sx={{ mb: 1 }}>
              <Stack direction="row" spacing={1} alignItems="center">
                <Chip size="small" color={row.available ? (row.passed ? 'success' : 'error') : 'default'}
                  label={`${row.scope} ${row.available ? (row.passed ? 'PASS' : 'FAIL') : 'N/A'}`} />
                <Typography variant="caption" color="text.secondary">
                  localOrders={row.localOrders} · venueOrders={row.venueOrders}
                </Typography>
              </Stack>
              {row.differences.map((difference, index) => (
                <Typography key={`${row.scope}-${index}`} variant="caption" color="error" sx={{ display: 'block', ml: 1 }}>
                  {difference}
                </Typography>
              ))}
            </Box>
          ))}
        </CardContent>
      </Card>
    </Stack>
  )
}
