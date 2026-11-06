import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import { useVenues } from '../hooks/useVenues'
import PageSkeleton from '../components/PageSkeleton'
import { Box, Card, CardContent, Chip, Divider, LinearProgress, Stack, Typography } from '@mui/material'

type TelemetryStatus = {
  sessions: number
  states: Record<string, string>
}

type Health = {
  status: string
  service?: string
  time?: string
}

type Consistency = {
  passed: boolean
  issueCount: number
  issues: Array<{ type: string; instrumentId: string; detail: string; severity: string }>
}

export default function Monitoring() {
  const [telemetry, setTelemetry] = useState<TelemetryStatus | null>(null)
  const [health, setHealth] = useState<Health | null>(null)
  const [consistency, setConsistency] = useState<Consistency | null>(null)
  const [loading, setLoading] = useState(true)
  const { venues } = useVenues()

  useEffect(() => {
    let cancelled = false
    apiGet<TelemetryStatus>('/api/v1/telemetry/status')
      .then((status) => { if (!cancelled) setTelemetry(status) })
      .catch(() => { if (!cancelled) setTelemetry(null) })
    apiGet<Consistency>('/api/v1/reconciliation/consistency')
      .then((result) => { if (!cancelled) setConsistency(result) })
      .catch(() => { if (!cancelled) setConsistency(null) })
    fetch('/api/v1/health')
      .then((response) => response.ok ? response.json() : null)
      .then((status) => { if (!cancelled) setHealth(status as Health | null) })
      .catch(() => { if (!cancelled) setHealth(null) })
      .finally(() => { if (!cancelled) setLoading(false) })
    return () => { cancelled = true }
  }, [])

  if (loading) return <PageSkeleton cards={6} />

  const firing = telemetry ? Object.entries(telemetry.states).filter(([, state]) => state === 'FIRING') : []
  const services = [
    { name: 'Control Plane', status: health?.status === 'UP' ? 'UP' : 'DOWN',
      detail: health?.time ? `健康检查 ${new Date(health.time).toLocaleTimeString('zh-CN')}` : '健康检查不可达' },
    ...venues.map((item) => ({
      name: item.name,
      status: item.enabled ? 'UP' : 'DOWN',
      detail: item.detail,
    })),
  ]
  return (
    <Stack spacing={2} data-testid="monitoring-page">
      <Box>
        <Typography variant="h5">系统监控</Typography>
        <Stack direction="row" spacing={1} alignItems="center">
          <Typography variant="caption" color="text.secondary">
            M1 · 影子环境 · 数据为模拟
          </Typography>
          <Chip size="small" color={telemetry ? 'success' : 'default'} label={telemetry ? 'API' : 'MOCK'} />
          {telemetry && <Chip size="small" variant="outlined" label={`WS ${telemetry.sessions}`} />}
          {firing.length > 0 && <Chip size="small" color="error" label={`告警 ${firing.length}`} />}
        </Stack>
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 2 }}>
        {services.map((s) => (
          <Card key={s.name} variant="outlined">
            <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="body2">{s.name}</Typography>
                <Chip size="small" color={s.status === 'UP' ? 'success' : 'error'} label={s.status} />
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
                  <Typography variant="caption">未接入</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={0} />
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">Aeron 队列使用率</Typography>
                  <Typography variant="caption">未接入</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={0} color="success" />
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">ClickHouse 磁盘</Typography>
                  <Typography variant="caption">未接入</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={0} color="warning" />
              </Box>
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              告警
            </Typography>
            <Divider sx={{ mb: 1 }} />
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
    </Stack>
  )
}
