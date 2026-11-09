import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { apiGet, apiPost, apiPut } from '../api/client'
import {
  Alert, Box, Button, Card, CardContent, MenuItem, Stack, Step, StepLabel,
  Stepper, TextField, Typography,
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

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol: string
  strategyId: string
  unit: string
  warning?: number
  critical?: number
}

const STEPS = ['基本信息', '标的与合约', '风险与模式', '账户与规则']

const TYPES = [
  ['option_quoting', '期权做市'],
  ['simple_hedging', 'Delta 对冲'],
  ['futures_pair', '期货价差'],
  ['custom', '自定义'],
]

const OPTION_INDICATORS: Indicator[] = [
  { id: '', name: '平值 IV', indicator_type: 'OPT_ATM_IV', symbol: '', strategyId: '', unit: '%', warning: 35, critical: 50 },
  { id: '', name: 'IV Rank', indicator_type: 'OPT_IV_RANK', symbol: '', strategyId: '', unit: '', warning: 70, critical: 90 },
  { id: '', name: '25Δ 风险逆转', indicator_type: 'OPT_25D_RR', symbol: '', strategyId: '', unit: '', warning: 0, critical: 0 },
]

const PAIR_INDICATORS: Indicator[] = [
  { id: '', name: '价差', indicator_type: 'PAIR_SPREAD', symbol: '', strategyId: '', unit: '', warning: 0, critical: 0 },
  { id: '', name: '价差 Z-Score', indicator_type: 'PAIR_ZSCORE', symbol: '', strategyId: '', unit: '', warning: 2, critical: 3 },
  { id: '', name: '对冲延迟', indicator_type: 'PAIR_HEDGE_LATENCY', symbol: '', strategyId: '', unit: 'ms', warning: 1000, critical: 3000 },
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
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    apiGet<Context[]>('/api/v1/execution/contexts')
      .then((rows) => {
        const running = rows.filter((row) => row.status === 'RUNNING')
        setContexts(running)
        if (running[0]) setOrsId(running[0].ors_id)
      })
      .catch(() => setContexts([]))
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
    mode,
  }), [underlying, expiry, type, leg2, maxPosition, maxLoss, mode])

  const create = async () => {
    if (!name.trim()) return
    setBusy(true)
    setError('')
    try {
      const strategyId = systemStrategyId(name)
      await apiPost('/api/v1/strategies', {
        name: strategyId,
        strategyType: type,
        status: mode === 'LIVE' ? 'ACTIVE' : 'DRAFT',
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
      const indicators = type === 'futures_pair' ? PAIR_INDICATORS : OPTION_INDICATORS
      for (const indicator of indicators) {
        await apiPost('/api/v1/indicators', {
          id: `${strategyId}-${indicator.indicator_type.toLowerCase()}`,
          name: `${name.trim()} · ${indicator.name}`,
          indicatorType: indicator.indicator_type,
          symbol: underlying,
          strategyId,
          timeframe: '1m',
          paramsJson: JSON.stringify({ window: 20 }),
          unit: indicator.unit,
          warningThreshold: indicator.warning,
          criticalThreshold: indicator.critical,
          enabled: true,
        }).catch(() => undefined)
      }
      navigate('/strategy-center')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '创建策略失败')
    } finally {
      setBusy(false)
    }
  }

  const canNext = step === 0 ? name.trim().length > 0 : true

  return (
    <Box sx={{ maxWidth: 920, mx: 'auto' }}>
      <Typography variant="h5">新建策略</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        策略 ID 由系统分配；你只需要填写名称。创建后选择账户与规则。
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
              <TextField label={type === 'futures_pair' ? '第一腿合约' : '标的/合约'} value={underlying}
                onChange={(e) => setUnderlying(e.target.value)} />
              {type === 'option_quoting' && (
                <TextField label="到期月" value={expiry} onChange={(e) => setExpiry(e.target.value)} />
              )}
              {type === 'futures_pair' && (
                <TextField label="第二腿合约" value={leg2} onChange={(e) => setLeg2(e.target.value)} />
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
              <TextField select label="账户与规则" value={orsId} onChange={(e) => setOrsId(e.target.value)}>
                <MenuItem value="">暂不部署</MenuItem>
                {contexts.map((context) => (
                  <MenuItem key={context.ors_id} value={context.ors_id}>
                    {context.account_name ?? context.account_id} · {context.venue_name ?? context.venue_id}
                  </MenuItem>
                ))}
              </TextField>
              <Alert severity="info">
                策略 ID 将在提交时由系统生成；默认创建 3 个指标。绑定后不可迁移，换账户/规则请复制策略。
              </Alert>
              <Typography variant="body2">名称：{name || '-'}</Typography>
              <Typography variant="body2">类型：{type}</Typography>
              <Typography variant="body2">标的：{underlying}</Typography>
              {type === 'futures_pair' && <Typography variant="body2">第二腿：{leg2}</Typography>}
              <Typography variant="body2">模式：{mode}</Typography>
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
