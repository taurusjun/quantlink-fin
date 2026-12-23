import { useCallback, useEffect, useState } from 'react'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  FormControlLabel,
  Stack,
  Switch,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { apiGet, apiPut } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import { setSoundEnabled, soundEnabled } from '../utils/beep'
import { formatDateTime } from '../utils/format'

type ThresholdStatus = {
  metric: string
  label: string
  threshold: number
  windowSeconds: number
  enabled: boolean
  severity: string
  count: number
  breached: boolean
  updatedAt: string | null
}

type Draft = { threshold: string; windowSeconds: string; enabled: boolean }

export default function RiskThresholds() {
  const [rows, setRows] = useState<ThresholdStatus[]>([])
  const [drafts, setDrafts] = useState<Record<string, Draft>>({})
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState<string | null>(null)
  const [sound, setSound] = useState(soundEnabled)

  const load = useCallback(async () => {
    try {
      const data = await apiGet<ThresholdStatus[]>('/api/v1/risk-thresholds')
      setRows(data)
      setDrafts((current) => {
        const next: Record<string, Draft> = {}
        for (const row of data) {
          next[row.metric] = current[row.metric] ?? {
            threshold: String(row.threshold),
            windowSeconds: String(row.windowSeconds),
            enabled: row.enabled,
          }
        }
        return next
      })
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
    const timer = window.setInterval(() => { void load() }, 5000)
    return () => window.clearInterval(timer)
  }, [load])

  useMarketEvent((payload) => {
    if (payload.type !== 'risk-threshold') return
    void load()
  })

  const patchDraft = (metric: string, patch: Partial<Draft>) =>
    setDrafts((current) => ({ ...current, [metric]: { ...current[metric], ...patch } }))

  const save = async (row: ThresholdStatus) => {
    const draft = drafts[row.metric]
    if (!draft) return
    const threshold = Number(draft.threshold)
    const windowSeconds = Number(draft.windowSeconds)
    if (!Number.isInteger(threshold) || threshold < 0) {
      setError('阈值必须为不小于 0 的整数')
      return
    }
    if (!Number.isInteger(windowSeconds) || windowSeconds < 1 || windowSeconds > 604800) {
      setError('时间窗必须为 1–604800 秒的整数')
      return
    }
    setBusy(row.metric)
    try {
      const saved = await apiPut<ThresholdStatus>(
        `/api/v1/risk-thresholds/${encodeURIComponent(row.metric)}`,
        { threshold, windowSeconds, enabled: draft.enabled })
      setRows((current) => current.map((item) => (item.metric === saved.metric ? saved : item)))
      setDrafts((current) => ({
        ...current,
        [saved.metric]: {
          threshold: String(saved.threshold),
          windowSeconds: String(saved.windowSeconds),
          enabled: saved.enabled,
        },
      }))
      setNotice(`${saved.label}阈值已保存`)
      setError('')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '')
    } finally {
      setBusy(null)
    }
  }

  const toggleSound = (on: boolean) => {
    setSound(on)
    setSoundEnabled(on)
  }

  const breachedCount = rows.filter((row) => row.breached).length

  return (
    <Stack spacing={2} data-testid="risk-thresholds-page">
      <Box>
        <Typography variant="h5">风控阈值</Typography>
        <Typography variant="caption" color="text.secondary">
          按时间窗统计报单/撤单/重复报单/成交笔数，达到阈值触发站内告警与提示音（只预警，不拦截下单）。
        </Typography>
      </Box>
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      <Stack direction="row" spacing={2} alignItems="center">
        {breachedCount > 0
          ? <Chip size="small" color="error" label={`当前预警 ${breachedCount} 项`} />
          : <Chip size="small" color="success" label="当前监测正常" />}
        <Box sx={{ flex: 1 }} />
        <FormControlLabel
          control={<Switch checked={sound} onChange={(event) => toggleSound(event.target.checked)} />}
          label="预警提示音"
        />
        <Button size="small" variant="outlined" onClick={() => void load()}>刷新</Button>
      </Stack>
      <Card variant="outlined">
        <CardContent>
          <Table size="small" data-testid="risk-thresholds-table">
            <TableHead>
              <TableRow>
                <TableCell>指标</TableCell>
                <TableCell>启用</TableCell>
                <TableCell>时间窗（秒）</TableCell>
                <TableCell>阈值（笔）</TableCell>
                <TableCell align="right">当前窗口笔数</TableCell>
                <TableCell>预警状态</TableCell>
                <TableCell>更新时间</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => {
                const draft = drafts[row.metric]
                return (
                  <TableRow key={row.metric} hover data-testid={`threshold-row-${row.metric}`}>
                    <TableCell>
                      <Typography variant="body2">{row.label}</Typography>
                      <Typography variant="caption" color="text.secondary">{row.metric}</Typography>
                    </TableCell>
                    <TableCell>
                      <Switch
                        size="small"
                        checked={draft?.enabled ?? row.enabled}
                        onChange={(event) => patchDraft(row.metric, { enabled: event.target.checked })}
                        inputProps={{ 'aria-label': `${row.label}启用` }}
                      />
                    </TableCell>
                    <TableCell>
                      <TextField
                        size="small"
                        type="number"
                        sx={{ width: 110 }}
                        value={draft?.windowSeconds ?? String(row.windowSeconds)}
                        onChange={(event) => patchDraft(row.metric, { windowSeconds: event.target.value })}
                        inputProps={{ 'aria-label': `${row.label}时间窗` }}
                      />
                    </TableCell>
                    <TableCell>
                      <TextField
                        size="small"
                        type="number"
                        sx={{ width: 100 }}
                        value={draft?.threshold ?? String(row.threshold)}
                        onChange={(event) => patchDraft(row.metric, { threshold: event.target.value })}
                        inputProps={{ 'aria-label': `${row.label}阈值` }}
                      />
                    </TableCell>
                    <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                      {row.count}
                    </TableCell>
                    <TableCell>
                      <Chip
                        size="small"
                        color={row.breached ? 'error' : 'success'}
                        label={row.breached ? '预警' : '正常'}
                      />
                    </TableCell>
                    <TableCell>
                      <Typography variant="caption" color="text.secondary">
                        {row.updatedAt ? formatDateTime(row.updatedAt) : '—'}
                      </Typography>
                    </TableCell>
                    <TableCell align="right">
                      <Button
                        size="small"
                        variant="contained"
                        disabled={busy === row.metric || loading}
                        onClick={() => void save(row)}
                      >
                        保存
                      </Button>
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </CardContent>
      </Card>
      <Typography variant="caption" color="text.secondary">
        预警规则：启用且阈值大于 0 时，窗口内笔数 ≥ 阈值即写入「系统告警」并弹出顶部横幅
        + 播放提示音；笔数回落至阈值以下自动解除。当前为监测预警，不拦截或拒绝委托。
      </Typography>
    </Stack>
  )
}
