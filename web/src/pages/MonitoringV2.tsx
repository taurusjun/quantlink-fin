import { useEffect, useRef, useState } from 'react'
import { useMarketEvent } from '../hooks/useMarketData'
import { apiGet } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert, Box, Card, CardContent, Chip, Stack, Table, TableBody, TableCell,
  TableHead, TableRow, Typography,
} from '@mui/material'

type Status = {
  environment: string
  controlPlane: string
  agentOnline: boolean
  orsRunning: boolean
  marketFresh: boolean
  marketAgeMs: number
  agents: Array<Record<string, unknown>>
  ors: Array<Record<string, unknown>>
  simVenue?: Record<string, unknown> | null
  serverTime: number
}

const tone = (ok: boolean) => ok ? 'success' : 'error'

export default function MonitoringV2() {
  const [status, setStatus] = useState<Status | null>(null)
  const [error, setError] = useState('')

  // P1-07: system status refreshes on WS events, not on a 5s poll.
  const [reloadTick, setReloadTick] = useState(0)
  const reloadTimer = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    if (payload.type !== 'alert' && payload.type !== 'strategy-view'
      && payload.type !== 'account_snapshot') return
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
    reloadTimer.current = window.setTimeout(() => setReloadTick((n) => n + 1), 1500)
  })
  useEffect(() => () => {
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
  }, [])

  useEffect(() => {
    let cancelled = false
    const load = () => {
      apiGet<Status>('/api/v1/system/status')
        .then((data) => { if (!cancelled) { setStatus(data); setError('') } })
        .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '状态加载失败') })
    }
    load()
    return () => { cancelled = true }
  }, [reloadTick])

  if (!status) return error ? <Alert severity="error">{error}</Alert> : <PageSkeleton />

  return (
    <Box data-testid="monitoring-page">
      <Typography variant="h5" sx={{ mb: 2 }}>系统监控</Typography>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
        <Card variant="outlined" sx={{ flex: 1 }}><CardContent>
          <Typography variant="caption" color="text.secondary">环境</Typography>
          <Typography variant="h6">{status.environment}</Typography>
        </CardContent></Card>
        <Card variant="outlined" sx={{ flex: 1 }}><CardContent>
          <Typography variant="caption" color="text.secondary">Control Plane</Typography>
          <Chip size="small" color={tone(status.controlPlane === 'UP')} label={status.controlPlane} />
        </CardContent></Card>
        <Card variant="outlined" sx={{ flex: 1 }}><CardContent>
          <Typography variant="caption" color="text.secondary">Agent / ORS</Typography>
          <Stack direction="row" spacing={1}>
            <Chip size="small" color={tone(status.agentOnline)} label={status.agentOnline ? 'Agent 在线' : 'Agent 离线'} />
            <Chip size="small" color={tone(status.orsRunning)} label={status.orsRunning ? 'ORS 运行' : 'ORS 停止'} />
          </Stack>
        </CardContent></Card>
        <Card variant="outlined" sx={{ flex: 1 }}><CardContent>
          <Typography variant="caption" color="text.secondary">行情</Typography>
          <Chip size="small" color={tone(status.marketFresh)}
            label={status.marketFresh ? '新鲜' : `延迟 ${status.marketAgeMs}ms`} />
        </CardContent></Card>
      </Stack>
      <Card variant="outlined" sx={{ mb: 2 }}>
        <CardContent><Typography variant="subtitle2">ORS</Typography></CardContent>
        <Table size="small">
          <TableHead><TableRow>
            <TableCell>ORS</TableCell><TableCell>Agent</TableCell><TableCell>账户</TableCell>
            <TableCell>状态</TableCell><TableCell align="right">Order</TableCell><TableCell align="right">Update</TableCell>
          </TableRow></TableHead>
          <TableBody>
            {status.ors.map((row) => (
              <TableRow key={String(row.ors_id)}>
                <TableCell>{String(row.ors_id)}</TableCell>
                <TableCell>{String(row.agent_id ?? '-')}</TableCell>
                <TableCell>{String(row.account_id ?? '-')}</TableCell>
                <TableCell><Chip size="small" label={String(row.status)} color={tone(String(row.status) === 'RUNNING')} /></TableCell>
                <TableCell align="right">{String(row.order_stream ?? '-')}</TableCell>
                <TableCell align="right">{String(row.update_stream ?? '-')}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
      {status.simVenue && (
        <Card variant="outlined"><CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>SimVenue</Typography>
          <Stack direction="row" spacing={2} flexWrap="wrap">
            <Typography variant="body2">orders {String(status.simVenue.orders ?? '-')}</Typography>
            <Typography variant="body2">positions {String(status.simVenue.positions ?? '-')}</Typography>
            <Typography variant="body2">trades {String(status.simVenue.tradesFilled ?? '-')}</Typography>
            <Typography variant="body2">sequence {String(status.simVenue.sequence ?? '-')}</Typography>
            <Typography variant="body2">connected {String(status.simVenue.connected ?? '-')}</Typography>
          </Stack>
        </CardContent></Card>
      )}
    </Box>
  )
}
