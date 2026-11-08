import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { apiGet, apiGetOrCache, apiPost, apiPut } from '../api/client'
import { useMarketData } from '../hooks/useMarketData'
import { useRole } from '../hooks/useRole'
import { useVenues } from '../hooks/useVenues'
import PageSkeleton from '../components/PageSkeleton'
import PairConfigDialog from '../components/PairConfigDialog'
import CommonConfigFields, {
  commonConfigToValues,
  commonValuesToPayload,
  type CommonConfigData,
} from '../components/CommonConfigFields'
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
  FormControlLabel,
  MenuItem,
  Stack,
  Step,
  StepLabel,
  Stepper,
  Switch,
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
  pnl?: number
  positionQty?: number
  openOrders?: number
  newAlerts?: number
  runtimeStatus?: string
  lastHeartbeat?: string | null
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
  pnl?: number
  position_qty?: number
  open_orders?: number
  new_alerts?: number
  runtime_status?: string
  last_heartbeat?: string | null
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

const TEMPLATES = [
  ['OPTION_QUOTING', '期权做市', '双边报价 + 库存偏置 + 期权链过滤'],
  ['SIMPLE_HEDGING', 'Delta 对冲', '组合 Delta 越限后期货对冲'],
  ['FUTURES_PAIR', '期货价差', '跨月/跨品种价差'],
  ['CUSTOM', '自定义', '后续接入指标条件组合'],
]

const STEPS = ['模板', '标的与期权链', '报价参数与风险', '策略覆盖', '部署']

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

const DEFAULT_PAIR_ADVANCED: Record<string, string> = {
  beginPlace: '0.2', longPlace: '0.3', shortPlace: '0.1',
  beginRemove: '0.08', longRemove: '0.12', shortRemove: '0.04',
  hedgeThres: '1', hedgeSizeRatio: '1',
  hedgeTimeoutMillis: '60000', cooldownMillis: '60000',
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
  const [statusFilter, setStatusFilter] = useState('ALL')
  const [strategySearch, setStrategySearch] = useState('')
  const [createBusy, setCreateBusy] = useState(false)
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'API' | 'OFFLINE' | 'ERROR'>('API')
  const [open, setOpen] = useState(false)
  const [step, setStep] = useState(0)
  const [form, setForm] = useState({ ...EMPTY_FORM })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [statusTarget, setStatusTarget] = useState<{ row: StrategyRow; status: string } | null>(null)
  const [statusBusy, setStatusBusy] = useState(false)
  const [operationBusy, setOperationBusy] = useState(false)
  const [deployments, setDeployments] = useState<DeploymentRow[]>([])
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const { signals } = useMarketData()
  const { canTrade } = useRole()
  const { venues } = useVenues()
  const readOnly = source === 'ERROR' || source === 'OFFLINE'
  const [deployOrs, setDeployOrs] = useState('')
  const [pairTarget, setPairTarget] = useState<string | null>(null)
  const [historyTarget, setHistoryTarget] = useState<StrategyRow | null>(null)
  const [historyRows, setHistoryRows] = useState<Array<Record<string, unknown>>>([])
  const [overrideEnabled, setOverrideEnabled] = useState(false)
  const [overrideValues, setOverrideValues] = useState<Record<string, string>>({})
  const [globalCommon, setGlobalCommon] = useState<Record<string, string>>({})
  useEffect(() => {
    if (!open) return
    const guard = (event: BeforeUnloadEvent) => {
      event.preventDefault()
      event.returnValue = '策略配置未保存'
    }
    window.addEventListener('beforeunload', guard)
  return () => window.removeEventListener('beforeunload', guard)
  }, [open])

  const visibleStrategies = strategies.filter((row) =>
    (statusFilter === 'ALL' || row.deploymentStatus === statusFilter)
    && (!strategySearch || row.id.includes(strategySearch) || row.target.includes(strategySearch)))

  const stepError = (() => {
    if (step === 0 && !form.name.trim()) return '策略 ID 必填'
    if (step === 1 && form.template === 'FUTURES_PAIR') {
      if (!form.leg1.trim() || !form.leg2.trim()) return '两腿合约必填'
      if (form.leg1 === form.leg2) return '两腿合约不能相同'
      if (!(Number(form.pairEntry) > 0) || !(Number(form.pairExit) > 0)) return '价差参数必须大于 0'
    }
    if (step === 1 && form.template !== 'FUTURES_PAIR') {
      if (!form.underlying.trim() || !form.expiry.trim()) return '标的与到期必填'
      if (!(Number(form.strikeMin) > 0) || !(Number(form.strikeMax) > 0)) return '行权价范围必须大于 0'
      if (Number(form.strikeMin) >= Number(form.strikeMax)) return '最小行权价必须小于最大行权价'
    }
    if (step === 2 && form.template !== 'FUTURES_PAIR' && !(Number(form.qty) > 0)) return '报单数量必须大于 0'
    if (step === 2 && form.template !== 'FUTURES_PAIR' && !(Number(form.maxPosition) > 0)) return '最大持仓必须大于 0'
    return ''
  })()
  const stepValid = stepError === ''
  const steps = form.template === 'FUTURES_PAIR'
    ? ['模板', '两腿与价差', '策略覆盖', '部署']
    : STEPS
  const maxStep = steps.length - 1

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
          pnl: row.pnl ?? 0,
          positionQty: row.position_qty ?? 0,
          openOrders: row.open_orders ?? 0,
          newAlerts: row.new_alerts ?? 0,
          runtimeStatus: row.runtime_status ?? '—',
          lastHeartbeat: row.last_heartbeat ?? null,
        }
      }))
      setSource(result.source)
      setLoading(false)
    } catch {
      setStrategies([])
      setSource('ERROR')
      setError('策略列表不可用，禁止部署或修改')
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
    setOverrideEnabled(false)
    setOverrideValues({})
    setGlobalCommon({})
    setStep(0)
    setError('')
    setOpen(true)
    void apiGet<CommonConfigData>('/api/v1/common-config/defaults')
      .then((data) => {
        const values = commonConfigToValues(data)
        setGlobalCommon(values)
        setOverrideValues(values)
      })
      .catch(() => setGlobalCommon({}))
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
    if (createBusy) return
    setError('')
    if (form.mode !== 'DRAFT' && !window.confirm(
      `将创建并部署 ${form.name}（${form.mode}），可能立即启动策略。确认继续？`)) return
    if (!form.name.trim()) {
      setError('策略 ID 必填')
      return
    }
    setCreateBusy(true)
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
      }
      if (overrideEnabled) {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(form.name)}/common-config`,
          commonValuesToPayload(overrideValues))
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
    } finally {
      setCreateBusy(false)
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
    if (operationBusy) return
    if (!window.confirm(`部署 ${row.id} 到当前 Agent/ORS？部署不会自动激活，但会产生新的 deployment generation。`)) return
    setOperationBusy(true)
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
    } finally {
      setOperationBusy(false)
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

  const renderOverrideStep = () => (
    <Stack spacing={2}>
      <Alert severity="info">
        策略覆盖是可选的。关闭时继承「通用配置 → 全局默认」；打开后保存该策略自己的通用执行/风控参数。
      </Alert>
      <FormControlLabel
        control={<Switch checked={overrideEnabled}
          disabled={Object.keys(globalCommon).length === 0}
          onChange={(_, checked) => {
            setOverrideEnabled(checked)
            if (checked && Object.keys(overrideValues).length === 0) {
              setOverrideValues(globalCommon)
            }
          }} />}
        label={Object.keys(globalCommon).length === 0 ? '正在加载全局默认…' : '覆盖全局通用配置'}
      />
      {overrideEnabled ? (
        <CommonConfigFields
          values={overrideValues}
          onChange={(key, value) => setOverrideValues((current) => ({ ...current, [key]: value }))}
        />
      ) : (
        <Alert severity="info">
          当前继承全局默认：
          SIZE {globalCommon.size || '—'} ·
          MAX_SIZE {globalCommon.maxSize || '—'} ·
          SLOP_TICKS {globalCommon.slopTicks || '—'} ·
          MAX_LOSS {globalCommon.maxLoss || '—'} ·
          收盘前停止 {globalCommon.closeoutBeforeEndMinutes || '—'} 分钟
        </Alert>
      )}
    </Stack>
  )

  const openHistory = async (row: StrategyRow) => {
    if (!row.deploymentId) return
    setHistoryTarget(row)
    try {
      setHistoryRows(await apiGet<Array<Record<string, unknown>>>(
        `/api/v1/strategy-deployments/${row.deploymentId}/history`))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '历史版本加载失败')
      setHistoryRows([])
    }
  }

  const rollback = async () => {
    if (!historyTarget?.deploymentId || operationBusy) return
    setOperationBusy(true)
    try {
      await apiPost(`/api/v1/strategy-deployments/${historyTarget.deploymentId}/rollback`, {})
      setHistoryTarget(null)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '回滚失败')
    } finally {
      setOperationBusy(false)
    }
  }

  return (
    <Stack spacing={2} data-testid="strategies-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">策略中心</Typography>
          <Typography variant="caption" color="text.secondary">
            策略只配置私有参数；通用执行/风控参数在「通用配置」维护
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <TextField size="small" select label="部署目标 ORS" value={deployOrs}
            onChange={(e) => setDeployOrs(e.target.value)} sx={{ minWidth: 220 }}>
            {venues.filter((item) => item.enabled).map((item) => (
              <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>
            ))}
          </TextField>
          <Button variant="contained" size="small" data-testid="create-strategy" onClick={openWizard}
            disabled={!canTrade || readOnly}>
            新建策略
          </Button>
        </Stack>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" clickable color={statusFilter === 'ALL' ? 'primary' : 'default'}
              variant={statusFilter === 'ALL' ? 'filled' : 'outlined'}
              label={`全部 ${strategies.length}`} onClick={() => setStatusFilter('ALL')} />
            <Chip size="small" clickable color={statusFilter === 'ACTIVE' ? 'success' : 'default'}
              variant={statusFilter === 'ACTIVE' ? 'filled' : 'outlined'}
              label={`ACTIVE ${strategies.filter((s) => s.deploymentStatus === 'ACTIVE').length}`}
              onClick={() => setStatusFilter('ACTIVE')} />
            <Chip size="small" clickable color={statusFilter === 'INACTIVE' ? 'warning' : 'default'}
              variant={statusFilter === 'INACTIVE' ? 'filled' : 'outlined'}
              label={`INACTIVE ${strategies.filter((s) => s.deploymentStatus === 'INACTIVE').length}`}
              onClick={() => setStatusFilter('INACTIVE')} />
            <Chip size="small" clickable color={statusFilter === 'UNDEPLOYED' ? 'default' : 'default'}
              variant={statusFilter === 'UNDEPLOYED' ? 'filled' : 'outlined'}
              label={`UNDEPLOYED ${strategies.filter((s) => s.deploymentStatus === 'UNDEPLOYED').length}`}
              onClick={() => setStatusFilter('UNDEPLOYED')} />
            <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'error'} label={source} />
            <Box sx={{ flex: 1 }} />
            <TextField size="small" label="搜索策略/标的" value={strategySearch}
              onChange={(event) => setStrategySearch(event.target.value)} sx={{ minWidth: 190 }} />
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
                <TableCell align="right">PnL</TableCell>
                <TableCell align="right">持仓</TableCell>
                <TableCell align="right">挂单</TableCell>
                <TableCell>运行/告警</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visibleStrategies.map((s) => (
                <TableRow key={s.id} hover>
                  <TableCell>{s.id}</TableCell>
                  <TableCell>{s.type}</TableCell>
                  <TableCell>{s.target}</TableCell>
                  <TableCell>{s.version}</TableCell>
                  <TableCell>
                    <Stack direction="row" spacing={0.5}>
                      <Chip size="small" color={s.deploymentStatus === 'ACTIVE' ? 'success' : s.deploymentStatus === 'INACTIVE' ? 'warning' : s.deploymentStatus === 'FAILED' ? 'error' : 'default'} label={s.deploymentStatus} />
                      <Chip size="small" variant="outlined" label={s.status} />
                    </Stack>
                  </TableCell>
                  <TableCell>
                    <Chip
                      size="small"
                      variant="outlined"
                      color={signals[s.id] ? 'success' : 'default'}
                      label={signals[s.id]?.signal ?? '—'}
                    />
                  </TableCell>
                  <TableCell align="right" sx={{ color: Number(s.pnl ?? 0) >= 0 ? 'success.main' : 'error.main' }}>
                    {Number(s.pnl ?? 0) >= 0 ? '+' : ''}{Number(s.pnl ?? 0).toFixed(2)}
                  </TableCell>
                  <TableCell align="right">{s.positionQty ?? 0}</TableCell>
                  <TableCell align="right">{s.openOrders ?? 0}</TableCell>
                  <TableCell>
                    <Stack direction="row" spacing={0.5}>
                      <Chip size="small" variant="outlined" label={s.runtimeStatus ?? '—'} />
                      {(s.newAlerts ?? 0) > 0 && <Chip size="small" color="warning" label={`${s.newAlerts} 告警`} />}
                    </Stack>
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" component={Link} to={`/strategy-view?strategy=${s.id}`}>
                      详情
                    </Button>
                    {s.deploymentId && (
                      <Button size="small" onClick={() => void openHistory(s)}>历史</Button>
                    )}
                    {s.type === 'futures_pair' && (
                      <Button size="small" onClick={() => setPairTarget(s.id)} disabled={readOnly}>PAIR参数</Button>
                    )}
                    {s.deploymentStatus !== 'ACTIVE' && (
                      <Button size="small" onClick={() => void deploy(s)} disabled={!canTrade || readOnly}>
                        {s.deploymentStatus === 'INACTIVE' || s.deploymentStatus === 'FAILED' ? '重新部署' : '部署'}
                      </Button>
                    )}
                    {s.deploymentStatus === 'ACTIVE' ? (
                      <Button size="small" color="error"
                        onClick={() => setStatusTarget({ row: s, status: 'INACTIVE' })} disabled={!canTrade || readOnly || operationBusy}>
                        停止报价
                      </Button>
                    ) : s.deploymentStatus === 'INACTIVE' || s.deploymentStatus === 'FAILED' ? (
                      <Button size="small" color="success"
                        onClick={() => setStatusTarget({ row: s, status: 'ACTIVE' })} disabled={!canTrade || readOnly || operationBusy}>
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

      <Dialog open={open} onClose={() => {
        if (window.confirm('关闭将丢失当前未保存的策略配置，确认关闭？')) setOpen(false)
      }} fullWidth maxWidth="md">
        <DialogTitle>新建策略 · {steps.length} 步向导</DialogTitle>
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
              <Alert severity="info">
                这里只保存 PAIR 私有参数到 strategy_pair_configs。
                通用执行/风控的全局默认在「通用配置」维护；本策略需要不同值时可在下一步创建覆盖。
              </Alert>
              <Box sx={{
                display: 'grid',
                gridTemplateColumns: 'repeat(3, minmax(0, 1fr))',
                gap: 1.5,
              }}>
                <TextField size="small" select label="腿1 合约" value={form.leg1}
                  onChange={(e) => setForm({ ...form, leg1: e.target.value })}>
                  {instruments.filter((instrument) => instrument.active).map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>{instrument.id}</MenuItem>
                  ))}
                </TextField>
                <TextField size="small" select label="腿2 合约" value={form.leg2}
                  onChange={(e) => setForm({ ...form, leg2: e.target.value })}>
                  {instruments.filter((instrument) => instrument.active).map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>{instrument.id}</MenuItem>
                  ))}
                </TextField>
                <TextField size="small" label="价格比例" value={form.pairRatio}
                  onChange={(e) => setForm({ ...form, pairRatio: e.target.value })} />

                <TextField size="small" label="入场价差" value={form.pairEntry}
                  onChange={(e) => setForm({ ...form, pairEntry: e.target.value })} />
                <TextField size="small" label="出场价差" value={form.pairExit}
                  onChange={(e) => setForm({ ...form, pairExit: e.target.value })} />
                <TextField size="small" label="撤单价差" value={form.pairRemove}
                  onChange={(e) => setForm({ ...form, pairRemove: e.target.value })} />

                <TextField size="small" label="AVG_SPREAD_AWAY" value={form.pairAvgAway}
                  onChange={(e) => setForm({ ...form, pairAvgAway: e.target.value })} />
                <TextField size="small" label="alpha" value={form.pairAlpha}
                  onChange={(e) => setForm({ ...form, pairAlpha: e.target.value })} />
                <TextField size="small" label="tick size" value={form.pairTick}
                  onChange={(e) => setForm({ ...form, pairTick: e.target.value })} />

                <TextField size="small" label="最大价差持仓" value={form.maxPosition}
                  onChange={(e) => setForm({ ...form, maxPosition: e.target.value })} />
                <TextField size="small" label="对冲超时 ms" value={form.pairAdvanced.hedgeTimeoutMillis ?? ''}
                  onChange={(event) => setForm({
                    ...form,
                    pairAdvanced: { ...form.pairAdvanced, hedgeTimeoutMillis: event.target.value },
                  })} />
                <TextField size="small" label="冷却 ms" value={form.pairAdvanced.cooldownMillis ?? ''}
                  onChange={(event) => setForm({
                    ...form,
                    pairAdvanced: { ...form.pairAdvanced, cooldownMillis: event.target.value },
                  })} />

                <Typography variant="subtitle2" sx={{ gridColumn: '1 / -1' }}>
                  PAIR 私有高级参数
                </Typography>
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
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 1.5 }}>
                <TextField size="small" select label="品种" value={form.underlying}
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
                <TextField size="small" label="到期 yyyymm" value={form.expiry}
                  onChange={(e) => setForm({ ...form, expiry: e.target.value })} />
                <TextField size="small" label="ATM 档数" value={form.atmWindow}
                  onChange={(e) => setForm({ ...form, atmWindow: e.target.value })} />
                <TextField size="small" label="最小行权价" value={form.strikeMin}
                  onChange={(e) => setForm({ ...form, strikeMin: e.target.value })} />
                <TextField size="small" label="最大行权价" value={form.strikeMax}
                  onChange={(e) => setForm({ ...form, strikeMax: e.target.value })} />
              </Box>
              <Alert severity="info">
                默认只显示有双边报价的档位；ATM 以标的价为中心，行权价范围用于限制报价和风险。
              </Alert>
            </Stack>
          )}

          {step === 2 && form.template !== 'FUTURES_PAIR' && (
            <Stack spacing={2}>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 1.5 }}>
                <TextField size="small" label="报价宽度 tick" value={form.widthTicks}
                  onChange={(e) => setForm({ ...form, widthTicks: e.target.value })} />
                <TextField size="small" label="单笔数量" value={form.qty}
                  onChange={(e) => setForm({ ...form, qty: e.target.value })} />
                <TextField size="small" label="最大持仓" value={form.maxPosition}
                  onChange={(e) => setForm({ ...form, maxPosition: e.target.value })} />
                <TextField size="small" label="最大挂单数" value={form.maxOpenOrders}
                  onChange={(e) => setForm({ ...form, maxOpenOrders: e.target.value })} />
                <TextField size="small" label="库存偏置 tick/手" value={form.inventorySkew}
                  onChange={(e) => setForm({ ...form, inventorySkew: e.target.value })} />
              </Box>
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
              <Typography variant="subtitle2">风险参数</Typography>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 1.5 }}>
                <TextField size="small" label="Delta 限额" value={form.deltaLimit}
                  onChange={(e) => setForm({ ...form, deltaLimit: e.target.value })} />
                <TextField size="small" label="Vega 限额" value={form.vegaLimit}
                  onChange={(e) => setForm({ ...form, vegaLimit: e.target.value })} />
                <TextField size="small" label="策略最大亏损" value={form.maxLoss}
                  onChange={(e) => setForm({ ...form, maxLoss: e.target.value })} />
              </Box>
            </Stack>
          )}

          {step === 2 && form.template === 'FUTURES_PAIR' && renderOverrideStep()}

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
                PAIR 私有参数和策略覆盖在上一步；这里只选择是否立即部署和激活。
              </Alert>
            </Stack>
          )}

          {step === 3 && form.template !== 'FUTURES_PAIR' && renderOverrideStep()}

          {step === 4 && form.template !== 'FUTURES_PAIR' && (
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
          {stepError && <Typography variant="caption" color="error" sx={{ mr: 'auto' }}>{stepError}</Typography>}
          <Button onClick={() => {
            if (window.confirm('关闭将丢失当前未保存的策略配置，确认关闭？')) setOpen(false)
          }}>取消</Button>
          <Button disabled={step === 0} onClick={() => setStep((v) => Math.max(0, v - 1))}>上一步</Button>
          {step < maxStep ? (
            <Button variant="contained" disabled={!stepValid}
              onClick={() => setStep((v) => Math.min(maxStep, v + 1))}>下一步</Button>
          ) : (
            <Button variant="contained" disabled={createBusy}
              onClick={() => void createStrategy()}>{createBusy ? '创建中…' : '创建并部署'}</Button>
          )}
        </DialogActions>
      </Dialog>

      <Dialog open={statusTarget !== null} onClose={() => !statusBusy && setStatusTarget(null)} fullWidth maxWidth="xs">
        <DialogTitle>
          {statusTarget?.status === 'ACTIVE' ? '激活策略' : '停止报价'}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mt: 1 }}>
            {statusTarget?.status === 'ACTIVE'
              ? `激活 ${statusTarget?.row.id} 后从下一 tick 恢复报价；不会先平仓。请确认部署、限额和账户正确。`
              : `停止 ${statusTarget?.row.id} 报价：不再产生新订单，保留现有仓位，不自动平仓。`}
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
            {statusTarget?.status === 'ACTIVE' ? '确认激活' : '确认停止报价'}
          </Button>
        </DialogActions>
      </Dialog>

        <Dialog open={historyTarget !== null} onClose={() => setHistoryTarget(null)} fullWidth maxWidth="md">
        <DialogTitle>配置版本 · {historyTarget?.id}</DialogTitle>
        <DialogContent>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>版本</TableCell><TableCell>config hash</TableCell>
                <TableCell>generation</TableCell><TableCell>操作人</TableCell><TableCell>时间</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {historyRows.map((row) => (
                <TableRow key={String(row.id)}>
                  <TableCell>{String(row.strategy_version ?? '')}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace', fontSize: 11 }}>
                    {String(row.config_hash ?? '').slice(0, 16)}
                  </TableCell>
                  <TableCell>{String(row.generation ?? '')}</TableCell>
                  <TableCell>{String(row.requested_by ?? '')}</TableCell>
                  <TableCell>{row.created_at ? new Date(String(row.created_at)).toLocaleString('zh-CN') : '—'}</TableCell>
                </TableRow>
              ))}
              {historyRows.length === 0 && (
                <TableRow><TableCell colSpan={5} align="center">暂无历史版本</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setHistoryTarget(null)}>关闭</Button>
          <Button color="warning" variant="contained" disabled={historyRows.length === 0}
            onClick={() => void rollback()}>回滚到最近版本</Button>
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


    </Stack>
  )
}
