import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet, apiPost, apiPut } from '../api/client'
import CommonConfigFields, {
  commonConfigToValues,
  commonValuesToPayload,
  type CommonConfigData,
} from '../components/CommonConfigFields'
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Divider,
  FormControlLabel, MenuItem, Stack, Step, StepLabel, Stepper, Switch,
  TextField, Typography,
} from '@mui/material'

type Context = {
  ors_id: string
  account_id: string
  account_name?: string
  venue_id: string
  venue_name?: string
  agent_id: string
  status: string
}

type InstrumentOption = {
  id: string
  exchange: string
  instrument_type: string
  active: boolean
}

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol: string
  strategy_id?: string | null
  unit: string
  params_json?: string
  warning_threshold?: number | null
  critical_threshold?: number | null
  enabled: boolean
}

const STEPS = ['基本信息', '标的与合约', '风险与模式', '指标与通用配置', '账户与部署']

const TYPES = [
  ['option_quoting', '期权做市'],
  ['simple_hedging', 'Delta 对冲'],
  ['futures_pair', '期货价差'],
  ['custom', '自定义'],
]

function systemStrategyId(name: string) {
  const slug = name.trim().toUpperCase()
    .replace(/[^A-Z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 24)
  const suffix = Date.now().toString(36).toUpperCase().slice(-5)
  return `STRAT-${slug || 'NEW'}-${suffix}`
}

export default function StrategyWizard() {
  const navigate = useNavigate()
  const [step, setStep] = useState(0)
  const [name, setName] = useState('')
  const [type, setType] = useState('option_quoting')
  const [underlying, setUnderlying] = useState('au2612')
  const [expiry, setExpiry] = useState('202612')
  const [leg2, setLeg2] = useState('ag2706')
  const [maxPosition, setMaxPosition] = useState('20')
  const [maxLoss, setMaxLoss] = useState('20000')
  const [mode, setMode] = useState('SHADOW')
  const [contexts, setContexts] = useState<Context[]>([])
  const [orsId, setOrsId] = useState('')
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const [indicators, setIndicators] = useState<Indicator[]>([])
  const [selectedIndicators, setSelectedIndicators] = useState<string[]>([])
  const [overrideEnabled, setOverrideEnabled] = useState(false)
  const [overrideValues, setOverrideValues] = useState<Record<string, string>>({})
  const [globalLoaded, setGlobalLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    apiGet<Context[]>('/api/v1/execution/contexts')
      .then((rows) => {
        const running = rows
          .filter((row) => row.status === 'RUNNING' && row.venue_id !== 'SIMLOCAL')
          .sort((left, right) => {
            if (left.venue_id === 'SIMVENUE' && right.venue_id !== 'SIMVENUE') return -1
            if (right.venue_id === 'SIMVENUE' && left.venue_id !== 'SIMVENUE') return 1
            return left.venue_id.localeCompare(right.venue_id)
          })
        setContexts(running)
        if (running[0]) setOrsId(running[0].ors_id)
      })
      .catch(() => setContexts([]))
  }, [])

  useEffect(() => {
    apiGet<InstrumentOption[]>('/api/v1/instruments')
      .then((rows) => setInstruments(rows.filter((row) => row.active !== false)))
      .catch(() => setInstruments([]))
    apiGet<Indicator[]>('/api/v1/indicators')
      .then((rows) => {
        const enabled = rows.filter((row) => row.enabled !== false)
        setIndicators(enabled)
        setSelectedIndicators((current) => current.length
          ? current
          : enabled.filter((row) => !row.strategy_id).slice(0, 3).map((row) => row.id))
      })
      .catch(() => setIndicators([]))
    apiGet<CommonConfigData>('/api/v1/common-config/defaults')
      .then((data) => {
        setOverrideValues(commonConfigToValues(data))
        setGlobalLoaded(true)
      })
      .catch(() => setGlobalLoaded(false))
  }, [])

  const selected = useMemo(() => contexts.find((row) => row.ors_id === orsId), [contexts, orsId])
  const config = useMemo(() => ({
    underlying,
    expiry: type === 'option_quoting' ? expiry : undefined,
    leg1: type === 'futures_pair' ? underlying : undefined,
    leg2: type === 'futures_pair' ? leg2 : undefined,
    quoting: {
      maxPosition: Number(maxPosition) || 20,
      maxLoss: Number(maxLoss) || 0,
    },
    indicators: selectedIndicators,
    mode,
  }), [underlying, expiry, type, leg2, maxPosition, maxLoss, mode, selectedIndicators])

  const toggleIndicator = (id: string, checked: boolean) => {
    setSelectedIndicators((current) => checked
      ? [...current, id]
      : current.filter((item) => item !== id))
  }

  const create = async () => {
    if (!name.trim()) return
    setBusy(true)
    setError('')
    try {
      const strategyId = systemStrategyId(name)
      await apiPost('/api/v1/strategies', {
        name: strategyId,
        strategyType: type,
        status: 'DRAFT',
        version: 'v0.1.0',
        configJson: JSON.stringify({ ...config, displayName: name.trim() }),
      })
      if (type === 'futures_pair') {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
          leg1: underlying.trim(),
          leg2: leg2.trim(),
          priceRatio: 1,
          tickSize: 1,
          maxPairPosition: Number(maxPosition) || 1,
          entrySpread: 0.2,
          exitSpread: 0.1,
        })
      }
      if (overrideEnabled) {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`,
          commonValuesToPayload(overrideValues))
      }
      // Attach copies of the selected indicator definitions to this strategy.
      // This keeps the shared indicator center unchanged while preserving the
      // selected type/threshold/params for the new strategy.
      let index = 0
      for (const id of selectedIndicators) {
        const source = indicators.find((row) => row.id === id)
        if (!source) continue
        index += 1
        await apiPost('/api/v1/indicators', {
          id: `${strategyId}-${source.indicator_type.toLowerCase()}-${index}`,
          name: `${name.trim()} · ${source.name}`,
          indicatorType: source.indicator_type,
          symbol: underlying,
          strategyId,
          timeframe: '1m',
          paramsJson: source.params_json ?? '{}',
          unit: source.unit,
          warningThreshold: source.warning_threshold ?? null,
          criticalThreshold: source.critical_threshold ?? null,
          enabled: true,
        }).catch(() => undefined)
      }
      if (selected) {
        await apiPost(`/api/v1/agents/${encodeURIComponent(selected.agent_id)}/strategies`, {
          strategyId,
          version: 'v0.1.0',
          orsId: selected.ors_id,
          processKey: strategyId.toLowerCase(),
        })
        await apiPost('/api/v1/strategy-deployments', {
          strategyId,
          version: 'v0.1.0',
          mode,
          orsId: selected.ors_id,
        })
      }
      navigate('/strategy-center')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '创建策略失败')
    } finally {
      setBusy(false)
    }
  }

  const canNext = step === 0
    ? name.trim().length > 0
    : step === 1
      ? underlying.trim().length > 0 && (type !== 'futures_pair' || leg2.trim().length > 0)
      : true

  return (
    <Box sx={{ maxWidth: 1100, mx: 'auto' }}>
      <Typography variant="h5">新建策略</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        策略 ID 由系统分配；指标从指标中心选择，通用执行/风控参数可继承或覆盖。
      </Typography>
      <Stepper activeStep={step} alternativeLabel sx={{ mb: 3 }}>
        {STEPS.map((label) => <Step key={label}><StepLabel>{label}</StepLabel></Step>)}
      </Stepper>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Card variant="outlined">
        <CardContent>
          {step === 0 && (
            <Stack spacing={2}>
              <TextField label="策略名称" value={name} onChange={(e) => setName(e.target.value)}
                helperText="系统会根据名称生成唯一策略 ID，例如 STRAT-AU-QUOTE-AB12C" />
              <TextField select label="策略类型" value={type} onChange={(e) => setType(e.target.value)}>
                {TYPES.map(([value, label]) => <MenuItem key={value} value={value}>{label}</MenuItem>)}
              </TextField>
            </Stack>
          )}
          {step === 1 && (
            <Stack spacing={2}>
              <TextField select label={type === 'futures_pair' ? '第一腿合约' : '标的/合约'}
                value={underlying} onChange={(e) => setUnderlying(e.target.value)}>
                {instruments.map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.exchange} · {instrument.instrument_type}
                  </MenuItem>
                ))}
              </TextField>
              {type === 'option_quoting' && (
                <TextField label="到期月" value={expiry} onChange={(e) => setExpiry(e.target.value)} />
              )}
              {type === 'futures_pair' && (
                <TextField select label="第二腿合约" value={leg2}
                  onChange={(e) => setLeg2(e.target.value)}>
                  {instruments.map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>
                      {instrument.id} · {instrument.exchange} · {instrument.instrument_type}
                    </MenuItem>
                  ))}
                </TextField>
              )}
            </Stack>
          )}
          {step === 2 && (
            <Stack spacing={2}>
              <TextField label="最大持仓" value={maxPosition} onChange={(e) => setMaxPosition(e.target.value)} />
              <TextField label="最大亏损" value={maxLoss} onChange={(e) => setMaxLoss(e.target.value)} />
              <TextField select label="运行模式" value={mode} onChange={(e) => setMode(e.target.value)}>
                <MenuItem value="SHADOW">SHADOW</MenuItem>
                <MenuItem value="LIVE">LIVE</MenuItem>
              </TextField>
              {mode === 'LIVE' && <Alert severity="warning">LIVE 需要额外审批；当前无审批不会自动上线。</Alert>}
            </Stack>
          )}
          {step === 3 && (
            <Stack spacing={2}>
              <Box>
                <Typography variant="subtitle2">引用指标</Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                  从指标中心选择；创建时复制为策略私有指标，不修改共享定义。
                </Typography>
                {!indicators.length && <Alert severity="info">指标中心暂无可用指标。</Alert>}
                <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr' }, gap: 0.5 }}>
                  {indicators.map((indicator) => (
                    <FormControlLabel key={indicator.id}
                      control={<Checkbox size="small"
                        checked={selectedIndicators.includes(indicator.id)}
                        onChange={(event) => toggleIndicator(indicator.id, event.target.checked)} />}
                      label={<Stack direction="row" spacing={1} alignItems="center">
                        <span>{indicator.name}</span>
                        <Chip size="small" variant="outlined" label={indicator.indicator_type} />
                        {indicator.strategy_id && <Chip size="small" label="策略私有" />}
                      </Stack>} />
                  ))}
                </Box>
              </Box>
              <Divider />
              <FormControlLabel
                control={<Switch checked={overrideEnabled}
                  onChange={(event) => setOverrideEnabled(event.target.checked)} />}
                label={globalLoaded ? '覆盖全局通用配置' : '通用配置加载中…'} />
              <Typography variant="body2" color="text.secondary">
                关闭时继承「通用配置 → 全局默认」；打开后本策略保存自己的执行/风控参数。
              </Typography>
              {overrideEnabled && (
                <CommonConfigFields
                  values={overrideValues}
                  onChange={(key, value) => setOverrideValues((current) => ({ ...current, [key]: value }))}
                />
              )}
            </Stack>
          )}
          {step === 4 && (
            <Stack spacing={2}>
              <TextField select label="账户与规则" value={orsId} onChange={(e) => setOrsId(e.target.value)}>
                <MenuItem value="">暂不部署</MenuItem>
                {contexts.map((context) => (
                  <MenuItem key={context.ors_id} value={context.ors_id}>
                    {context.account_name ?? context.account_id} · {context.venue_name ?? context.venue_id}
                  </MenuItem>
                ))}
              </TextField>
              <Alert severity="info">
                创建后部署为 INACTIVE；到策略中心/详情点击「激活」才会开始运行。SimLocal 已从可选柜台移除。
              </Alert>
              <Typography variant="body2">名称：{name || '-'}</Typography>
              <Typography variant="body2">类型：{type}</Typography>
              <Typography variant="body2">标的：{underlying}</Typography>
              {type === 'futures_pair' && <Typography variant="body2">第二腿：{leg2}</Typography>}
              <Typography variant="body2">模式：{mode}</Typography>
              <Typography variant="body2">指标：{selectedIndicators.length} 个</Typography>
              <Typography variant="body2">通用配置：{overrideEnabled ? '策略覆盖' : '继承全局'}</Typography>
            </Stack>
          )}
        </CardContent>
      </Card>
      <Stack direction="row" justifyContent="space-between" sx={{ mt: 2 }}>
        <Button onClick={() => navigate('/strategy-center')}>取消</Button>
        <Stack direction="row" spacing={1}>
          <Button disabled={step === 0} onClick={() => setStep((value) => value - 1)}>上一步</Button>
          {step < STEPS.length - 1
            ? <Button variant="contained" disabled={!canNext} onClick={() => setStep((value) => value + 1)}>下一步</Button>
            : <Button variant="contained" disabled={busy || !name.trim()} onClick={create}>创建策略</Button>}
        </Stack>
      </Stack>
    </Box>
  )
}
