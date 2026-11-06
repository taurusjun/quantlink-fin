import { Box, Card, CardContent, Chip, Divider, LinearProgress, Stack, Typography } from '@mui/material'

const services = [
  { name: 'Aeron Media Driver', status: 'UP', detail: 'aeron:ipc · /dev/shm/aeron' },
  { name: 'Replay Gateway', status: 'UP', detail: 'u50_20260318.csv · 10x' },
  { name: 'Sim Exchange', status: 'UP', detail: '期货+期权 · queue 3' },
  { name: 'Runtime', status: 'UP', detail: 'shard au2612 · p99 42µs' },
  { name: 'Control Plane', status: 'UP', detail: 'Spring Boot · :8080' },
  { name: 'ClickHouse', status: 'UP', detail: 'shadow · TTL 366d' },
]

const alerts = [
  { level: 'WARN', text: '组合 Delta 接近限额：128.4 / 200', time: '09:29:55' },
  { level: 'INFO', text: 'Replay 进度 62% · 1,284,302 ticks', time: '09:29:50' },
  { level: 'INFO', text: 'SimExchange 成交 QF000001 au2612C920 2 手', time: '09:29:58' },
]

export default function Monitoring() {
  return (
    <Stack spacing={2} data-testid="monitoring-page">
      <Box>
        <Typography variant="h5">系统监控</Typography>
        <Typography variant="caption" color="text.secondary">
          M0 骨架 · 影子环境 · 数据为模拟
        </Typography>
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
                  <Typography variant="caption">42µs</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={42} />
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">Aeron 队列使用率</Typography>
                  <Typography variant="caption">12%</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={12} color="success" />
              </Box>
              <Box>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="caption">ClickHouse 磁盘</Typography>
                  <Typography variant="caption">38%</Typography>
                </Stack>
                <LinearProgress variant="determinate" value={38} color="warning" />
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
              {alerts.map((a) => (
                <Stack key={a.text} direction="row" spacing={1} alignItems="center">
                  <Chip
                    size="small"
                    label={a.level}
                    color={a.level === 'WARN' ? 'warning' : 'default'}
                  />
                  <Typography variant="body2" sx={{ flex: 1 }}>
                    {a.text}
                  </Typography>
                  <Typography variant="caption" color="text.secondary">
                    {a.time}
                  </Typography>
                </Stack>
              ))}
            </Stack>
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}
