import { useEffect, useState } from 'react'
import { apiGet, apiPut } from '../api/client'
import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  TextField,
  Typography,
} from '@mui/material'

type CommonConfigData = Record<string, unknown> & {
  advanced_json?: string
}

const EXEC_FIELDS = [
  ['size', 'SIZE 下单数量'],
  ['maxSize', 'MAX_SIZE'],
  ['bidSize', 'BID_SIZE'],
  ['askSize', 'ASK_SIZE'],
  ['bidMaxSize', 'BID_MAX_SIZE'],
  ['askMaxSize', 'ASK_MAX_SIZE'],
  ['maxQuoteLevel', 'MAX_QUOTE_LEVEL'],
  ['supportingOrders', 'SUPPORTING_ORDERS'],
  ['maxOrders', 'MAX_ORDERS'],
  ['maxTradedQty', 'MAX_TRADED_QTY'],
  ['crossValue', 'CROSS'],
  ['slopTicks', 'SLOP_TICKS'],
  ['maxOpenOrders', '最大挂单'],
] as const

const ADVANCED_FIELDS = [
  ['fixSize', 'FIX_SIZE'],
  ['oppQty', 'OPP_QTY'],
  ['pilFactor', 'PIL_FACTOR'],
  ['absposThres', 'ABSPOS_THRES'],
] as const

const RISK_FIELDS = [
  ['maxLoss', 'MAX_LOSS'],
  ['upnlLoss', 'UPNL_LOSS'],
  ['stopLoss', 'STOP_LOSS'],
  ['closeoutTime', '收盘停止时间'],
  ['aggressiveFlatTime', '强制平仓时间'],
] as const

const API_KEY: Record<string, string> = {
  maxSize: 'max_size',
  bidSize: 'bid_size',
  askSize: 'ask_size',
  bidMaxSize: 'bid_max_size',
  askMaxSize: 'ask_max_size',
  maxQuoteLevel: 'max_quote_level',
  supportingOrders: 'supporting_orders',
  maxOrders: 'max_orders',
  maxTradedQty: 'max_traded_qty',
  crossValue: 'cross_value',
  slopTicks: 'slop_ticks',
  maxOpenOrders: 'max_open_orders',
  maxLoss: 'max_loss',
  upnlLoss: 'upnl_loss',
  stopLoss: 'stop_loss',
  closeoutTime: 'closeout_time',
  aggressiveFlatTime: 'aggressive_flat_time',
}

function parseJson(value: unknown): Record<string, unknown> {
  if (!value) return {}
  try { return JSON.parse(String(value)) as Record<string, unknown> } catch { return {} }
}

export default function CommonConfigDialog({
  strategyId,
  open,
  onClose,
  onSaved,
}: {
  strategyId: string
  open: boolean
  onClose: () => void
  onSaved?: () => void
}) {
  const [values, setValues] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open || !strategyId) return
    setError('')
    apiGet<CommonConfigData>(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`)
      .then((data) => {
        const advanced = parseJson(data.advanced_json)
        const next: Record<string, string> = {}
        for (const [key] of [...EXEC_FIELDS, ...RISK_FIELDS]) {
          const source = API_KEY[key] ?? key
          next[key] = data[source] == null ? '' : String(data[source])
        }
        for (const [key] of ADVANCED_FIELDS) {
          next[key] = advanced[key] == null ? '' : String(advanced[key])
        }
        setValues(next)
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载通用参数失败'))
  }, [open, strategyId])

  const setValue = (key: string, value: string) => {
    setValues((current) => ({ ...current, [key]: value }))
  }

  const numeric = (key: string, fallback = 0) => {
    const value = values[key]
    return value == null || value === '' ? fallback : Number(value)
  }

  const save = async () => {
    setBusy(true)
    setError('')
    try {
      const advanced: Record<string, number> = {}
      for (const [key] of ADVANCED_FIELDS) advanced[key] = numeric(key)
      await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`, {
        size: numeric('size', 1),
        maxSize: numeric('maxSize', 16),
        bidSize: numeric('bidSize', 4),
        askSize: numeric('askSize', 4),
        bidMaxSize: numeric('bidMaxSize', 32),
        askMaxSize: numeric('askMaxSize', 32),
        maxQuoteLevel: numeric('maxQuoteLevel', 3),
        supportingOrders: numeric('supportingOrders', 2),
        maxOrders: numeric('maxOrders', 2),
        maxTradedQty: numeric('maxTradedQty', 0),
        crossValue: numeric('crossValue', 3),
        slopTicks: numeric('slopTicks', 0.5),
        maxOpenOrders: numeric('maxOpenOrders', 2),
        maxLoss: numeric('maxLoss', 0),
        upnlLoss: numeric('upnlLoss', 0),
        stopLoss: numeric('stopLoss', 0),
        closeoutTime: values.closeoutTime || null,
        aggressiveFlatTime: values.aggressiveFlatTime || null,
        advanced,
      })
      onSaved?.()
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存通用参数失败')
    } finally {
      setBusy(false)
    }
  }

  const renderFields = (fields: readonly (readonly [string, string])[]) => (
    <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.2 }}>
      {fields.map(([key, label]) => (
        <TextField key={key} size="small" label={label} value={values[key] ?? ''}
          onChange={(event) => setValue(key, event.target.value)} />
      ))}
    </Box>
  )

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>通用参数 · {strategyId}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 1.5 }}>{error}</Alert>}

        <Alert severity="info" sx={{ mb: 2 }}>
          这里保存 strategy_common_configs。通用执行参数和通用风控参数适用于所有策略，
          不写入 strategy_pair_configs。
        </Alert>

        <Typography variant="subtitle2" sx={{ mb: 1 }}>通用执行参数</Typography>
        {renderFields(EXEC_FIELDS)}

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>通用执行高级参数（advanced_json）</Typography>
        {renderFields(ADVANCED_FIELDS)}

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>通用风控参数</Typography>
        {renderFields(RISK_FIELDS)}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={busy}>取消</Button>
        <Button variant="contained" onClick={() => void save()} disabled={busy}>保存通用参数</Button>
      </DialogActions>
    </Dialog>
  )
}
