import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { apiGet, apiGetOrCache, apiPost, apiPut } from '../api/client'
import { useMarketData } from '../hooks/useMarketData'
import { useRole } from '../hooks/useRole'
import { useVenues } from '../hooks/useVenues'
import PageSkeleton from '../components/PageSkeleton'
import PairConfigDialog from '../components/PairConfigDialog'
import CommonConfigDialog from '../components/CommonConfigDialog'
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
  Step,
  StepLabel,
  Stepper,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

type StrategyRow = {
  id: string
  type: string
  target: string
  version: string
  status: string
  deploymentStatus: string
  deploymentId?: number
  mode: string
}

type ApiStrategy = {
  id: string
  strategy_type: string
  status: string
  version: string
  config_json: string
  target?: string | null
  last_mode?: string | null
  deployment_status?: string
  deployment_id?: number
  target_ors_id?: string | null
  actual_state?: string
}

type DeploymentRow = {
  deployment_id: number
  strategy_id: string
  strategy_version: string
  target_ors_id: string | null
  status: string
  desired_state: string
  actual_state: string
  created_at: string
}

type InstrumentOption = {
  id: string
  instrument_type: string
  active: boolean
}

const mockStrategies: StrategyRow[] = [
  { id: 'TEST-STRAT-OPT-01', type: 'option_quoting', target: 'au2612', version: 'v0.1.0', status: 'ACTIVE', deploymentStatus: 'ACTIVE', mode: 'RUNNING' },
  { id: 'TEST-STRAT-HEDGE-01', type: 'simple_hedging', target: 'au2612', version: 'v0.1.0', status: 'ACTIVE', deploymentStatus: 'ACTIVE', mode: 'RUNNING' },
  { id: 'TEST-STRAT-PAIR-01', type: 'futures_pair', target: 'ag2612/ag2702', version: 'v0.1.0', status: 'SHADOW', deploymentStatus: 'UNDEPLOYED', mode: 'REPLAY' },
]

const TEMPLATES = [
  ['OPTION_QUOTING', '期权做市', '双边报价 + 库存偏置 + 期权链过滤'],
  ['SIMPLE_HEDGING', 'Delta 对冲', '组合 Delta 越限后期货对冲'],
  ['FUTURES_PAIR', '期货价差', '跨月/跨品种价差'],
  ['CUSTOM', '自定义', '后续接入指标条件组合'],
]

const STEPS = ['模板', '标的与期权链', '报价参数', '风险与部署']

// PAIR-private keys only (strategy_pair_configs.advanced_json).
const PAIR_ADVANCED_FIELDS = [
  ['beginPlace', 'BEGIN_PLACE'],
  ['longPlace', 'LONG_PLACE'],
  ['shortPlace', 'SHORT_PLACE'],
  ['beginRemove', 'BEGIN_REMOVE'],
  ['longRemove', 'LONG_REMOVE'],
  ['shortRemove', 'SHORT_REMOVE'],
  ['hedgeThres', 'HEDGE_THRES'],
  ['hedgeSizeRatio', 'HEDGE_SIZE_RATIO'],
] as const

// Common keys only (strategy_common_configs).
const COMMON_WIZARD_FIELDS = [
  ['slopTicks', 'SLOP_TICKS'],
  ['maxSize', 'MAX_SIZE'],
  ['bidSize', 'BID_SIZE'],
  ['askSize', 'ASK_SIZE'],
  ['bidMaxSize', 'BID_MAX_SIZE'],
  ['askMaxSize', 'ASK_MAX_SIZE'],
  ['maxQuoteLevel', 'MAX_QUOTE_LEVEL'],
  ['supportingOrders', 'SUPPORTING_ORDERS'],
  ['fixSize', 'FIX_SIZE'],
  ['oppQty', 'OPP_QTY'],
  ['maxOrders', 'MAX_ORDERS'],
  ['maxTradedQty', 'MAX_TRADED_QTY'],
  ['cross', 'CROSS'],
  ['pilFactor', 'PIL_FACTOR'],
  ['absposThres', 'ABSPOS_THRES'],
  ['upnlLoss', 'UPNL_LOSS'],
  ['stopLoss', 'STOP_LOSS'],
  ['closeoutTime', '收盘停止时间'],
  ['aggressiveFlatTime', '强制平仓时间'],
] as const

const DEFAULT_PAIR_ADVANCED: Record<string, string> = {
  beginPlace: '0.2', longPlace: '0.3', shortPlace: '0.1',
  beginRemove: '0.08', longRemove: '0.12', shortRemove: '0.04',
  hedgeThres: '1', hedgeSizeRatio: '1',
  slopTicks: '0.5', hedgeTimeoutMillis: '60000', cooldownMillis: '60000', maxSize: '16',
  bidSize: '4', askSize: '4', bidMaxSize: '32', askMaxSize: '32',
  maxQuoteLevel: '3', supportingOrders: '2', fixSize: '1',
  oppQty: '1000', maxOrders: '2', maxTradedQty: '0',
  cross: '3', pilFactor: '0', absposThres: '0',
  upnlLoss: '0', stopLoss: '0',
  closeoutTime: '14:57', aggressiveFlatTime: '14:59',
}

const EMPTY_FORM = {
  name: 'STRAT-NEW-01',
  template: 'OPTION_QUOTING',
  underlying: 'au2612',
  expiry: '202612',
  atmWindow: '2',
  strikeMin: '880',
  strikeMax: '960',
  widthTicks: '4',
  qty: '1',
  maxPosition: '20',
  maxOpenOrders: '20',
  inventorySkew: '0.2',
  deltaLimit: '150',
  vegaLimit: '3000',
  maxLoss: '20000',
  mode: 'SHADOW',
  indicators: ['iv_atm_au', 'iv_rank_au', 'rr25_au'],
  leg1: 'ag2612',
  leg2: 'ag2706',
  pairEntry: '5',
  pairExit: '2',
  pairRemove: '3',
  pairAvgAway: '100',
  pairAlpha: '0.0000240672',
  pairTick: '1',
  pairRatio: '1',
  pairAdvanced: { ...DEFAULT_PAIR_ADVANCED },
}

export default function Strategies() {
  const [strategies, setStrategies] = useState<StrategyRow[]>([])
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [open, setOpen] = useState(false)
  const [step, setStep] = useState(0)
  const [form, setForm] = useState({ ...EMPTY_FORM })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [statusTarget, setStatusTarget] = useState<{ row: StrategyRow; status: string } | null>(null)
  const [statusBusy, setStatusBusy] = useState(false)
  const [deployments, setDeployments] = useState<DeploymentRow[]>([])
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const { signals } = useMarketData()
  const { canTrade } = useRole()
  const { venues } = useVenues()
  const [deployOrs, setDeployOrs] = useState('')
  const [pairTarget, setPairTarget] = useState<string | null>(null)
  const [commonTarget, setCommonTarget] = useState<string | null>(null)
  const steps = form.template === 'FUTURES_PAIR'
    ? ['模板', '两腿与价差', '通用参数', '部署']
    : STEPS

  const reload = useCallback(async () => {
    try {
      const result = await apiGetOrCache<ApiStrategy[]>('/api/v1/strategies', 'strategies')
      const rows = result.data
      setStrategies(rows.map((row) => {
        let target = row.target ?? '-'
        if (target === '-') {
          try {
            const parsed = JSON.parse(row.config_json) as { underlying?: string }
            target = parsed.underlying ?? '-'
          } catch {
            target = '-'
          }
        }
        const deploymentStatus = row.deployment_status ?? 'UNDEPLOYED'
        return {
          id: row.id,
          type: row.strategy_type,
          target,
          version: row.version,
          status: row.status,
          deploymentStatus,
          deploymentId: row.deployment_id,
          mode: deploymentStatus,
        }
      }))
      setSource(result.source)
      setLoading(false)
    } catch {
      setStrategies(mockStrategies)
      setSource('MOCK')
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    const active = venues.find((item) => item.enabled)
    if (!deployOrs && active) setDeployOrs(active.id)
  }, [venues, deployOrs])

  useEffect(() => {
    void reload()
    void apiGet<DeploymentRow[]>('/api/v1/strategy-deployments').then(setDeployments).catch(() => setDeployments([]))
    void apiGetOrCache<InstrumentOption[]>('/api/v1/instruments', 'instruments')
      .then((result) => setInstruments(result.data))
      .catch(() => setInstruments([]))
  }, [reload])

  const openWizard = () => {
    setForm({
      ...EMPTY_FORM,
      name: `STRAT-NEW-${strategies.length + 1}`,
    })
    setStep(0)
    setError('')
    setOpen(true)
  }

  const config = {
    template: form.template,
    underlying: form.underlying,
    expiry: Number(form.expiry),
    chain: {
      atmWindow: Number(form.atmWindow),
      strikeMin: Number(form.strikeMin),
      strikeMax: Number(form.strikeMax),
    },
    quoting: {
      widthTicks: Number(form.widthTicks),
      orderQty: Number(form.qty),
      maxPosition: Number(form.maxPosition),
      maxOpenOrders: Number(form.maxOpenOrders),
      inventorySkewTicks: Number(form.inventorySkew),
    },
    risk: {
      deltaLimit: Number(form.deltaLimit),
      vegaLimit: Number(form.vegaLimit),
      maxLoss: Number(form.maxLoss),
    },
    ...(form.template === 'FUTURES_PAIR' ? {
      leg1: form.leg1,
      leg2: form.leg2,
      entrySpread: Number(form.pairEntry),
      exitSpread: Number(form.pairExit),
      removeSpread: Number(form.pairRemove),
      avgSpreadAway: Number(form.pairAvgAway),
      alpha: Number(form.pairAlpha),
      tickSize: Number(form.pairTick),
    } : {}),
    indicators: form.indicators,
    mode: form.mode,
  }

  const createStrategy = async () => {
    setError('')
    if (!form.name.trim()) {
      setError('策略 ID 必填')
      return
    }
    try {
      const strategyType = form.template === 'FUTURES_PAIR' ? 'futures_pair'
        : form.template.toLowerCase()
      await apiPost('/api/v1/strategies', {
        name: form.name,
        strategyType,
        status: 'DRAFT',
        version: 'v0.1.0',
        configJson: JSON.stringify(config),
      })
      if (form.template === 'FUTURES_PAIR') {
        // PAIR-private only.
        const pairAdvanced: Record<string, number> = {}
        for (const [key] of PAIR_ADVANCED_FIELDS) {
          pairAdvanced[key] = Number(form.pairAdvanced[key]) || 0
        }
        await apiPut(`/api/v1/strategies/${encodeURIComponent(form.name)}/pair-config`, {
          leg1: form.leg1,
          leg2: form.leg2,
          priceRatio: Number(form.pairRatio) || 1,
          tickSize: Number(form.pairTick),
          alpha: Number(form.pairAlpha),
          avgSpreadAway: Number(form.pairAvgAway),
          entrySpread: Number(form.pairEntry),
          exitSpread: Number(form.pairExit),
          removeSpread: Number(form.pairRemove),
          maxPairPosition: Number(form.maxPosition),
          hedgeTimeoutMillis: Number(form.pairAdvanced.hedgeTimeoutMillis) || 60000,
          cooldownMillis: Number(form.pairAdvanced.cooldownMillis) || 60000,
          advanced: pairAdvanced,
        })
        // Common execution/risk only.
        await apiPut(`/api/v1/strategies/${encodeURIComponent(form.name)}/common-config`, {
          size: Number(form.qty) || 1,
          maxSize: Number(form.pairAdvanced.maxSize) || 16,
          bidSize: Number(form.pairAdvanced.bidSize) || 4,
          askSize: Number(form.pairAdvanced.askSize) || 4,
          bidMaxSize: Number(form.pairAdvanced.bidMaxSize) || 32,
          askMaxSize: Number(form.pairAdvanced.askMaxSize) || 32,
          maxQuoteLevel: Number(form.pairAdvanced.maxQuoteLevel) || 3,
          supportingOrders: Number(form.pairAdvanced.supportingOrders) || 2,
          maxOrders: Number(form.pairAdvanced.maxOrders) || 2,
          maxTradedQty: Number(form.pairAdvanced.maxTradedQty) || 0,
          crossValue: Number(form.pairAdvanced.cross) || 3,
          slopTicks: Number(form.pairAdvanced.slopTicks) || 0.5,
          maxOpenOrders: Number(form.maxOpenOrders) || 2,
          maxLoss: Number(form.maxLoss) || 0,
          upnlLoss: Number(form.pairAdvanced.upnlLoss) || 0,
          stopLoss: Number(form.pairAdvanced.stopLoss) || 0,
          closeoutTime: form.pairAdvanced.closeoutTime || '14:57',
          aggressiveFlatTime: form.pairAdvanced.aggressiveFlatTime || '14:59',
          advanced: {
            fixSize: Number(form.pairAdvanced.fixSize) || 1,
            oppQty: Number(form.pairAdvanced.oppQty) || 1000,
            pilFactor: Number(form.pairAdvanced.pilFactor) || 0,
            absposThres: Number(form.pairAdvanced.absposThres) || 0,
          },
        })
      }
      let deployWarning = ''
      if (form.mode !== 'DRAFT') {
        try {
          const target = venues.find((item) => item.id === deployOrs) ?? venues.find((item) => item.enabled)
          if (!target) throw new Error('没有可用的 ACTIVE ORS')
          if (target.agentId) {
            await apiPost(`/api/v1/agents/${target.agentId}/strategies`, {
              strategyId: form.name,
              version: 'v0.1.0',
              orsId: target.id,
            })
          }
          await apiPost('/api/v1/strategy-deployments', {
            strategyId: form.name,
            version: 'v0.1.0',
            mode: form.mode,
            orsId: target.id,
          })
        } catch (deployError) {
          deployWarning = deployError instanceof Error
            ? `；策略已创建，但部署失败：${deployError.message}`
            : '；策略已创建，但部署失败'
        }
      }
      setOpen(false)
      setNotice(`已创建 ${form.name}（${form.mode}）${deployWarning}`)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '创建失败')
    }
  }

  const changeStatus = async () => {
    if (!statusTarget) return
    if (!statusTarget.row.deploymentId) {
      setError('策略尚未部署到 Agent，请先部署')
      return
    }
    setStatusBusy(true)
    setError('')
    try {
      const action = statusTarget.status === 'ACTIVE' ? 'activate' : 'deactivate'
      await apiPost(`/api/v1/strategy-deployments/${statusTarget.row.deploymentId}/${action}`, {})
      setNotice(`已${action === 'activate' ? '激活' : '停止'} ${statusTarget.row.id}`)
      setStatusTarget(null)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '更新策略部署状态失败')
    } finally {
      setStatusBusy(false)
    }
  }

  const deploy = async (row: StrategyRow) => {
    setError('')
    try {
      const target = venues.find((item) => item.id === deployOrs) ?? venues.find((item) => item.enabled)
      if (!target) throw new Error('没有可用的 ACTIVE ORS')
      if (target.agentId) {
        await apiPost(`/api/v1/agents/${target.agentId}/strategies`, {
          strategyId: row.id,
          version: row.version,
          orsId: target.id,
        })
      }
      await apiPost('/api/v1/strategy-deployments', {
        strategyId: row.id,
        version: row.version,
        mode: 'SHADOW',
        orsId: target.id,
      })
      setNotice(`已部署：${row.id} → ${target.name}（INACTIVE）`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '部署失败')
    }
  }

  if (loading) return <PageSkeleton cards={4} />

  const toggleIndicator = (id: string) => {
    setForm((current) => ({
      ...current,
      indicators: current.indicators.includes(id)
        ? current.indicators.filter((item) => item !== id)
        : [...current.indicators, id],
    }))
  }

  return (
    <Stack spacing={2} data-testid="strategies-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">策略配置</Typography>
          <Typography variant="caption" color="text.secondary">
            模板 → 标的/期权链 → 报价 → 风险 → 部署；JSON 只作为只读导出
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <TextField size="small" select label="部署目标 ORS" value={deployOrs}
            onChange={(e) => setDeployOrs(e.target.value)} sx={{ minWidth: 220 }}>
            {venues.filter((item) => item.enabled).map((item) => (
              <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>
            ))}
          </TextField>
          <Button variant="contained" size="small" data-testid="create-strategy" onClick={openWizard} disabled={!canTrade}>
            新建策略
          </Button>
        </Stack>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label={`全部 ${strategies.length}`} color="primary" />
            <Chip size="small" variant="outlined" label={`ACTIVE ${strategies.filter((s) => s.deploymentStatus === 'ACTIVE').length}`} />
            <Chip size="small" variant="outlined" label={`INACTIVE ${strategies.filter((s) => s.deploymentStatus === 'INACTIVE').length}`} />
            <Chip size="small" variant="outlined" label={`UNDEPLOYED ${strategies.filter((s) => s.deploymentStatus === 'UNDEPLOYED').length}`} />
            <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'default'} label={source} />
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
                <TableCell>实时信号</TableCell>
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
                    <Chip size="small" color={s.deploymentStatus === 'ACTIVE' ? 'success' : s.deploymentStatus === 'INACTIVE' ? 'warning' : s.deploymentStatus === 'FAILED' ? 'error' : 'default'} label={s.deploymentStatus} />
                  </TableCell>
                  <TableCell>
                    <Chip
                      size="small"
                      variant="outlined"
                      color={signals[s.id] ? 'success' : 'default'}
                      label={signals[s.id]?.signal ?? '—'}
                    />
                  </TableCell>
                  <TableCell>{s.mode}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" component={Link} to={`/strategy-view?strategy=${s.id}`}>
                      详情
                    </Button>
                    {s.type === 'futures_pair' && (
                      <Button size="small" onClick={() => setPairTarget(s.id)}>PAIR参数</Button>
                    )}
                    <Button size="small" onClick={() => setCommonTarget(s.id)}>通用参数</Button>
                    <Button size="small" onClick={() => void deploy(s)} disabled={!canTrade}>部署</Button>
                    {s.deploymentStatus === 'ACTIVE' ? (
                      <Button size="small" color="error"
                        onClick={() => setStatusTarget({ row: s, status: 'INACTIVE' })} disabled={!canTrade}>
                        停止自动交易
                      </Button>
                    ) : s.deploymentStatus === 'INACTIVE' || s.deploymentStatus === 'FAILED' ? (
                      <Button size="small" color="success"
                        onClick={() => setStatusTarget({ row: s, status: 'ACTIVE' })} disabled={!canTrade}>
                        激活
                      </Button>
                    ) : null}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>最近部署</Typography>
          <Stack spacing={1.2}>
            {deployments.length === 0 && (
              <Typography variant="body2" color="text.secondary">暂无部署记录</Typography>
            )}
            {deployments.slice(0, 5).map((deployment) => (
              <Stack key={deployment.deployment_id} direction="row" justifyContent="space-between">
                <Typography variant="body2">
                  {deployment.strategy_id} · {deployment.strategy_version} · {deployment.target_ors_id ?? '—'}
                </Typography>
                <Chip size="small"
                  color={deployment.status === 'ACTIVE' ? 'success'
                    : deployment.status === 'FAILED' ? 'error' : 'warning'}
                  label={deployment.status} />
              </Stack>
            ))}
          </Stack>
        </CardContent>
      </Card>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="md">
        <DialogTitle>新建策略 · 4 步向导</DialogTitle>
        <DialogContent>
          <Stepper activeStep={step} sx={{ my: 2 }}>
            {steps.map((label) => <Step key={label}><StepLabel>{label}</StepLabel></Step>)}
          </Stepper>

          {step === 0 && (
            <Stack spacing={2}>
              <TextField size="small" label="策略 ID" value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })} />
              <Stack spacing={1}>
                {TEMPLATES.map(([value, label, detail]) => (
                  <Card key={value} variant="outlined"
                    onClick={() => setForm({ ...form, template: value })}
                    sx={{ cursor: 'pointer', borderColor: form.template === value ? 'primary.main' : 'divider' }}>
                    <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                      <Stack direction="row" justifyContent="space-between" alignItems="center">
                        <Box>
                          <Typography variant="body2" sx={{ fontWeight: 600 }}>{label}</Typography>
                          <Typography variant="caption" color="text.secondary">{detail}</Typography>
                        </Box>
                        {form.template === value && <Chip size="small" color="primary" label="已选" />}
                      </Stack>
                    </CardContent>
                  </Card>
                ))}
              </Stack>
            </Stack>
          )}

          {step === 1 && form.template === 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Stack direction="row" spacing={2}>
                <TextField size="small" select fullWidth label="腿1 合约" value={form.leg1}
                  onChange={(e) => setForm({ ...form, leg1: e.target.value })}>
                  {instruments.filter((instrument) => instrument.active).map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>{instrument.id}</MenuItem>
                  ))}
                </TextField>
                <TextField size="small" select fullWidth label="腿2 合约" value={form.leg2}
                  onChange={(e) => setForm({ ...form, leg2: e.target.value })}>
                  {instruments.filter((instrument) => instrument.active).map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>{instrument.id}</MenuItem>
                  ))}
                </TextField>
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="入场价差" value={form.pairEntry}
                  onChange={(e) => setForm({ ...form, pairEntry: e.target.value })} />
                <TextField size="small" fullWidth label="出场价差" value={form.pairExit}
                  onChange={(e) => setForm({ ...form, pairExit: e.target.value })} />
                <TextField size="small" fullWidth label="撤单价差" value={form.pairRemove}
                  onChange={(e) => setForm({ ...form, pairRemove: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="AVG_SPREAD_AWAY" value={form.pairAvgAway}
                  onChange={(e) => setForm({ ...form, pairAvgAway: e.target.value })} />
                <TextField size="small" fullWidth label="alpha" value={form.pairAlpha}
                  onChange={(e) => setForm({ ...form, pairAlpha: e.target.value })} />
                <TextField size="small" fullWidth label="tick size" value={form.pairTick}
                  onChange={(e) => setForm({ ...form, pairTick: e.target.value })} />
                <TextField size="small" fullWidth label="价格比例" value={form.pairRatio}
                  onChange={(e) => setForm({ ...form, pairRatio: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="最大价差持仓" value={form.maxPosition}
                  onChange={(e) => setForm({ ...form, maxPosition: e.target.value })} />
                <TextField size="small" fullWidth label="对冲超时 ms" value={form.pairAdvanced.hedgeTimeoutMillis ?? ''}
                  onChange={(event) => setForm({
                    ...form,
                    pairAdvanced: { ...form.pairAdvanced, hedgeTimeoutMillis: event.target.value },
                  })} />
                <TextField size="small" fullWidth label="冷却 ms" value={form.pairAdvanced.cooldownMillis ?? ''}
                  onChange={(event) => setForm({
                    ...form,
                    pairAdvanced: { ...form.pairAdvanced, cooldownMillis: event.target.value },
                  })} />
              </Stack>
              <Alert severity="info">
                这里只保存 PAIR 私有参数到 strategy_pair_configs。
                通用执行/风控参数在下一步，保存到 strategy_common_configs。
              </Alert>
              <Typography variant="subtitle2">PAIR 私有高级参数</Typography>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.2 }}>
                {PAIR_ADVANCED_FIELDS.map(([key, label]) => (
                  <TextField key={key} size="small" label={label}
                    value={form.pairAdvanced[key] ?? ''}
                    onChange={(event) => setForm({
                      ...form,
                      pairAdvanced: { ...form.pairAdvanced, [key]: event.target.value },
                    })} />
                ))}
              </Box>
            </Stack>
          )}

          {step === 1 && form.template !== 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Stack direction="row" spacing={2}>
                <TextField size="small" select fullWidth label="品种" value={form.underlying}
                  onChange={(e) => setForm({ ...form, underlying: e.target.value })}>
                  {instruments.filter((instrument) => instrument.active).map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>
                      {instrument.id} · {instrument.instrument_type}
                    </MenuItem>
                  ))}
                  {!instruments.some((instrument) => instrument.active && instrument.id === form.underlying) && (
                    <MenuItem value={form.underlying}>{form.underlying}</MenuItem>
                  )}
                </TextField>
                <TextField size="small" fullWidth label="到期 yyyymm" value={form.expiry}
                  onChange={(e) => setForm({ ...form, expiry: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="ATM 档数" value={form.atmWindow}
                  onChange={(e) => setForm({ ...form, atmWindow: e.target.value })} />
                <TextField size="small" fullWidth label="最小行权价" value={form.strikeMin}
                  onChange={(e) => setForm({ ...form, strikeMin: e.target.value })} />
                <TextField size="small" fullWidth label="最大行权价" value={form.strikeMax}
                  onChange={(e) => setForm({ ...form, strikeMax: e.target.value })} />
              </Stack>
              <Alert severity="info">
                默认只显示有双边报价的档位；ATM 以标的价为中心，行权价范围用于限制报价和风险。
              </Alert>
            </Stack>
          )}

          {step === 2 && form.template === 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Alert severity="info">
                以下参数保存到 strategy_common_configs，适用于所有策略，不属于 PAIR 私有配置。
              </Alert>
              <Typography variant="subtitle2">通用执行参数</Typography>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.2 }}>
                <TextField size="small" label="SIZE 下单数量" value={form.qty}
                  onChange={(e) => setForm({ ...form, qty: e.target.value })} />
                {COMMON_WIZARD_FIELDS
                  .filter(([key]) => !['upnlLoss', 'stopLoss', 'closeoutTime', 'aggressiveFlatTime'].includes(key))
                  .map(([key, label]) => (
                    <TextField key={key} size="small" label={label}
                      value={form.pairAdvanced[key] ?? ''}
                      onChange={(event) => setForm({
                        ...form,
                        pairAdvanced: { ...form.pairAdvanced, [key]: event.target.value },
                      })} />
                  ))}
              </Box>
              <Typography variant="subtitle2">通用风控参数</Typography>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.2 }}>
                <TextField size="small" label="最大挂单" value={form.maxOpenOrders}
                  onChange={(e) => setForm({ ...form, maxOpenOrders: e.target.value })} />
                <TextField size="small" label="MAX_LOSS" value={form.maxLoss}
                  onChange={(e) => setForm({ ...form, maxLoss: e.target.value })} />
                {['upnlLoss', 'stopLoss', 'closeoutTime', 'aggressiveFlatTime'].map((key) => {
                  const label = COMMON_WIZARD_FIELDS.find(([field]) => field === key)?.[1] ?? key
                  return (
                    <TextField key={key} size="small" label={label}
                      value={form.pairAdvanced[key] ?? ''}
                      onChange={(event) => setForm({
                        ...form,
                        pairAdvanced: { ...form.pairAdvanced, [key]: event.target.value },
                      })} />
                  )
                })}
              </Box>
            </Stack>
          )}

          {step === 2 && form.template !== 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="报价宽度 tick" value={form.widthTicks}
                  onChange={(e) => setForm({ ...form, widthTicks: e.target.value })} />
                <TextField size="small" fullWidth label="单笔数量" value={form.qty}
                  onChange={(e) => setForm({ ...form, qty: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="最大持仓" value={form.maxPosition}
                  onChange={(e) => setForm({ ...form, maxPosition: e.target.value })} />
                <TextField size="small" fullWidth label="最大挂单数" value={form.maxOpenOrders}
                  onChange={(e) => setForm({ ...form, maxOpenOrders: e.target.value })} />
                <TextField size="small" fullWidth label="库存偏置 tick/手" value={form.inventorySkew}
                  onChange={(e) => setForm({ ...form, inventorySkew: e.target.value })} />
              </Stack>
              <Typography variant="subtitle2">引用指标</Typography>
              <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                {[
                  ['iv_atm_au', '平值 IV'],
                  ['iv_rank_au', 'IV Rank'],
                  ['rr25_au', '25Δ RR'],
                  ['spread_au', '盘口价差'],
                  ['delta_pf', '组合 Delta'],
                  ['vega_pf', '组合 Vega'],
                ].map(([id, label]) => (
                  <Chip
                    key={id}
                    label={label}
                    color={form.indicators.includes(id) ? 'primary' : 'default'}
                    variant={form.indicators.includes(id) ? 'filled' : 'outlined'}
                    onClick={() => toggleIndicator(id)}
                  />
                ))}
              </Stack>
            </Stack>
          )}

          {step === 3 && form.template === 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Typography variant="subtitle2">部署</Typography>
              <TextField size="small" select label="部署模式" value={form.mode}
                onChange={(e) => setForm({ ...form, mode: e.target.value })}>
                <MenuItem value="DRAFT">仅保存草稿</MenuItem>
                <MenuItem value="SHADOW">SHADOW（只算不发）</MenuItem>
                <MenuItem value="CANARY">CANARY（小限额）</MenuItem>
                <MenuItem value="ACTIVE">ACTIVE（需 ADMIN 审批）</MenuItem>
              </TextField>
              <Alert severity="warning">
                PAIR 参数在上一步；这里只选择是否立即部署和激活。
              </Alert>
            </Stack>
          )}

          {step === 3 && form.template !== 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="Delta 限额" value={form.deltaLimit}
                  onChange={(e) => setForm({ ...form, deltaLimit: e.target.value })} />
                <TextField size="small" fullWidth label="Vega 限额" value={form.vegaLimit}
                  onChange={(e) => setForm({ ...form, vegaLimit: e.target.value })} />
                <TextField size="small" fullWidth label="最大亏损" value={form.maxLoss}
                  onChange={(e) => setForm({ ...form, maxLoss: e.target.value })} />
              </Stack>
              <TextField size="small" select label="部署模式" value={form.mode}
                onChange={(e) => setForm({ ...form, mode: e.target.value })}>
                <MenuItem value="DRAFT">仅保存草稿</MenuItem>
                <MenuItem value="SHADOW">SHADOW（只算不发）</MenuItem>
                <MenuItem value="CANARY">CANARY（小限额）</MenuItem>
                <MenuItem value="ACTIVE">ACTIVE（需 ADMIN 审批）</MenuItem>
              </TextField>
              <Alert severity="warning">
                部署前会做冲突检查（同账户/同合约/同方向）和限额叠加检查；ACTIVE 需要二次确认。
              </Alert>
              <Typography variant="caption" color="text.secondary">配置预览（只读）</Typography>
              <Box component="pre" sx={{
                m: 0, p: 1.5, maxHeight: 180, overflow: 'auto', borderRadius: 1,
                bgcolor: 'action.hover', fontSize: 11,
              }}>
                {JSON.stringify(config, null, 2)}
              </Box>
            </Stack>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>取消</Button>
          <Button disabled={step === 0} onClick={() => setStep((v) => Math.max(0, v - 1))}>上一步</Button>
          {step < 3 ? (
            <Button variant="contained" onClick={() => setStep((v) => Math.min(3, v + 1))}>下一步</Button>
          ) : (
            <Button variant="contained" onClick={() => void createStrategy()}>创建并部署</Button>
          )}
        </DialogActions>
      </Dialog>

      <Dialog open={statusTarget !== null} onClose={() => !statusBusy && setStatusTarget(null)} fullWidth maxWidth="xs">
        <DialogTitle>
          {statusTarget?.status === 'ACTIVE' ? '激活策略' : '停止自动交易'}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mt: 1 }}>
            {statusTarget?.status === 'ACTIVE'
              ? `激活 ${statusTarget?.row.id} 后策略可能开始产生订单。请确认部署、限额和账户都正确。`
              : `停止 ${statusTarget?.row.id} 后策略不再产生新订单；已有订单不会自动撤销，需要单独处理。`}
          </Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setStatusTarget(null)} disabled={statusBusy}>取消</Button>
          <Button
            variant="contained"
            color={statusTarget?.status === 'ACTIVE' ? 'success' : 'error'}
            onClick={() => void changeStatus()}
            disabled={statusBusy}
          >
            {statusTarget?.status === 'ACTIVE' ? '确认激活' : '确认停止自动交易'}
          </Button>
        </DialogActions>
      </Dialog>

      {pairTarget && (
        <PairConfigDialog
          strategyId={pairTarget}
          open={pairTarget !== null}
          onClose={() => setPairTarget(null)}
          onSaved={() => void reload()}
        />
      )}

      {commonTarget && (
        <CommonConfigDialog
          strategyId={commonTarget}
          open={commonTarget !== null}
          onClose={() => setCommonTarget(null)}
          onSaved={() => void reload()}
        />
      )}
    </Stack>
  )
}
