import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import {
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

const mockStrategies = [
  {
    id: 'TEST-STRAT-OPT-01',
    type: 'option_quoting',
    target: 'au2612',
    version: 'v0.1.0',
    status: 'ACTIVE',
    mode: 'SIM',
  },
  {
    id: 'TEST-STRAT-HEDGE-01',
    type: 'simple_hedging',
    target: 'au2612',
    version: 'v0.1.0',
    status: 'ACTIVE',
    mode: 'SIM',
  },
  {
    id: 'TEST-STRAT-PAIR-01',
    type: 'futures_pair',
    target: 'ag2612/ag2702',
    version: 'v0.1.0',
    status: 'SHADOW',
    mode: 'REPLAY',
  },
]

type StrategyRow = {
  id: string
  type: string
  target: string
  version: string
  status: string
  mode: string
}

type ApiStrategy = {
  id: string
  strategy_type: string
  status: string
  version: string
  config_json: string
}

export default function Strategies() {
  const [strategies, setStrategies] = useState<StrategyRow[]>(mockStrategies)
  const [source, setSource] = useState<'MOCK' | 'API'>('MOCK')

  useEffect(() => {
    let cancelled = false
    apiGet<ApiStrategy[]>('/api/v1/strategies')
      .then((rows) => {
        if (cancelled) return
        setStrategies(rows.map((row) => {
          let target = '-'
          try {
            const config = JSON.parse(row.config_json) as { underlying?: string }
            target = config.underlying ?? '-'
          } catch {
            target = '-'
          }
          return {
            id: row.id,
            type: row.strategy_type,
            target,
            version: row.version,
            status: row.status,
            mode: row.status === 'ACTIVE' ? 'SIM' : 'REPLAY',
          }
        }))
        setSource('API')
      })
      .catch(() => setSource('MOCK'))
    return () => { cancelled = true }
  }, [])

  return (
    <Stack spacing={2} data-testid="strategies-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">策略配置</Typography>
          <Typography variant="caption" color="text.secondary">
            配置 → 校验 → 部署 → 影子 → 激活 → 回滚
          </Typography>
        </Box>
        <Button variant="contained" size="small" data-testid="create-strategy">
          新建策略
        </Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label={`全部 ${strategies.length}`} color="primary" />
            <Chip size="small" variant="outlined" label={`ACTIVE ${strategies.filter((s) => s.status === 'ACTIVE').length}`} />
            <Chip size="small" variant="outlined" label={`SHADOW ${strategies.filter((s) => s.status === 'SHADOW').length}`} />
            <Chip size="small" color={source === 'API' ? 'success' : 'default'} label={source} />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="strategy-table">
            <TableHead>
              <TableRow>
                <TableCell>策略 ID</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>标的</TableCell>
                <TableCell>版本</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>模式</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {strategies.map((s) => (
                <TableRow key={s.id} hover>
                  <TableCell>{s.id}</TableCell>
                  <TableCell>{s.type}</TableCell>
                  <TableCell>{s.target}</TableCell>
                  <TableCell>{s.version}</TableCell>
                  <TableCell>
                    <Chip
                      size="small"
                      color={s.status === 'ACTIVE' ? 'success' : 'default'}
                      label={s.status}
                    />
                  </TableCell>
                  <TableCell>{s.mode}</TableCell>
                  <TableCell align="right">
                    <Button size="small">详情</Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>
            最近部署
          </Typography>
          <Stack spacing={1.2}>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-OPT-01 · v0.1.0</Typography>
              <Chip size="small" color="success" label="部署成功" />
            </Stack>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-HEDGE-01 · v0.1.0</Typography>
              <Chip size="small" color="success" label="部署成功" />
            </Stack>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">TEST-STRAT-PAIR-01 · v0.1.0</Typography>
              <Chip size="small" color="warning" label="影子模式" />
            </Stack>
          </Stack>
        </CardContent>
      </Card>
    </Stack>
  )
}
