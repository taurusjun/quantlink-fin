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
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

type PairDailyState = {
  trade_date?: string
  avg_px?: number
  ytd1?: number
  today1?: number
  ytd2?: number
  px1?: number
  px2?: number
}

type InstrumentFee = {
  account_id?: string
  instrument_id: string
  exchange: string
  fee_money_buy: number
  fee_money_sell: number
  fee_volume_buy: number
  fee_volume_sell: number
  multiplier: number
  prev_settle: number
}

type PairConfigData = Record<string, unknown> & {
  dailyState?: PairDailyState
  fees?: InstrumentFee[]
}

// PAIR-private columns in strategy_pair_configs.
const PAIR_COLUMNS = [
  ['leg1', '腿1 合约'],
  ['leg2', '腿2 合约'],
  ['priceRatio', '价格比例'],
  ['tickSize', '最小变动'],
  ['alpha', 'EWMA alpha'],
  ['avgSpreadAway', 'AVG_SPREAD_AWAY'],
  ['entrySpread', '入场价差'],
  ['exitSpread', '出场价差'],
  ['removeSpread', '撤单价差'],
  ['maxPairPosition', '最大价差持仓'],
  ['hedgeTimeoutMillis', '对冲超时 ms'],
  ['cooldownMillis', '冷却 ms'],
] as const

// PAIR-private keys in strategy_pair_configs.advanced_json.
const PAIR_ADVANCED = [
  ['beginPlace', 'BEGIN_PLACE'],
  ['longPlace', 'LONG_PLACE'],
  ['shortPlace', 'SHORT_PLACE'],
  ['beginRemove', 'BEGIN_REMOVE'],
  ['longRemove', 'LONG_REMOVE'],
  ['shortRemove', 'SHORT_REMOVE'],
  ['hedgeThres', 'HEDGE_THRES'],
  ['hedgeSizeRatio', 'HEDGE_SIZE_RATIO'],
] as const

const COLUMN_API: Record<string, string> = {
  priceRatio: 'price_ratio',
  tickSize: 'tick_size',
  avgSpreadAway: 'avg_spread_away',
  entrySpread: 'entry_spread',
  exitSpread: 'exit_spread',
  removeSpread: 'remove_spread',
  maxPairPosition: 'max_pair_position',
  hedgeTimeoutMillis: 'hedge_timeout_millis',
  cooldownMillis: 'cooldown_millis',
}

function parseJson(value: unknown): Record<string, unknown> {
  if (!value) return {}
  try { return JSON.parse(String(value)) as Record<string, unknown> } catch { return {} }
}

export default function PairConfigDialog({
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
  const [daily, setDaily] = useState<PairDailyState>({})
  const [fees, setFees] = useState<InstrumentFee[]>([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open || !strategyId) return
    setError('')
    apiGet<PairConfigData>(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`)
      .then((data) => {
        const advanced = parseJson(data.advanced_json)
        const next: Record<string, string> = {}
        for (const [key] of PAIR_COLUMNS) {
          const source = COLUMN_API[key] ?? key
          next[key] = data[source] == null ? '' : String(data[source])
        }
        for (const [key] of PAIR_ADVANCED) {
          next[key] = advanced[key] == null ? '' : String(advanced[key])
        }
        setValues(next)
        setDaily(data.dailyState ?? {})
        setFees(data.fees ?? [])
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载 PAIR 参数失败'))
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
      const body: Record<string, unknown> = {}
      for (const [key] of PAIR_COLUMNS) {
        body[key] = key === 'leg1' || key === 'leg2' ? values[key] : numeric(key)
      }
      const advanced: Record<string, number> = {}
      for (const [key] of PAIR_ADVANCED) advanced[key] = numeric(key)
      body.advanced = advanced
      await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, body)
      onSaved?.()
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存 PAIR 参数失败')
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
    <Dialog open={open} onClose={() => {
      if (window.confirm('关闭将丢失未保存的 PAIR 参数，确认关闭？')) onClose()
    }} fullWidth maxWidth="lg">
      <DialogTitle>PAIR 参数 · {strategyId}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 1.5 }}>{error}</Alert>}

        <Alert severity="info" sx={{ mb: 2 }}>
          这里只保存 PAIR 私有参数到 strategy_pair_configs。
          通用执行参数和通用风控参数不在这里，请使用「通用参数」入口。
        </Alert>

        {renderFields(PAIR_COLUMNS)}

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>PAIR 高级参数（advanced_json）</Typography>
        {renderFields(PAIR_ADVANCED)}

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>日状态（只读）</Typography>
        <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap>
          <Typography variant="body2">交易日 {daily.trade_date ?? '—'}</Typography>
          <Typography variant="body2">avgPx {daily.avg_px ?? '—'}</Typography>
          <Typography variant="body2">ytd1 {daily.ytd1 ?? 0}</Typography>
          <Typography variant="body2">today1 {daily.today1 ?? 0}</Typography>
          <Typography variant="body2">ytd2 {daily.ytd2 ?? 0}</Typography>
          <Typography variant="body2">px1 {daily.px1 ?? '—'}</Typography>
          <Typography variant="body2">px2 {daily.px2 ?? '—'}</Typography>
        </Stack>

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>两腿费用（instrument_fees，只读）</Typography>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>账户</TableCell><TableCell>合约</TableCell><TableCell>交易所</TableCell>
              <TableCell align="right">金额买</TableCell><TableCell align="right">金额卖</TableCell>
              <TableCell align="right">手数买</TableCell><TableCell align="right">手数卖</TableCell>
              <TableCell align="right">乘数</TableCell><TableCell align="right">昨结</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {fees.map((fee) => (
              <TableRow key={`${fee.account_id}:${fee.instrument_id}`}>
                <TableCell>{fee.account_id ?? '—'}</TableCell>
                <TableCell>{fee.instrument_id}</TableCell>
                <TableCell>{fee.exchange}</TableCell>
                <TableCell align="right">{fee.fee_money_buy}</TableCell>
                <TableCell align="right">{fee.fee_money_sell}</TableCell>
                <TableCell align="right">{fee.fee_volume_buy}</TableCell>
                <TableCell align="right">{fee.fee_volume_sell}</TableCell>
                <TableCell align="right">{fee.multiplier}</TableCell>
                <TableCell align="right">{fee.prev_settle}</TableCell>
              </TableRow>
            ))}
            {fees.length === 0 && (
              <TableRow><TableCell colSpan={9} align="center">未配置费用</TableCell></TableRow>
            )}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => {
          if (window.confirm('关闭将丢失未保存的 PAIR 参数，确认关闭？')) onClose()
        }} disabled={busy}>取消</Button>
        <Button variant="contained" onClick={() => void save()} disabled={busy}>保存 PAIR 参数</Button>
      </DialogActions>
    </Dialog>
  )
}
