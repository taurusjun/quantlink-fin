import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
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
  counterparty_id?: string
  indicator_type: string
  symbol: string
  strategy_id?: string | null
  unit: string
  params_json?: string
  warning_threshold?: number | null
  critical_threshold?: number | null
  enabled: boolean
}

type SourceDetail = {
  strategy: {
    id: string
    name: string
    strategyType?: string
    configJson?: string
    target?: string | null
    deploymentId?: number | null
    deploymentState?: string | null
    actualState?: string | null
    currentVersion?: string | null
    version?: string | null
    orsId?: string | null
    counterpartyId?: string | null
    environment?: string | null
  }
  pairConfig?: {
    leg1?: string
    leg2?: string
    price_ratio?: number
    tick_size?: number
    max_pair_position?: number
    entry_spread?: number
    exit_spread?: number
    remove_spread?: number
    alpha?: number
    hedge_timeout_millis?: number
    cooldown_millis?: number
  } | null
  indicators?: Array<{ id: string }>
}

const STEPS = ['基本信息', '账户与部署', '标的与合约', '风险与模式', '指标与通用配置']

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
  const [searchParams] = useSearchParams()
  const editId = searchParams.get('edit') ?? ''
  const copyFrom = searchParams.get('copyFrom') ?? ''
  const sourceId = editId || copyFrom
  const isEdit = Boolean(editId)
  const [step, setStep] = useState(0)
  const [name, setName] = useState('')
  const [type, setType] = useState('option_quoting')
  const [underlying, setUnderlying] = useState('au2612')
  const [hedgeInstrumentId, setHedgeInstrumentId] = useState('au2612')
  const [expiry, setExpiry] = useState('202612')
  const [leg2, setLeg2] = useState('ag2706')
  const [maxPosition, setMaxPosition] = useState('20')
  const [maxLoss, setMaxLoss] = useState('20000')
  const [pairParams, setPairParams] = useState({
    priceRatio: 1,
    tickSize: 1,
    entrySpread: 0.2,
    exitSpread: 0.1,
    removeSpread: 0.1,
    alpha: 0.0000240672,
    hedgeTimeoutMillis: 60000,
    cooldownMillis: 60000,
  })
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
  const [sourceLoaded, setSourceLoaded] = useState(false)
  const [sourceStrategy, setSourceStrategy] = useState<SourceDetail['strategy'] | null>(null)

  useEffect(() => {
    apiGet<Context[]>('/api/v1/execution/contexts')
      .then((rows) => {
        const running = rows
          .filter((row) => row.status === 'RUNNING' && row.venue_id !== 'SIMLOCAL')
          .sort((left, right) => left.venue_id.localeCompare(right.venue_id))
        setContexts(running)
        if (running[0]) setOrsId(running[0].ors_id)
      })
      .catch(() => setContexts([]))
  }, [])

  useEffect(() => {
    if (!sourceId) return
    let cancelled = false
    setSelectedIndicators([])
    apiGet<SourceDetail>(`/api/v1/strategy-center/strategies/${encodeURIComponent(sourceId)}`)
      .then((data) => {
        if (cancelled) return
        let sourceConfig: Record<string, unknown> = {}
        try {
          sourceConfig = JSON.parse(data.strategy.configJson || '{}')
        } catch {
          sourceConfig = {}
        }
        const sourceName = String(sourceConfig.displayName ?? data.strategy.name ?? sourceId)
        setName(isEdit ? sourceName : `${sourceName} 副本`)
        setType(data.strategy.strategyType ?? 'option_quoting')
        const pair = data.pairConfig
        const targetParts = String(data.strategy.target ?? '').split(' / ')
        setUnderlying(String(pair?.leg1 ?? sourceConfig.underlying ?? targetParts[0] ?? 'au2612'))
        if (pair?.leg2) setLeg2(pair.leg2)
        if (pair) {
          setPairParams({
            priceRatio: pair.price_ratio ?? 1,
            tickSize: pair.tick_size ?? 1,
            entrySpread: pair.entry_spread ?? 0.2,
            exitSpread: pair.exit_spread ?? 0.1,
            removeSpread: pair.remove_spread ?? 0.1,
            alpha: pair.alpha ?? 0.0000240672,
            hedgeTimeoutMillis: pair.hedge_timeout_millis ?? 60000,
            cooldownMillis: pair.cooldown_millis ?? 60000,
          })
        }
        setExpiry(String(sourceConfig.expiry ?? '202612'))
        const quoting = (sourceConfig.quoting ?? {}) as Record<string, unknown>
        setMaxPosition(String(quoting.maxPosition ?? 20))
        setMaxLoss(String(quoting.maxLoss ?? 0))
        setSourceStrategy(data.strategy)
        setMode(String(data.strategy.environment ?? sourceConfig.mode ?? 'SHADOW'))
        if (data.strategy.orsId) setOrsId(data.strategy.orsId)
        if (sourceConfig.hedgeInstrumentId) setHedgeInstrumentId(String(sourceConfig.hedgeInstrumentId))
        setSelectedIndicators((data.indicators ?? []).map((item) => item.id))
        setSourceLoaded(true)
      })
      .catch(() => {
        if (!cancelled) setError('加载源策略失败')
      })
    return () => { cancelled = true }
  }, [sourceId, isEdit])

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

  const contractLocked = Boolean(isEdit && sourceStrategy?.deploymentId)
  const selected = useMemo(() => contexts.find((row) => row.ors_id === orsId), [contexts, orsId])
  const boundCounterparty = isEdit && sourceStrategy?.deploymentId
    ? sourceStrategy?.counterpartyId : null
  const indicatorCounterparty = boundCounterparty ?? selected?.venue_id ?? sourceStrategy?.counterpartyId
  const indicatorInstruments = type === 'futures_pair'
    ? new Set([underlying.trim(), leg2.trim()].filter(Boolean))
    : type === 'simple_hedging'
      ? new Set([hedgeInstrumentId.trim(), underlying.trim()].filter(Boolean))
      : new Set([underlying.trim()].filter(Boolean))
  const availableIndicators = indicators.filter((indicator) =>
    Boolean(indicatorCounterparty)
      && indicator.counterparty_id === indicatorCounterparty
      && indicatorInstruments.has(indicator.symbol))
  const availableIds = availableIndicators.map((indicator) => indicator.id).join('|')
  useEffect(() => {
    const allowed = new Set(availableIds ? availableIds.split('|') : [])
    setSelectedIndicators((current) => current.filter((id) => allowed.has(id)))
  }, [availableIds])
  const config = useMemo(() => ({
    underlying,
    expiry: type === 'option_quoting' ? expiry : undefined,
    leg1: type === 'futures_pair' ? underlying : undefined,
    leg2: type === 'futures_pair' ? leg2 : undefined,
    hedgeInstrumentId: type === 'simple_hedging' ? hedgeInstrumentId : undefined,
    quoting: {
      maxPosition: Number(maxPosition) || 20,
      maxLoss: Number(maxLoss) || 0,
    },
    indicators: selectedIndicators,
    mode,
  }), [underlying, expiry, type, leg2, hedgeInstrumentId, maxPosition, maxLoss, mode, selectedIndicators])

  const toggleIndicator = (id: string, checked: boolean) => {
    setSelectedIndicators((current) => checked
      ? [...current, id]
      : current.filter((item) => item !== id))
  }

  const bindIndicatorSelection = async (strategyId: string) => {
    for (const indicatorId of selectedIndicators) {
      await apiPost(`/api/v1/indicators/${encodeURIComponent(indicatorId)}/bind`, {
        strategyId,
      })
    }
  }

  const create = async () => {
    if (!name.trim()) return
    if (sourceId && !sourceLoaded) {
      setError('源策略加载中，请稍后')
      return
    }
    setBusy(true)
    setError('')
    try {
      const strategyId = editId || systemStrategyId(name)
      if (isEdit) {
        const ownedIndicators = selectedIndicators
        await bindIndicatorSelection(strategyId)
        const configJson = JSON.stringify({
          ...config,
          displayName: name.trim(),
          indicators: ownedIndicators,
        })
        if (type === 'futures_pair') {
          await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
            leg1: underlying.trim(),
            leg2: leg2.trim(),
            priceRatio: pairParams.priceRatio,
            tickSize: pairParams.tickSize,
            maxPairPosition: Number(maxPosition) || 1,
            entrySpread: pairParams.entrySpread,
            exitSpread: pairParams.exitSpread,
            removeSpread: pairParams.removeSpread,
            alpha: pairParams.alpha,
            hedgeTimeoutMillis: pairParams.hedgeTimeoutMillis,
            cooldownMillis: pairParams.cooldownMillis,
          })
        }
        if (overrideEnabled) {
          await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`,
            commonValuesToPayload(overrideValues))
        }
        const deploymentId = Number(sourceStrategy?.deploymentId ?? 0)
        if (deploymentId > 0) {
          // Editing a deployed strategy must update the existing deployment:
          // create the next version snapshot, then bump the deployment and
          // re-activate it if it was running. No separate "update version" step.
          const current = String(sourceStrategy?.currentVersion
            ?? sourceStrategy?.version ?? 'v0.1.0')
          const match = current.match(/^(.*?)(\d+)$/)
          const nextVersion = match ? `${match[1]}${Number(match[2]) + 1}` : `${current}.1`
          const wasRunning = ['RUNNING', 'ACTIVE', 'STARTING'].includes(
            String(sourceStrategy?.actualState ?? '').toUpperCase())
            || ['ACTIVE', 'DEPLOYING'].includes(
              String(sourceStrategy?.deploymentState ?? '').toUpperCase())
          await apiPut(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}/versions`, {
            version: nextVersion,
            config: configJson,
            changeNote: 'edit strategy',
          })
          const deployment = await apiPost<{ deploymentId?: number }>('/api/v1/strategy-deployments', {
            strategyId,
            version: nextVersion,
            mode: sourceStrategy?.environment ?? mode,
            orsId: sourceStrategy?.orsId ?? orsId,
            carry: true,
          })
          if (wasRunning && deployment?.deploymentId) {
            await apiPost(
              `/api/v1/strategy-deployments/${deployment.deploymentId}/activate`, {})
          }
        } else {
          await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}`, {
            name: name.trim(),
            strategyType: type,
            configJson,
          })
          if (selected) {
            await apiPost(`/api/v1/agents/${encodeURIComponent(selected.agent_id)}/strategies`, {
              strategyId,
              version: sourceStrategy?.currentVersion ?? sourceStrategy?.version ?? 'v0.1.0',
              orsId: selected.ors_id,
              processKey: strategyId.toLowerCase(),
            })
            await apiPost('/api/v1/strategy-deployments', {
              strategyId,
              version: sourceStrategy?.currentVersion ?? sourceStrategy?.version ?? 'v0.1.0',
              mode: String(sourceStrategy?.environment ?? mode).toUpperCase() === 'LIVE' ? 'LIVE' : 'SHADOW',
              orsId: selected.ors_id,
            })
          }
        }
        navigate('/strategy-center')
        return
      }
      // Create the strategy first (indicator definitions have a strategy FK),
      // then clone selected indicators, and only then write the final config.
      // This keeps every config reference owned by the new strategy while
      // allowing global/shared indicators to be selected.
      await apiPost('/api/v1/strategies', {
        name: strategyId,
        strategyType: type,
        status: 'DRAFT',
        version: 'v0.1.0',
        configJson: JSON.stringify({
          ...config,
          displayName: name.trim(),
          indicators: [],
        }),
      })
      const ownedIndicators = selectedIndicators
      await bindIndicatorSelection(strategyId)
      // The create API uses `name` as the stable strategy ID. Set the
      // trader-facing display name and owned indicator ids separately.
      await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}`, {
        name: name.trim(),
        strategyType: type,
        version: 'v0.1.0',
        configJson: JSON.stringify({
          ...config,
          displayName: name.trim(),
          indicators: ownedIndicators,
        }),
      })
      if (type === 'futures_pair') {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
          leg1: underlying.trim(),
          leg2: leg2.trim(),
          priceRatio: pairParams.priceRatio,
          tickSize: pairParams.tickSize,
          maxPairPosition: Number(maxPosition) || 1,
          entrySpread: pairParams.entrySpread,
          exitSpread: pairParams.exitSpread,
          removeSpread: pairParams.removeSpread,
          alpha: pairParams.alpha,
          hedgeTimeoutMillis: pairParams.hedgeTimeoutMillis,
          cooldownMillis: pairParams.cooldownMillis,
        })
      }
      if (overrideEnabled) {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`,
          commonValuesToPayload(overrideValues))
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
      ? Boolean(orsId)
      : step === 2
        ? underlying.trim().length > 0 && (type !== 'futures_pair' || leg2.trim().length > 0)
        : true

  return (
    <Box sx={{ maxWidth: 1100, mx: 'auto' }}>
      <Typography variant="h5">{isEdit ? '编辑策略' : copyFrom ? '复制策略' : '新建策略'}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {isEdit
          ? '编辑沿用新建策略向导；柜台/账户不可变更，需换柜台请使用复制策略。'
          : '策略 ID 由系统分配；指标从指标中心选择，通用执行/风控参数可继承或覆盖。'}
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
              <TextField select label="策略类型" value={type} disabled={contractLocked}
                helperText={contractLocked ? '已部署策略不可变更类型/合约；请复制策略' : undefined}
                onChange={(e) => setType(e.target.value)}>
                {TYPES.map(([value, label]) => <MenuItem key={value} value={value}>{label}</MenuItem>)}
              </TextField>
            </Stack>
          )}
          {step === 2 && (
            <Stack spacing={2}>
              <TextField select label={type === 'futures_pair' ? '第一腿合约' : '标的/合约'}
                value={underlying} disabled={contractLocked}
                helperText={contractLocked ? '已部署策略合约不可变更；换合约请复制策略' : undefined}
                onChange={(e) => setUnderlying(e.target.value)}>
                {instruments.map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.exchange} · {instrument.instrument_type}
                  </MenuItem>
                ))}
              </TextField>
              {type === 'simple_hedging' && (
                <TextField select label="对冲合约" value={hedgeInstrumentId}
                  disabled={contractLocked}
                  onChange={(e) => setHedgeInstrumentId(e.target.value)}
                  helperText="Delta 对冲订单发到这个合约">
                  {instruments.map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>
                      {instrument.id} · {instrument.exchange} · {instrument.instrument_type}
                    </MenuItem>
                  ))}
                </TextField>
              )}
              {type === 'option_quoting' && (
                <TextField label="到期月" value={expiry} disabled={contractLocked}
                  onChange={(e) => setExpiry(e.target.value)} />
              )}
              {type === 'futures_pair' && (
                <TextField select label="第二腿合约" value={leg2} disabled={contractLocked}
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
          {step === 3 && (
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
          {step === 4 && (
            <Stack spacing={2}>
              <Box>
                <Typography variant="subtitle2">引用指标</Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                  只显示与当前策略同柜台的指标；保存时绑定到当前策略，不修改指标定义。
                </Typography>
                {!availableIndicators.length && <Alert severity="info">当前柜台暂无可用指标。</Alert>}
                <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr' }, gap: 0.5 }}>
                  {availableIndicators.map((indicator) => (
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
          {step === 1 && (
            <Stack spacing={2}>
              {isEdit && sourceStrategy?.deploymentId ? (
                <TextField label="目标 ORS" value={sourceStrategy?.orsId ?? orsId} disabled fullWidth
                  helperText="已部署策略的 ORS 不可变更；需要更换柜台请使用“复制策略”" />
              ) : (
                <TextField select label="目标 ORS" value={orsId}
                  helperText="账户、柜台和 Agent 由 ORS 自动确定，不需要重复选择"
                  onChange={(e) => setOrsId(e.target.value)}>
                  <MenuItem value="">暂不部署</MenuItem>
                  {contexts.map((context) => (
                    <MenuItem key={context.ors_id} value={context.ors_id}>
                      {context.account_name ?? context.account_id} · {context.venue_name ?? context.venue_id}
                    </MenuItem>
                  ))}
                </TextField>
              )}
              <Alert severity="info">
                {isEdit && sourceStrategy?.deploymentId
                  ? '保存后仅更新策略配置，不重新绑定柜台。'
                  : '保存后部署为 INACTIVE；到策略中心/详情点击「激活」才会开始运行。SimLocal 已从可选柜台移除。'}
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
            : <Button variant="contained" disabled={busy || !name.trim()} onClick={create}>
                {isEdit ? '保存修改' : copyFrom ? '复制并部署' : '创建策略'}
              </Button>}
        </Stack>
      </Stack>
    </Box>
  )
}
