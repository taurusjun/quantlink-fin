import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost, apiPut } from '../api/client'
import { useMarketData } from '../hooks/useMarketData'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  MenuItem,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import AddIcon from '@mui/icons-material/Add'
import InsightsIcon from '@mui/icons-material/Insights'

type InstrumentOption = {
  id: string
  instrument_type: string
  active: boolean
}

type StrategyOption = {
  id: string
  name: string
}

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol: string
  strategy_id?: string | null
  timeframe: string
  params_json: string
  unit: string
  color: string
  warning_threshold: number | null
  critical_threshold: number | null
  enabled: boolean
  value: number | null
  status: string | null
  message: string | null
  value_ts: string | null
}

const MOCK: Indicator[] = [
  { id: 'iv_atm_au', name: 'AU 平值 IV', indicator_type: 'OPT_ATM_IV', symbol: 'au2612', timeframe: '1m', params_json: '{}', unit: '%', color: '#f5a623', warning_threshold: 22, critical_threshold: 28, enabled: true, value: 19.2, status: 'OK', message: '', value_ts: new Date().toISOString() },
  { id: 'iv_rank_au', name: 'AU IV Rank', indicator_type: 'OPT_IV_RANK', symbol: 'au2612', timeframe: '1d', params_json: '{}', unit: '0-100', color: '#4fc3f7', warning_threshold: 70, critical_threshold: 85, enabled: true, value: 63.5, status: 'OK', message: '', value_ts: new Date().toISOString() },
  { id: 'rr25_au', name: 'AU 25Δ RR', indicator_type: 'OPT_25D_RR', symbol: 'au2612', timeframe: '1m', params_json: '{}', unit: 'vol pt', color: '#ab47bc', warning_threshold: 3, critical_threshold: 5, enabled: true, value: 1.8, status: 'OK', message: '', value_ts: new Date().toISOString() },
  { id: 'spread_au', name: 'AU 盘口价差', indicator_type: 'SPREAD_TICKS', symbol: 'au2612', timeframe: '1s', params_json: '{}', unit: 'tick', color: '#26a69a', warning_threshold: 2, critical_threshold: 4, enabled: true, value: 1, status: 'OK', message: '', value_ts: new Date().toISOString() },
  { id: 'delta_pf', name: '组合 Delta', indicator_type: 'PORTFOLIO_GREEK', symbol: 'PORTFOLIO', timeframe: '1s', params_json: '{}', unit: '元', color: '#ffb74d', warning_threshold: 150, critical_threshold: 200, enabled: true, value: 128.4, status: 'OK', message: '', value_ts: new Date().toISOString() },
  { id: 'vega_pf', name: '组合 Vega', indicator_type: 'PORTFOLIO_GREEK', symbol: 'PORTFOLIO', timeframe: '1s', params_json: '{}', unit: '元/vol', color: '#ef5350', warning_threshold: 3000, critical_threshold: 5000, enabled: true, value: -3240, status: 'WARN', message: '接近限额', value_ts: new Date().toISOString() },
]

const TYPES = [
  ['FUT_EMA', '双均线 EMA'],
  ['FUT_ATR', 'ATR'],
  ['FUT_VWAP_DEV', 'VWAP 偏离'],
  ['OPT_ATM_IV', '平值 IV'],
  ['OPT_IV_RANK', 'IV Rank'],
  ['OPT_25D_RR', '25Δ 风险逆转'],
  ['OPT_25D_BF', '25Δ 蝶式'],
  ['SPREAD_TICKS', '盘口价差'],
  ['PORTFOLIO_GREEK', '组合 Greeks'],
  ['CUSTOM', '自定义'],
]

function statusColor(status: string | null): 'success' | 'warning' | 'error' | 'default' {
  if (status === 'OK') return 'success'
  if (status === 'WARN') return 'warning'
  if (status === 'CRIT' || status === 'STALE') return 'error'
  return 'default'
}

function fmt(value: number | null) {
  if (value === null || value === undefined) return '—'
  return Math.abs(value) >= 1000 ? value.toLocaleString('zh-CN', { maximumFractionDigits: 1 }) : value.toFixed(2)
}

function age(ts: string | null) {
  if (!ts) return '无数据'
  const seconds = Math.max(0, Math.round((Date.now() - new Date(ts).getTime()) / 1000))
  if (seconds < 60) return `${seconds}s 前`
  return `${Math.floor(seconds / 60)}m 前`
}

function isStale(ts: string | null) {
  if (!ts) return true
  return Date.now() - new Date(ts).getTime() > 10_000
}

const EMPTY = {
  id: '',
  name: '',
  type: 'OPT_ATM_IV',
  symbol: 'au2612',
  strategyId: '',
  timeframe: '1m',
  unit: '%',
  warning: '',
  critical: '',
  window: '20',
}

export default function Indicators() {
  const [rows, setRows] = useState<Indicator[]>([])
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'MOCK' | 'API'>('MOCK')
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<string | null>(null)
  const [form, setForm] = useState({ ...EMPTY })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const [strategies, setStrategies] = useState<StrategyOption[]>([])
  const [filterSymbol, setFilterSymbol] = useState('')
  const [filterStrategy, setFilterStrategy] = useState('')
  const { indicators: liveIndicators } = useMarketData()

  const reload = useCallback(async () => {
    try {
      const data = await apiGet<Indicator[]>('/api/v1/indicators')
      setRows(data)
      setSource('API')
      setLoading(false)
    } catch {
      setRows(MOCK)
      setSource('MOCK')
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void reload()
    void apiGet<InstrumentOption[]>('/api/v1/instruments').then(setInstruments).catch(() => setInstruments([]))
    void apiGet<StrategyOption[]>('/api/v1/strategies').then(setStrategies).catch(() => setStrategies([]))
  }, [reload])

  useEffect(() => {
    setRows((current) => current.map((row) => {
      const live = liveIndicators[row.id]
      if (!live) return row
      return {
        ...row,
        value: live.value,
        status: live.status,
        value_ts: new Date(live.timestampMs).toISOString(),
      }
    }))
  }, [liveIndicators])

  if (loading) return <PageSkeleton cards={6} />

  const openCreate = () => {
    setEditing(null)
    setForm({ ...EMPTY, id: `ind_${Date.now().toString(36)}` })
    setOpen(true)
  }

  const openEdit = (row: Indicator) => {
    setEditing(row.id)
    setForm({
      id: row.id,
      name: row.name,
      type: row.indicator_type,
      symbol: row.symbol,
      strategyId: row.strategy_id ?? '',
      timeframe: row.timeframe,
      unit: row.unit,
      warning: row.warning_threshold === null ? '' : String(row.warning_threshold),
      critical: row.critical_threshold === null ? '' : String(row.critical_threshold),
      window: '20',
    })
    setOpen(true)
  }

  const save = async () => {
    setError('')
    const payload = {
      id: form.id,
      name: form.name,
      indicatorType: form.type,
      symbol: form.symbol,
      strategyId: form.strategyId || null,
      timeframe: form.timeframe,
      paramsJson: JSON.stringify({ window: Number(form.window) || 20 }),
      unit: form.unit,
      color: '#f5a623',
      warningThreshold: form.warning === '' ? null : Number(form.warning),
      criticalThreshold: form.critical === '' ? null : Number(form.critical),
      enabled: true,
    }
    try {
      if (editing) {
        await apiPut(`/api/v1/indicators/${editing}`, payload)
        setNotice(`已更新 ${form.name}`)
      } else {
        await apiPost('/api/v1/indicators', payload)
        setNotice(`已创建 ${form.name}`)
      }
      setOpen(false)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存失败')
    }
  }

  const filteredRows = rows.filter((row) => {
    if (filterStrategy === '__none__') {
      if (row.strategy_id) return false
    } else if (filterStrategy && row.strategy_id !== filterStrategy) {
      return false
    }
    if (filterSymbol && row.symbol !== filterSymbol) return false
    return true
  })
  const warnCount = filteredRows.filter((row) => row.status === 'WARN' || row.status === 'CRIT').length
  const staleCount = filteredRows.filter((row) => isStale(row.value_ts)).length

  return (
    <Stack spacing={2} data-testid="indicator-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">指标中心</Typography>
          <Typography variant="caption" color="text.secondary">
            指标是一等对象 · 驾驶舱 / 期权链 / 策略引用同一 indicator_id + version
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small" color={source === 'API' ? 'success' : 'default'} label={source} />
          <Button variant="contained" size="small" startIcon={<AddIcon />} onClick={openCreate}
            data-testid="create-indicator">
            新建指标
          </Button>
        </Stack>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
        <Chip size="small" label={`筛选 ${filteredRows.length} / 全部 ${rows.length}`} color="primary" />
        <Chip size="small" color={warnCount > 0 ? 'warning' : 'default'} label={`告警 ${warnCount}`} />
        <Chip size="small" color={staleCount > 0 ? 'error' : 'default'} label={`无数据/过期 ${staleCount}`} />
        <Chip size="small" variant="outlined" label="单位必须显式显示" />
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5}>
            <TextField size="small" select label="策略筛选" value={filterStrategy}
              onChange={(e) => setFilterStrategy(e.target.value)} sx={{ minWidth: 220 }}>
              <MenuItem value="">全部策略</MenuItem>
              <MenuItem value="__none__">未关联</MenuItem>
              {strategies.map((strategy) => (
                <MenuItem key={strategy.id} value={strategy.id}>{strategy.id}</MenuItem>
              ))}
            </TextField>
            <TextField size="small" select label="品种筛选" value={filterSymbol}
              onChange={(e) => setFilterSymbol(e.target.value)} sx={{ minWidth: 180 }}>
              <MenuItem value="">全部品种</MenuItem>
              {instruments.filter((instrument) => instrument.active).map((instrument) => (
                <MenuItem key={instrument.id} value={instrument.id}>{instrument.id}</MenuItem>
              ))}
            </TextField>
            <Button size="small" onClick={() => { setFilterStrategy(''); setFilterSymbol('') }}>
              清除筛选
            </Button>
          </Stack>
        </CardContent>
      </Card>

      <Box
        data-testid="indicator-grid"
        sx={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 2 }}
      >
        {filteredRows.map((row) => {
          const displayStatus = isStale(row.value_ts) ? 'STALE' : row.status
          return (
          <Card key={row.id} variant="outlined" sx={{ borderColor: displayStatus === 'CRIT' ? 'error.main' : undefined }}>
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
                <Box>
                  <Stack direction="row" spacing={1} alignItems="center">
                    <InsightsIcon sx={{ fontSize: 17, color: row.color }} />
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{row.name}</Typography>
                  </Stack>
                  <Typography variant="caption" color="text.secondary">
                    {row.indicator_type} · {row.symbol} · {row.timeframe}
                  </Typography>
                  {row.strategy_id && (
                    <Chip size="small" variant="outlined" label={row.strategy_id} sx={{ mt: 0.5, height: 18, fontSize: 10 }} />
                  )}
                </Box>
                <Chip size="small" color={statusColor(displayStatus)} label={displayStatus ?? 'N/A'} />
              </Stack>

              <Stack direction="row" alignItems="baseline" spacing={1} sx={{ mt: 1.5 }}>
                <Typography sx={{ fontSize: 30, fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>
                  {fmt(row.value)}
                </Typography>
                <Typography variant="caption" color="text.secondary">{row.unit}</Typography>
              </Stack>
              <Typography variant="caption" color="text.secondary">
                {age(row.value_ts)} · {row.message || '正常'}
              </Typography>

              <Divider sx={{ my: 1.2 }} />
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="caption" color="text.secondary">
                  预警 {row.warning_threshold ?? '—'} / 严重 {row.critical_threshold ?? '—'}
                </Typography>
                <Button size="small" onClick={() => openEdit(row)}>编辑</Button>
              </Stack>
            </CardContent>
          </Card>
          )
        })}
      </Box>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{editing ? '编辑指标' : '新建指标'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField size="small" label="指标 ID" value={form.id}
              disabled={Boolean(editing)} onChange={(e) => setForm({ ...form, id: e.target.value })} />
            <TextField size="small" label="显示名称" value={form.name}
              onChange={(e) => setForm({ ...form, name: e.target.value })} />
            <TextField size="small" select label="指标类型" value={form.type}
              onChange={(e) => setForm({ ...form, type: e.target.value })}>
              {TYPES.map(([value, label]) => <MenuItem key={value} value={value}>{label}</MenuItem>)}
            </TextField>
            <TextField size="small" select label="关联策略" value={form.strategyId}
              onChange={(e) => setForm({ ...form, strategyId: e.target.value })}>
              <MenuItem value="">不关联</MenuItem>
              {strategies.map((strategy) => (
                <MenuItem key={strategy.id} value={strategy.id}>{strategy.id}</MenuItem>
              ))}
            </TextField>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="品种" value={form.symbol}
                onChange={(e) => setForm({ ...form, symbol: e.target.value })}>
                {instruments.filter((instrument) => instrument.active).map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.instrument_type}
                  </MenuItem>
                ))}
                {!instruments.some((instrument) => instrument.active && instrument.id === form.symbol) && (
                  <MenuItem value={form.symbol}>{form.symbol}</MenuItem>
                )}
              </TextField>
              <TextField size="small" select fullWidth label="周期" value={form.timeframe}
                onChange={(e) => setForm({ ...form, timeframe: e.target.value })}>
                {['1s', '1m', '5m', '30m', '1d'].map((tf) => <MenuItem key={tf} value={tf}>{tf}</MenuItem>)}
              </TextField>
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="单位" value={form.unit}
                onChange={(e) => setForm({ ...form, unit: e.target.value })} />
              <TextField size="small" fullWidth label="窗口" value={form.window}
                onChange={(e) => setForm({ ...form, window: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="预警阈值" value={form.warning}
                onChange={(e) => setForm({ ...form, warning: e.target.value })} />
              <TextField size="small" fullWidth label="严重阈值" value={form.critical}
                onChange={(e) => setForm({ ...form, critical: e.target.value })} />
            </Stack>
            <Alert severity="info">
              指标保存后由 Runtime 按周期计算；控制面只存定义和最新值。缺失数据必须显示 N/A/STALE，禁止用 0 冒充。
            </Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void save()}>保存</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
