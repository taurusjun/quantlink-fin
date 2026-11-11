import { useCallback, useEffect, useState } from 'react'
import { apiDelete, apiGet } from '../api/client'
import CommonConfigDialog from '../components/CommonConfigDialog'
import PageSkeleton from '../components/PageSkeleton'
import { useConfirm } from '../components/ConfirmDialog'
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

type CommonConfig = Record<string, unknown> & {
  source?: 'GLOBAL' | 'OVERRIDE'
}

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
  const confirm = useConfirm()
  const [rows, setRows] = useState<Row[]>([])
  const [globals, setGlobals] = useState<CommonConfig>({})
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [target, setTarget] = useState<string | null>(null)
  const [globalOpen, setGlobalOpen] = useState(false)

  const reload = useCallback(async () => {
    setError('')
    try {
      const [globalConfig, strategies] = await Promise.all([
        apiGet<CommonConfig>('/api/v1/common-config/defaults'),
        apiGet<ApiStrategy[]>('/api/v1/strategies'),
      ])
      setGlobals(globalConfig)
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

  const reset = async (id: string) => {
    setError('')
    try {
      await apiDelete(`/api/v1/strategies/${encodeURIComponent(id)}/common-config`)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '恢复全局默认失败')
    }
  }

  if (loading) return <PageSkeleton cards={3} />

  return (
    <Stack spacing={2} data-testid="common-config-page">
      <Box>
        <Typography variant="h5">通用配置</Typography>
        <Typography variant="caption" color="text.secondary">
          全局默认 + 策略覆盖；策略没有覆盖时继承全局默认。通用参数不写入任何策略私有配置。
        </Typography>
      </Box>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Box>
              <Typography variant="subtitle1">全局默认</Typography>
              <Typography variant="caption" color="text.secondary">
                所有未单独覆盖的策略继承这组参数。
              </Typography>
            </Box>
            <Button variant="contained" size="small" onClick={() => setGlobalOpen(true)}>
              编辑全局默认
            </Button>
          </Stack>
          <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
            <Chip size="small" label={`SIZE ${text(globals.size)}`} />
            <Chip size="small" label={`MAX_SIZE ${text(globals.max_size)}`} />
            <Chip size="small" label={`SLOP_TICKS ${text(globals.slop_ticks)}`} />
            <Chip size="small" label={`最大挂单 ${text(globals.max_open_orders)}`} />
            <Chip size="small" label={`MAX_LOSS ${text(globals.max_loss)}`} />
            <Chip size="small" label={`收盘前停止 ${text(globals.closeout_before_end_minutes)} 分钟`} />
            <Chip size="small" label={`收盘前强平 ${text(globals.aggressive_before_end_minutes)} 分钟`} />
          </Stack>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1.5 }}>
            <Chip size="small" label={`策略 ${rows.length}`} color="primary" />
            <Chip size="small" variant="outlined" label="GLOBAL = 继承全局默认" />
            <Chip size="small" variant="outlined" label="OVERRIDE = 策略覆盖" />
            <Box sx={{ flex: 1 }} />
            <Button size="small" onClick={() => void reload()}>刷新</Button>
          </Stack>

          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>策略 ID</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>生效来源</TableCell>
                <TableCell align="right">SIZE</TableCell>
                <TableCell align="right">MAX_SIZE</TableCell>
                <TableCell align="right">SLOP_TICKS</TableCell>
                <TableCell align="right">最大挂单</TableCell>
                <TableCell align="right">MAX_LOSS</TableCell>
                <TableCell>收盘前停止</TableCell>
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
                  <TableCell>
                    <Chip
                      size="small"
                      color={row.common.source === 'OVERRIDE' ? 'warning' : 'default'}
                      label={row.common.source ?? 'GLOBAL'}
                    />
                  </TableCell>
                  <TableCell align="right">{text(row.common.size)}</TableCell>
                  <TableCell align="right">{text(row.common.max_size)}</TableCell>
                  <TableCell align="right">{text(row.common.slop_ticks)}</TableCell>
                  <TableCell align="right">{text(row.common.max_open_orders)}</TableCell>
                  <TableCell align="right">{text(row.common.max_loss)}</TableCell>
                  <TableCell>{text(row.common.closeout_before_end_minutes)} 分钟</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => setTarget(row.id)}>
                      {row.common.source === 'OVERRIDE' ? '编辑覆盖' : '创建覆盖'}
                    </Button>
                    {row.common.source === 'OVERRIDE' && (
                      <Button size="small" color="warning" onClick={() => void reset(row.id)}>
                        恢复默认
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && (
                <TableRow>
                  <TableCell colSpan={11} align="center">暂无策略</TableCell>
                </TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <CommonConfigDialog
        strategyId="GLOBAL"
        global
        open={globalOpen}
        onClose={() => {
          void confirm({
            title: '放弃未保存配置',
            message: '关闭将丢失未保存的通用配置，确认关闭？',
            confirmLabel: '关闭',
            danger: true,
          }).then((ok) => { if (ok) setGlobalOpen(false) })
        }}
        onSaved={() => void reload()}
      />

      {target && (
        <CommonConfigDialog
          strategyId={target}
          open={target !== null}
          onClose={() => {
            void confirm({
              title: '放弃未保存配置',
              message: '关闭将丢失当前策略配置，确认关闭？',
              confirmLabel: '关闭',
              danger: true,
            }).then((ok) => { if (ok) setTarget(null) })
          }}
          onSaved={() => void reload()}
        />
      )}
    </Stack>
  )
}
