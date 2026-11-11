import { useCallback, useEffect, useRef, useState } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { useNavigate } from 'react-router-dom'
import { apiGet, apiPost } from '../api/client'
import { formatDateTime } from '../utils/format'
import PageSkeleton from '../components/PageSkeleton'
import PageHeader from '../components/PageHeader'
import DataTable from '../components/DataTable'
import { useConfirm } from '../components/ConfirmDialog'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Checkbox,
  Chip,
  Stack,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

type StrategyAlert = {
  alert_id: number
  strategy_id: string
  strategy_name?: string | null
  instrument_id: string
  side: string
  price: number
  qty: number
  reason: string
  severity?: string
  occurrence_count?: number
  last_seen?: string
  status: string
  created_at: string
  acked_at: string | null
  acked_by: string
  silenced_until?: string | null
}

export default function Alerts() {
  const confirm = useConfirm()
  const navigate = useNavigate()
  const [alerts, setAlerts] = useState<StrategyAlert[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [statusFilter, setStatusFilter] = useState<'NEW' | 'ACK' | 'ALL'>('NEW')
  // Alerts are kept for 7 days; defaulting to today hid everything after midnight.
  const [todayOnly, setTodayOnly] = useState(false)
  const [busy, setBusy] = useState(false)
  const [pendingCount, setPendingCount] = useState(0)
  const [strategyFilter, setStrategyFilter] = useState('')
  const [instrumentFilter, setInstrumentFilter] = useState('')
  const [selected, setSelected] = useState<number[]>([])

  const load = useCallback(async () => {
    try {
      setAlerts(await apiGet<StrategyAlert[]>(
        `/api/v1/strategy/alerts?status=${statusFilter}&today=${todayOnly}&limit=200`))
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载消息失败')
    } finally {
      setLoading(false)
    }
  }, [statusFilter, todayOnly])

  // P1-07: alert changes arrive over the global WS; no periodic polling.
  const [reloadTick, setReloadTick] = useState(0)
  const reloadTimer = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    if (payload.type !== 'alert' && payload.type !== 'strategy-view') return
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
    reloadTimer.current = window.setTimeout(() => setReloadTick((n) => n + 1), 800)
  })
  useEffect(() => () => {
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
  }, [])

  useEffect(() => {
    const loadPending = () => apiGet<StrategyAlert[]>(
      `/api/v1/strategy/alerts?status=NEW&today=${todayOnly}&limit=200`)
      .then((rows) => setPendingCount(rows.length)).catch(() => setPendingCount(0))
    void loadPending()
  }, [todayOnly, reloadTick])

  useEffect(() => {
    void load()
  }, [load, reloadTick])

  const visible = alerts.filter((alert) =>
    (!strategyFilter || alert.strategy_id.toLowerCase().includes(strategyFilter.toLowerCase()))
    && (!instrumentFilter || alert.instrument_id.toLowerCase().includes(instrumentFilter.toLowerCase())))

  const ackAll = async () => {
    const targets = selected.length > 0
      ? visible.filter((item) => selected.includes(item.alert_id) && item.status === 'NEW')
      : visible.filter((item) => item.status === 'NEW')
    if (targets.length === 0 || busy) return
    if (!(await confirm({
      title: '确认提醒',
      message: `确认 ${targets.length} 条提醒？`,
      confirmLabel: '确认',
    }))) return
    setBusy(true)
    let failed = 0
    for (const alert of targets) {
      try {
        await apiPost(`/api/v1/strategy/alerts/${alert.alert_id}/ack`, {})
      } catch {
        failed++
      }
    }
    setSelected([])
    await load()
    setBusy(false)
    if (failed > 0) setError(`${failed} 条确认失败`)
  }

  const silence = async (id: number) => {
    try {
      await apiPost(`/api/v1/strategy/alerts/${id}/silence`, { minutes: 30 })
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '静默失败')
    }
  }

  const ack = async (id: number) => {
    try {
      await apiPost(`/api/v1/strategy/alerts/${id}/ack`, {})
      setAlerts((current) => current.filter((alert) => alert.alert_id !== id))
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '确认失败')
    }
  }

  if (loading) return <PageSkeleton cards={2} />

  const newCount = visible.filter((alert) => alert.status === 'NEW').length

  return (
    <Stack spacing={2} data-testid="alerts-page">
      <PageHeader title="消息中心"
        subtitle="同指纹告警聚合为一行；P0 优先，超过 24 小时未处理的告警不再默认展示" />

      {error && <Alert severity="error">{error}</Alert>}

      <Stack direction="row" spacing={1} alignItems="center">
        <Chip size="small" color="warning" label={`待处理 ${pendingCount}`} />
        <Chip size="small" variant="outlined" label={`当前 ${visible.length}/${alerts.length}`} />
        {(['NEW', 'ACK', 'ALL'] as const).map((value) => (
          <Chip key={value} size="small" clickable
            color={statusFilter === value ? 'primary' : 'default'}
            variant={statusFilter === value ? 'filled' : 'outlined'}
            label={value === 'NEW' ? '待处理' : value === 'ACK' ? '已确认' : '全部'}
            onClick={() => setStatusFilter(value)} />
        ))}
        <TextField size="small" label="策略" value={strategyFilter}
          onChange={(event) => setStrategyFilter(event.target.value)} sx={{ width: 160 }} />
        <TextField size="small" label="合约" value={instrumentFilter}
          onChange={(event) => setInstrumentFilter(event.target.value)} sx={{ width: 140 }} />
        <Box sx={{ flex: 1 }} />
        <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
        <Chip size="small" clickable variant={todayOnly ? 'filled' : 'outlined'}
          label={todayOnly ? '仅今天' : '全部日期'} onClick={() => setTodayOnly((value) => !value)} />
        <Button size="small" variant="contained" disabled={newCount === 0 || busy}
          onClick={() => void ackAll()}>{busy ? '确认中…' : '全部确认'}</Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <DataTable>
            <TableHead>
              <TableRow>
                <TableCell padding="checkbox">
                  <Checkbox size="small"
                    checked={visible.length > 0 && visible.every((alert) => selected.includes(alert.alert_id))}
                    indeterminate={selected.length > 0 && !visible.every((alert) => selected.includes(alert.alert_id))}
                    onChange={(_, checked) => setSelected(checked ? visible.map((alert) => alert.alert_id) : [])} />
                </TableCell>
                <TableCell>策略</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell>级别</TableCell>
                <TableCell>原因</TableCell>
                <TableCell>最后</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>确认人/时间</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visible.map((alert) => (
                <TableRow key={alert.alert_id} hover sx={{ cursor: 'pointer' }}
                  onClick={() => navigate(`/strategy-center?strategyId=${encodeURIComponent(alert.strategy_id)}&tab=messages`)}>
                  <TableCell padding="checkbox" onClick={(event) => event.stopPropagation()}>
                    <Checkbox size="small" checked={selected.includes(alert.alert_id)}
                      onChange={(_, checked) => setSelected((current) => checked
                        ? [...current, alert.alert_id]
                        : current.filter((id) => id !== alert.alert_id))} />
                  </TableCell>
                  <TableCell>
                    <Typography variant="body2">{alert.strategy_name ?? alert.strategy_id}</Typography>
                    <Typography variant="caption" color="text.secondary">{alert.strategy_id}</Typography>
                  </TableCell>
                  <TableCell>{alert.instrument_id}</TableCell>
                  <TableCell>{alert.side}</TableCell>
                  <TableCell align="right">{alert.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{alert.qty}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined"
                      color={alert.severity === 'P0' ? 'error'
                        : alert.severity === 'P1' ? 'warning' : 'default'}
                      label={alert.severity ?? 'P2'} />
                  </TableCell>
                  <TableCell>
                    {alert.reason}
                    {(alert.occurrence_count ?? 1) > 1 && (
                      <Chip size="small" color="error" variant="outlined" sx={{ ml: 0.5 }}
                        label={`×${alert.occurrence_count}`} />
                    )}
                  </TableCell>
                  <TableCell>
                    {formatDateTime(alert.last_seen ?? alert.created_at)}
                    <Typography variant="caption" display="block" color="text.secondary">
                      首次 {formatDateTime(alert.created_at)}
                    </Typography>
                  </TableCell>
                  <TableCell>
                    <Chip size="small" color={alert.status === 'NEW' ? 'warning' : 'success'} label={alert.status} />
                  </TableCell>
                  <TableCell>
                    {alert.acked_by || '—'}
                    {alert.acked_at ? ` · ${formatDateTime(alert.acked_at)}` : ''}
                  </TableCell>
                  <TableCell align="right" onClick={(event) => event.stopPropagation()}>
                    {alert.status === 'NEW' && (
                      <>
                        <Button size="small" onClick={() => void ack(alert.alert_id)}>确认</Button>
                        <Button size="small" color="warning"
                          onClick={() => void silence(alert.alert_id)}>静默30m</Button>
                      </>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {visible.length === 0 && (
                <TableRow><TableCell colSpan={13} align="center">
                  暂无策略提醒 · <Button size="small" onClick={() => void load()}>刷新</Button>
                </TableCell></TableRow>
              )}
            </TableBody>
          </DataTable>
        </CardContent>
      </Card>
    </Stack>
  )
}
