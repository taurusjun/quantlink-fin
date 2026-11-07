import { useCallback, useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import CommonConfigDialog from '../components/CommonConfigDialog'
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

type ApiStrategy = {
  id: string
  strategy_type: string
  status: string
}

type CommonConfig = Record<string, unknown>

type Row = {
  id: string
  type: string
  status: string
  common: CommonConfig
}

function text(value: unknown, fallback = '—') {
  return value == null || value === '' ? fallback : String(value)
}

export default function CommonConfigPage() {
  const [rows, setRows] = useState<Row[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [target, setTarget] = useState<string | null>(null)

  const reload = useCallback(async () => {
    setError('')
    try {
      const strategies = await apiGet<ApiStrategy[]>('/api/v1/strategies')
      const loaded = await Promise.all(strategies.map(async (strategy) => {
        const common = await apiGet<CommonConfig>(
          `/api/v1/strategies/${encodeURIComponent(strategy.id)}/common-config`,
        ).catch(() => ({}))
        return {
          id: strategy.id,
          type: strategy.strategy_type,
          status: strategy.status,
          common,
        }
      }))
      setRows(loaded)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载通用配置失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void reload()
  }, [reload])

  if (loading) return <PageSkeleton cards={3} />

  return (
    <Stack spacing={2} data-testid="common-config-page">
      <Box>
        <Typography variant="h5">通用配置</Typography>
        <Typography variant="caption" color="text.secondary">
          通用执行与风控参数，保存到 strategy_common_configs；不写入任何策略私有配置。
        </Typography>
      </Box>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1.5 }}>
            <Chip size="small" label={`策略 ${rows.length}`} color="primary" />
            <Chip size="small" variant="outlined" label="独立于 PAIR / 期权私有参数" />
            <Box sx={{ flex: 1 }} />
            <Button size="small" onClick={() => void reload()}>刷新</Button>
          </Stack>

          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>策略 ID</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>状态</TableCell>
                <TableCell align="right">SIZE</TableCell>
                <TableCell align="right">MAX_SIZE</TableCell>
                <TableCell align="right">SLOP_TICKS</TableCell>
                <TableCell align="right">最大挂单</TableCell>
                <TableCell align="right">MAX_LOSS</TableCell>
                <TableCell>收盘停止</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.id} hover>
                  <TableCell>{row.id}</TableCell>
                  <TableCell>{row.type}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined" label={row.status} />
                  </TableCell>
                  <TableCell align="right">{text(row.common.size)}</TableCell>
                  <TableCell align="right">{text(row.common.max_size)}</TableCell>
                  <TableCell align="right">{text(row.common.slop_ticks)}</TableCell>
                  <TableCell align="right">{text(row.common.max_open_orders)}</TableCell>
                  <TableCell align="right">{text(row.common.max_loss)}</TableCell>
                  <TableCell>{text(row.common.closeout_time)}</TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => setTarget(row.id)}>编辑通用参数</Button>
                  </TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && (
                <TableRow>
                  <TableCell colSpan={10} align="center">暂无策略</TableCell>
                </TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      {target && (
        <CommonConfigDialog
          strategyId={target}
          open={target !== null}
          onClose={() => setTarget(null)}
          onSaved={() => void reload()}
        />
      )}
    </Stack>
  )
}
