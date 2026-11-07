import { Box, TextField } from '@mui/material'

export type CommonConfigData = Record<string, unknown> & {
  advanced_json?: string
  source?: string
}

export const COMMON_EXEC_FIELDS = [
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

export const COMMON_ADVANCED_FIELDS = [
  ['fixSize', 'FIX_SIZE'],
  ['oppQty', 'OPP_QTY'],
  ['pilFactor', 'PIL_FACTOR'],
  ['absposThres', 'ABSPOS_THRES'],
] as const

export const COMMON_RISK_FIELDS = [
  ['maxLoss', 'MAX_LOSS'],
  ['upnlLoss', 'UPNL_LOSS'],
  ['stopLoss', 'STOP_LOSS'],
  ['closeoutBeforeEndMinutes', '收盘前停止(分钟)'],
  ['aggressiveBeforeEndMinutes', '收盘前强平(分钟)'],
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
  closeoutBeforeEndMinutes: 'closeout_before_end_minutes',
  aggressiveBeforeEndMinutes: 'aggressive_before_end_minutes',
}

function parseJson(value: unknown): Record<string, unknown> {
  if (!value) return {}
  try { return JSON.parse(String(value)) as Record<string, unknown> } catch { return {} }
}

export function commonConfigToValues(data: CommonConfigData): Record<string, string> {
  const advanced = parseJson(data.advanced_json)
  const next: Record<string, string> = {}
  for (const [key] of [...COMMON_EXEC_FIELDS, ...COMMON_RISK_FIELDS]) {
    const source = API_KEY[key] ?? key
    next[key] = data[source] == null ? '' : String(data[source])
  }
  for (const [key] of COMMON_ADVANCED_FIELDS) {
    next[key] = advanced[key] == null ? '' : String(advanced[key])
  }
  return next
}

export function commonValuesToPayload(values: Record<string, string>) {
  const numeric = (key: string, fallback = 0) => {
    const value = values[key]
    return value == null || value === '' ? fallback : Number(value)
  }
  const advanced: Record<string, number> = {}
  for (const [key] of COMMON_ADVANCED_FIELDS) advanced[key] = numeric(key)
  return {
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
    closeoutBeforeEndMinutes: numeric('closeoutBeforeEndMinutes', 3),
    aggressiveBeforeEndMinutes: numeric('aggressiveBeforeEndMinutes', 1),
    advanced,
  }
}

export default function CommonConfigFields({
  values,
  onChange,
  columns = 3,
}: {
  values: Record<string, string>
  onChange: (key: string, value: string) => void
  columns?: number
}) {
  const renderFields = (fields: readonly (readonly [string, string])[]) => (
    <Box sx={{
      display: 'grid',
      gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
      gap: 1.5,
    }}>
      {fields.map(([key, label]) => (
        <TextField key={key} size="small" label={label} value={values[key] ?? ''}
          onChange={(event) => onChange(key, event.target.value)} />
      ))}
    </Box>
  )

  return (
    <Box sx={{ display: 'grid', gap: 2 }}>
      <Box>
        <Box component="div" sx={{ typography: 'subtitle2', mb: 1 }}>通用执行参数</Box>
        {renderFields(COMMON_EXEC_FIELDS)}
      </Box>
      <Box>
        <Box component="div" sx={{ typography: 'subtitle2', mb: 1 }}>通用执行高级参数</Box>
        {renderFields(COMMON_ADVANCED_FIELDS)}
      </Box>
      <Box>
        <Box component="div" sx={{ typography: 'subtitle2', mb: 1 }}>通用风控参数</Box>
        {renderFields(COMMON_RISK_FIELDS)}
      </Box>
    </Box>
  )
}
