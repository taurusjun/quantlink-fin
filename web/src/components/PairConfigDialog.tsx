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

type PairConfig = Record<string, string | number | null>

type PairDailyState = {
  trade_date?: string
  avg_px?: number
  ytd1?: number
  today1?: number
  ytd2?: number
  px1?: number
  px2?: number
  max_pnl?: number
  pnl?: number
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

type PairConfigData = PairConfig & {
  advanced_json?: string
  dailyState?: PairDailyState
  fees?: InstrumentFee[]
}

const ADVANCED_FIELDS = [
  ['beginPlace', 'BEGIN_PLACE'],
  ['longPlace', 'LONG_PLACE'],
  ['shortPlace', 'SHORT_PLACE'],
  ['beginRemove', 'BEGIN_REMOVE'],
  ['longRemove', 'LONG_REMOVE'],
  ['shortRemove', 'SHORT_REMOVE'],
  ['hedgeThres', 'HEDGE_THRES'],
  ['hedgeSizeRatio', 'HEDGE_SIZE_RATIO'],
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
] as const

const API_KEYS: Record<string, string> = {
  priceRatio: 'price_ratio',
  tickSize: 'tick_size',
  avgSpreadAway: 'avg_spread_away',
  entrySpread: 'entry_spread',
  exitSpread: 'exit_spread',
  removeSpread: 'remove_spread',
  orderQty: 'order_qty',
  maxPairPosition: 'max_pair_position',
  slopTicks: 'slop_ticks',
  hedgeTimeoutMillis: 'hedge_timeout_millis',
  cooldownMillis: 'cooldown_millis',
  maxOpenOrders: 'max_open_orders',
  maxLoss: 'max_loss',
  upnlLoss: 'upnl_loss',
  stopLoss: 'stop_loss',
}

const FIELDS = [
  ['leg1', '腿1 合约'],
  ['leg2', '腿2 合约'],
  ['priceRatio', '价格比例'],
  ['tickSize', '最小变动'],
  ['alpha', 'EWMA alpha'],
  ['avgSpreadAway', 'AVG_SPREAD_AWAY'],
  ['entrySpread', '入场价差'],
  ['exitSpread', '出场价差'],
  ['removeSpread', '撤单价差'],
  ['orderQty', '下单数量'],
  ['maxPairPosition', '最大价差持仓'],
  ['slopTicks', '对冲滑点 tick'],
  ['hedgeTimeoutMillis', '对冲超时 ms'],
  ['cooldownMillis', '冷却 ms'],
  ['maxOpenOrders', '最大挂单'],
  ['maxLoss', 'MAX_LOSS'],
  ['upnlLoss', 'UPNL_LOSS'],
  ['stopLoss', 'STOP_LOSS'],
] as const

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
  const [form, setForm] = useState<Record<string, string>>({})
  const [advanced, setAdvanced] = useState<Record<string, string>>({})
  const [daily, setDaily] = useState<PairDailyState>({})
  const [fees, setFees] = useState<InstrumentFee[]>([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open || !strategyId) return
    setError('')
    apiGet<PairConfigData>(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`)
      .then((data) => {
        const next: Record<string, string> = {}
        for (const [key] of FIELDS) {
          const source = API_KEYS[key] ?? key
          next[key] = data[source] == null ? '' : String(data[source])
        }
        next.closeoutTime = data.closeout_time == null ? '' : String(data.closeout_time)
        next.aggressiveFlatTime = data.aggressive_flat_time == null ? '' : String(data.aggressive_flat_time)
        setForm(next)
        const common = (data.common ?? {}) as Record<string, unknown>
        let advancedData: Record<string, unknown> = {}
        try {
          advancedData = common.advanced_json
            ? JSON.parse(String(common.advanced_json))
            : (data.advanced_json ? JSON.parse(String(data.advanced_json)) : {})
        } catch { advancedData = {} }
        if (common.size != null) next.orderQty = String(common.size)
        if (common.maxOpenOrders != null) next.maxOpenOrders = String(common.maxOpenOrders)
        if (common.maxLoss != null) next.maxLoss = String(common.maxLoss)
        if (common.upnlLoss != null) next.upnlLoss = String(common.upnlLoss)
        if (common.stopLoss != null) next.stopLoss = String(common.stopLoss)
        if (common.closeout_time != null) next.closeoutTime = String(common.closeout_time)
        if (common.aggressive_flat_time != null) next.aggressiveFlatTime = String(common.aggressive_flat_time)
        const nextAdvanced: Record<string, string> = {}
        for (const [key] of ADVANCED_FIELDS) {
          nextAdvanced[key] = advancedData[key] == null ? '' : String(advancedData[key])
        }
        setAdvanced(nextAdvanced)
        setDaily(data.dailyState ?? {})
        setFees(data.fees ?? [])
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载 PAIR 参数失败'))
  }, [open, strategyId])

  const setField = (key: string, value: string) => {
    setForm((current) => ({ ...current, [key]: value }))
  }

  const save = async () => {
    setBusy(true)
    setError('')
    try {
      const body: Record<string, unknown> = {}
      for (const [key] of FIELDS) body[key] = form[key]
      body.closeoutTime = form.closeoutTime || null
      body.aggressiveFlatTime = form.aggressiveFlatTime || null
      await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, body)
      const advancedPayload: Record<string, unknown> = {}
      for (const [key] of ADVANCED_FIELDS) {
        const value = advanced[key]
        advancedPayload[key] = value == null || value === '' ? null : Number(value)
      }
      await apiPut(`/api/v1/strategies/${encodeURIComponent(strategyId)}/common-config`, {
        size: Number(form.orderQty) || 1,
        maxSize: Number(advanced.maxSize) || 16,
        bidSize: Number(advanced.bidSize) || 4,
        askSize: Number(advanced.askSize) || 4,
        bidMaxSize: Number(advanced.bidMaxSize) || 32,
        askMaxSize: Number(advanced.askMaxSize) || 32,
        maxQuoteLevel: Number(advanced.maxQuoteLevel) || 3,
        supportingOrders: Number(advanced.supportingOrders) || 2,
        maxOrders: Number(advanced.maxOrders) || 2,
        maxTradedQty: Number(advanced.maxTradedQty) || 0,
        crossValue: Number(advanced.cross) || 3,
        slopTicks: Number(advanced.slopTicks) || Number(form.slopTicks) || 0.5,
        maxOpenOrders: Number(form.maxOpenOrders) || 2,
        maxLoss: Number(form.maxLoss) || 0,
        upnlLoss: Number(form.upnlLoss) || 0,
        stopLoss: Number(form.stopLoss) || 0,
        closeoutTime: form.closeoutTime || null,
        aggressiveFlatTime: form.aggressiveFlatTime || null,
        advanced: advancedPayload,
      })
      onSaved?.()
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存 PAIR 参数失败')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>PAIR 参数 · {strategyId}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 1.5 }}>{error}</Alert>}
        <Typography variant="subtitle2" sx={{ mt: 1, mb: 1 }}>完整 PAIR 参数</Typography>
        <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(4, minmax(0, 1fr))', gap: 1.2 }}>
          {FIELDS.map(([key, label]) => (
            <TextField key={key} size="small" label={label} value={form[key] ?? ''}
              onChange={(event) => setField(key, event.target.value)} />
          ))}
          {ADVANCED_FIELDS.map(([key, label]) => (
            <TextField key={key} size="small" label={label} value={advanced[key] ?? ''}
              onChange={(event) => setAdvanced((current) => ({ ...current, [key]: event.target.value }))} />
          ))}
          <TextField size="small" label="收盘停止时间" placeholder="14:57"
            value={form.closeoutTime ?? ''} onChange={(event) => setField('closeoutTime', event.target.value)} />
          <TextField size="small" label="强制平仓时间" placeholder="14:59"
            value={form.aggressiveFlatTime ?? ''} onChange={(event) => setField('aggressiveFlatTime', event.target.value)} />
        </Box>

        <Divider sx={{ my: 2 }} />
        <Typography variant="subtitle2" sx={{ mb: 1 }}>日状态（数据库只读）</Typography>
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
        <Typography variant="subtitle2" sx={{ mb: 1 }}>两腿费用（instrument_fees）</Typography>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>账户</TableCell>
              <TableCell>合约</TableCell>
              <TableCell>交易所</TableCell>
              <TableCell align="right">买手续费</TableCell>
              <TableCell align="right">卖手续费</TableCell>
              <TableCell align="right">乘数</TableCell>
              <TableCell align="right">昨结</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {fees.map((fee) => (
              <TableRow key={fee.instrument_id}>
                <TableCell>{fee.account_id ?? '—'}</TableCell>
                <TableCell>{fee.instrument_id}</TableCell>
                <TableCell>{fee.exchange}</TableCell>
                <TableCell align="right">{fee.fee_money_buy}/{fee.fee_volume_buy}</TableCell>
                <TableCell align="right">{fee.fee_money_sell}/{fee.fee_volume_sell}</TableCell>
                <TableCell align="right">{fee.multiplier}</TableCell>
                <TableCell align="right">{fee.prev_settle}</TableCell>
              </TableRow>
            ))}
            {fees.length === 0 && (
              <TableRow><TableCell colSpan={7} align="center">未配置费用</TableCell></TableRow>
            )}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={busy}>取消</Button>
        <Button variant="contained" onClick={() => void save()} disabled={busy}>保存参数</Button>
      </DialogActions>
    </Dialog>
  )
}
