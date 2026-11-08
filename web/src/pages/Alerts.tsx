import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material'

type StrategyAlert = {
  alert_id: number
  strategy_id: string
  instrument_id: string
  side: string
  price: number
  qty: number
  reason: string
  status: string
  created_at: string
  acked_at: string | null
  acked_by: string
  silenced_until?: string | null
}

export default function Alerts() {
  const [alerts, setAlerts] = useState<StrategyAlert[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [statusFilter, setStatusFilter] = useState<'NEW' | 'ACK' | 'ALL'>('NEW')

  const load = useCallback(async () => {
    try {
      setAlerts(await apiGet<StrategyAlert[]>(
        `/api/v1/strategy/alerts?status=${statusFilter}&today=true&limit=200`))
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载消息失败')
    } finally {
      setLoading(false)
    }
  }, [statusFilter])

  useEffect(() => {
    void load()
    const timer = window.setInterval(() => { void load() }, 5000)
    return () => window.clearInterval(timer)
  }, [load])

  const ackAll = async () => {
    for (const alert of alerts.filter((item) => item.status === 'NEW')) {
      await apiPost(`/api/v1/strategy/alerts/${alert.alert_id}/ack`, {})
    }
    await load()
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

  const newCount = alerts.filter((alert) => alert.status === 'NEW').length

  return (
    <Stack spacing={2} data-testid="alerts-page">
      <Box>
        <Typography variant="h5">消息中心</Typography>
        <Typography variant="caption" color="text.secondary">
          仅显示当天策略提醒；记录保留 7 天
        </Typography>
      </Box>

      {error && <Alert severity="error">{error}</Alert>}

      <Stack direction="row" spacing={1} alignItems="center">
        <Chip size="small" color="warning" label={`待处理 ${newCount}`} />
        <Chip size="small" variant="outlined" label={`当前 ${alerts.length}`} />
        {(['NEW', 'ACK', 'ALL'] as const).map((value) => (
          <Chip key={value} size="small" clickable
            color={statusFilter === value ? 'primary' : 'default'}
            variant={statusFilter === value ? 'filled' : 'outlined'}
            label={value === 'NEW' ? '待处理' : value === 'ACK' ? '已确认' : '全部'}
            onClick={() => setStatusFilter(value)} />
        ))}
        <Box sx={{ flex: 1 }} />
        <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
        <Button size="small" variant="contained" disabled={newCount === 0}
          onClick={() => void ackAll()}>全部确认</Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>策略</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell>原因</TableCell>
                <TableCell>时间</TableCell>
                <TableCell>状态</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {alerts.map((alert) => (
                <TableRow key={alert.alert_id} hover>
                  <TableCell>{alert.strategy_id}</TableCell>
                  <TableCell>{alert.instrument_id}</TableCell>
                  <TableCell>{alert.side}</TableCell>
                  <TableCell align="right">{alert.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{alert.qty}</TableCell>
                  <TableCell>{alert.reason}</TableCell>
                  <TableCell>{new Date(alert.created_at).toLocaleString('zh-CN')}</TableCell>
                  <TableCell>
                    <Chip size="small" color={alert.status === 'NEW' ? 'warning' : 'success'} label={alert.status} />
                  </TableCell>
                  <TableCell align="right">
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
              {alerts.length === 0 && (
                <TableRow><TableCell colSpan={9} align="center">今天暂无策略提醒</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
    </Stack>
  )
}
