import { useCallback, useEffect, useRef, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import { formatDateTime } from '../utils/format'
import PageSkeleton from '../components/PageSkeleton'
import { useMarketEvent } from '../hooks/useMarketData'
import {
  Alert, Box, Button, Card, CardContent, Chip, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, Typography,
} from '@mui/material'

type SystemAlert = {
  id: number
  name: string
  severity: string
  status: string
  message: string
  value: number
  runbook_url: string
  first_seen: string
  last_seen: string
  acked_by: string
  silenced_until: string | null
}

const runbookHref = (url: string) => url.replace('/runbooks/system-alerts.md', '/runbooks/system-alerts').replace('/runbooks/system-alerts', '/runbooks/system-alerts')

const severityColor = (severity: string) =>
  severity === 'P0' ? 'error' : severity === 'P1' ? 'warning' : 'default'

export default function SystemAlerts() {
  const [rows, setRows] = useState<SystemAlert[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [filter, setFilter] = useState<'OPEN' | 'ALL'>('OPEN')
  const [busy, setBusy] = useState<number | null>(null)
  const [notice, setNotice] = useState('')

  const load = useCallback(async () => {
    try {
      setRows(await apiGet<SystemAlert[]>(`/api/v1/system-alerts?status=${filter}`))
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载系统告警失败')
    } finally {
      setLoading(false)
    }
  }, [filter])

  const wsReload = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    if (String(payload.type ?? '') !== 'alert') return
    if (wsReload.current) window.clearTimeout(wsReload.current)
    wsReload.current = window.setTimeout(() => { void load() }, 500)
  })
  useEffect(() => {
    void load()
    const timer = window.setInterval(() => { void load() }, 60_000)
    return () => {
      window.clearInterval(timer)
      if (wsReload.current) window.clearTimeout(wsReload.current)
    }
  }, [load])

  const act = async (id: number, action: 'ack' | 'silence' | 'resolve') => {
    if (busy !== null) return
    setBusy(id)
    try {
      if (action === 'silence') {
        await apiPost(`/api/v1/system-alerts/${id}/silence`, { minutes: 30 })
      } else {
        await apiPost(`/api/v1/system-alerts/${id}/${action}`, {})
      }
      setNotice(`告警 ${id} 已${action === 'ack' ? '确认' : action === 'silence' ? '静默 30 分钟' : '解决'}`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '操作失败')
    } finally {
      setBusy(null)
    }
  }

  if (loading) return <PageSkeleton variant="table" />

  return (
    <Stack spacing={2} data-testid="system-alerts-page">
      <Box>
        <Typography variant="h5">系统告警</Typography>
        <Typography variant="caption" color="text.secondary">
          遥测阈值、行情/执行健康；与策略提醒分开发送，支持 ack、静默和 runbook。
        </Typography>
        <Button size="small" href="/runbooks/system-alerts" sx={{ ml: 1 }}>Runbook 索引</Button>
      </Box>
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}

      <Stack direction="row" spacing={1} alignItems="center">
        {(['OPEN', 'ALL'] as const).map((value) => (
          <Chip key={value} clickable label={value === 'OPEN' ? '未解决' : '全部'}
            color={filter === value ? 'primary' : 'default'}
            variant={filter === value ? 'filled' : 'outlined'}
            onClick={() => setFilter(value)} />
        ))}
        <Box sx={{ flex: 1 }} />
        <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Table size="small" stickyHeader>
            <TableHead>
              <TableRow>
                <TableCell>级别</TableCell><TableCell>告警</TableCell><TableCell>消息</TableCell>
                <TableCell>状态</TableCell><TableCell>首次</TableCell><TableCell>最近</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.id} hover>
                  <TableCell><Chip size="small" color={severityColor(row.severity)} label={row.severity} /></TableCell>
                  <TableCell>{row.name}</TableCell>
                  <TableCell>{row.message}</TableCell>
                  <TableCell>
                    <Chip size="small" label={row.status}
                      color={row.status === 'RESOLVED' ? 'success' : row.status === 'NEW' ? 'warning' : 'default'} />
                  </TableCell>
                  <TableCell>{formatDateTime(row.first_seen)}</TableCell>
                  <TableCell>{formatDateTime(row.last_seen)}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" href={runbookHref(row.runbook_url)} target="_blank">Runbook</Button>
                    {row.status !== 'RESOLVED' && (
                      <>
                        <Button size="small" disabled={busy === row.id}
                          onClick={() => void act(row.id, 'ack')}>确认</Button>
                        <Button size="small" color="warning" disabled={busy === row.id}
                          onClick={() => void act(row.id, 'silence')}>静默30m</Button>
                        <Button size="small" color="success" disabled={busy === row.id}
                          onClick={() => void act(row.id, 'resolve')}>解决</Button>
                      </>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && (
                <TableRow><TableCell colSpan={7} align="center">暂无系统告警</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
    </Stack>
  )
}
