import { useEffect, useMemo, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Divider,
  Drawer,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import VolSmileChart from '../components/VolSmileChart'
import { useMarketData } from '../hooks/useMarketData'
import { useVenues } from '../hooks/useVenues'
import { useRole } from '../hooks/useRole'

type Row = {
  strike: number
  callBid: number
  callAsk: number
  callIV: number
  callDelta: number
  callGamma: number
  callVega: number
  callOI: number
  callVol: number
  putBid: number
  putAsk: number
  putIV: number
  putDelta: number
  putGamma: number
  putVega: number
  putOI: number
  putVol: number
}

type Preview = {
  allowed: boolean
  reasons: string[]
  warnings: string[]
  requiresConfirmation: boolean
  notional: number
  margin: number
  available: number
}

const SPOT = 918.42

function buildRows(spot: number): Row[] {
  return [860, 880, 900, 910, 920, 930, 940, 960, 980, 1000].map((strike) => {
    const moneyness = (strike - spot) / spot
    const callMid = Math.max(spot - strike, 0) + 18 * Math.exp(-Math.abs(moneyness) * 18)
    const putMid = Math.max(strike - spot, 0) + 18 * Math.exp(-Math.abs(moneyness) * 18)
    const callIV = 0.185 + Math.max(moneyness, 0) * 0.20 + Math.max(-moneyness, 0) * 0.08
    const putIV = 0.185 + Math.max(-moneyness, 0) * 0.24 + Math.max(moneyness, 0) * 0.05
    const callDelta = Math.min(0.98, Math.max(0.02, 0.5 - moneyness * 5))
    const putDelta = callDelta - 1
    return {
      strike,
      callBid: callMid - 0.2,
      callAsk: callMid + 0.2,
      callIV,
      callDelta,
      callGamma: 0.08 * Math.exp(-Math.abs(moneyness) * 30),
      callVega: 7.5 * Math.exp(-Math.abs(moneyness) * 14),
      callOI: Math.round(1200 * Math.exp(-Math.abs(moneyness) * 12)),
      callVol: Math.round(240 * Math.exp(-Math.abs(moneyness) * 15)),
      putBid: putMid - 0.2,
      putAsk: putMid + 0.2,
      putIV,
      putDelta,
      putGamma: 0.08 * Math.exp(-Math.abs(moneyness) * 30),
      putVega: 7.5 * Math.exp(-Math.abs(moneyness) * 14),
      putOI: Math.round(1400 * Math.exp(-Math.abs(moneyness) * 11)),
      putVol: Math.round(260 * Math.exp(-Math.abs(moneyness) * 13)),
    }
  })
}

const fmt = (v: number) => v.toFixed(2)
const pct = (v: number) => `${(v * 100).toFixed(1)}%`

type Selected = {
  side: 'C' | 'P'
  strike: number
  instrument: string
  price: number
  action: 'B' | 'S'
}

type InstrumentOption = {
  id: string
  instrument_type: string
  active: boolean
}

export default function OptionChain() {
  const [expiry, setExpiry] = useState('202612')
  const [onlyTwoSided, setOnlyTwoSided] = useState(true)
  const [selected, setSelected] = useState<Selected | null>(null)
  const [qty, setQty] = useState('1')
  const [price, setPrice] = useState('')
  const [preview, setPreview] = useState<Preview | null>(null)
  const [result, setResult] = useState('')
  const [error, setError] = useState('')
  const [confirmText, setConfirmText] = useState('')

  const { ticks, connected, indicators } = useMarketData()
  const { venue, venues } = useVenues()
  const { canTrade, role } = useRole()
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const liveSpot = ticks['au2612']?.lastPrice ?? SPOT
  const allRows = useMemo(() => buildRows(liveSpot), [liveSpot])
  const atm = useMemo(() => allRows.reduce((best, row) =>
    Math.abs(row.strike - liveSpot) < Math.abs(best.strike - liveSpot) ? row : best, allRows[0]), [allRows, liveSpot])
  const rows = onlyTwoSided ? allRows.filter((row) => row.callBid > 0 && row.putBid > 0) : allRows
  const ivRank = indicators['iv_rank_au']?.value ?? 0
  const rr25 = indicators['rr25_au']?.value ?? 0
  const delta = indicators['delta_pf']?.value ?? 0
  const vega = indicators['vega_pf']?.value ?? 0
  const tradeable = useMemo(() => new Set(instruments.filter((item) => item.active && item.instrument_type === 'OPTION').map((item) => item.id)), [instruments])
  const tradeableRows = tradeable.size === 0 ? rows : rows.filter((row) => tradeable.has(`au2612C${row.strike}`) || tradeable.has(`au2612P${row.strike}`))

  useEffect(() => {
    void apiGet<InstrumentOption[]>('/api/v1/instruments').then(setInstruments).catch(() => setInstruments([]))
  }, [])

  const openOrder = (side: 'C' | 'P', row: Row, priceValue: number, action: 'B' | 'S') => {
    if (!canTrade) {
      setError(`当前角色 ${role} 无交易权限，仅可查看期权链`)
      return
    }
    const instrument = `au2612${side}${row.strike}`
    if (tradeable.size > 0 && !tradeable.has(instrument)) {
      setError(`${instrument} 未在品种配置中启用，不能下单`)
      return
    }
    setSelected({ side, strike: row.strike, instrument, price: priceValue, action })
    setPrice(priceValue.toFixed(2))
    setQty('1')
    setPreview(null)
    setResult('')
    setError('')
    setConfirmText('')
  }

  const runPreview = async () => {
    if (!selected) return
    setError('')
    try {
      const response = await apiPost<Preview>('/api/v1/manual/orders/preview', {
        accountId: 'TEST-001',
        instrumentId: selected.instrument,
        side: selected.action,
        offset: 'OPEN',
        exchange: venue,
        price: Number(price),
        qty: Number(qty),
      })
      setPreview(response)
      if (!response.allowed) setError(response.reasons.join('；'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '预检失败')
    }
  }

  const submit = async () => {
    if (!selected) return
    setError('')
    try {
      const response = await apiPost<{ clientOrderId: number; status: string }>('/api/v1/manual/orders', {
        accountId: 'TEST-001',
        instrumentId: selected.instrument,
        side: selected.action,
        offset: 'OPEN',
        exchange: venue,
        price: Number(price),
        qty: Number(qty),
        confirm: Boolean(preview?.requiresConfirmation) && confirmText === selected.instrument,
      })
      setResult(`订单 ${response.clientOrderId} · ${response.status}`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '下单失败')
    }
  }

  return (
    <Stack spacing={2} data-testid="option-chain-page">
      <Stack direction="row" justifyContent="space-between" alignItems="flex-end">
        <Box>
          <Typography variant="h5">期权链</Typography>
          <Typography variant="caption" color="text.secondary">
            au2612 · 标的 {liveSpot.toFixed(2)} · ATM {atm.strike} · 理论价/IV/Greeks/OI/成交量
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <TextField size="small" select label="到期" value={expiry}
            onChange={(e) => setExpiry(e.target.value)} sx={{ width: 120 }}>
            <MenuItem value="202612">2026-12</MenuItem>
            <MenuItem value="202703">2027-03</MenuItem>
          </TextField>
          <Chip
            label={onlyTwoSided ? '仅双边报价' : '全部档位'}
            color={onlyTwoSided ? 'success' : 'default'}
            onClick={() => setOnlyTwoSided((v) => !v)}
          />
          <Chip size="small" color={connected ? 'success' : 'default'} label={connected ? '行情实时' : '行情未连接'} />
        </Stack>
      </Stack>

      <Stack direction="row" spacing={1}>
        <Chip size="small" variant="outlined" label={`标的 ${liveSpot.toFixed(2)}`} />
        <Chip size="small" variant="outlined" label={`ATM ${atm.strike}`} />
        <Chip size="small" variant="outlined" label={`IV Rank ${ivRank}`} />
        <Chip size="small" variant="outlined" label={`25Δ RR ${rr25}`} />
        <Chip size="small" variant="outlined" label={`组合 Delta ${delta.toFixed(1)}`} />
        <Chip size="small" variant="outlined" label={`组合 Vega ${vega.toFixed(0)}`} />
        <Chip size="small" variant="outlined" label={`场所 ${venues.find((item) => item.id === venue)?.name ?? venue}`} />
      </Stack>

      <Alert severity="info">
        期权链价格 / IV / Greeks 为合成理论值，仅用于展示；只有品种配置中已启用的期权合约可以下单。
      </Alert>

      <Card variant="outlined">
        <CardContent sx={{ p: 0, '&:last-child': { pb: 0 } }}>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" data-testid="option-chain-table" sx={{ minWidth: 1500 }}>
              <TableHead>
                <TableRow>
                  <TableCell colSpan={8} align="center" sx={{ borderRight: 1, borderColor: 'divider' }}>
                    Call
                  </TableCell>
                  <TableCell align="center" sx={{ fontWeight: 700 }}>Strike</TableCell>
                  <TableCell colSpan={8} align="center" sx={{ borderLeft: 1, borderColor: 'divider' }}>
                    Put
                  </TableCell>
                </TableRow>
                <TableRow>
                  {['Bid', 'Ask', 'IV', 'Delta', 'Gamma', 'Vega', 'OI', 'Vol'].map((label) => (
                    <TableCell key={`c-${label}`} align="right">{label}</TableCell>
                  ))}
                  <TableCell align="center">K</TableCell>
                  {['Bid', 'Ask', 'IV', 'Delta', 'Gamma', 'Vega', 'OI', 'Vol'].map((label) => (
                    <TableCell key={`p-${label}`} align="right">{label}</TableCell>
                  ))}
                </TableRow>
              </TableHead>
              <TableBody>
                {tradeableRows.map((row) => {
                  const isAtm = row.strike === atm.strike
                  return (
                    <TableRow key={row.strike} hover sx={isAtm ? { bgcolor: 'action.selected' } : undefined}>
                      <TableCell align="right" sx={{ cursor: 'pointer', color: 'success.main' }}
                        onClick={() => openOrder('C', row, row.callBid, 'S')}>{fmt(row.callBid)}</TableCell>
                      <TableCell align="right" sx={{ cursor: 'pointer', color: 'success.main' }}
                        onClick={() => openOrder('C', row, row.callAsk, 'B')}>{fmt(row.callAsk)}</TableCell>
                      <TableCell align="right">{pct(row.callIV)}</TableCell>
                      <TableCell align="right">{row.callDelta.toFixed(2)}</TableCell>
                      <TableCell align="right">{row.callGamma.toFixed(3)}</TableCell>
                      <TableCell align="right">{row.callVega.toFixed(1)}</TableCell>
                      <TableCell align="right">{row.callOI}</TableCell>
                      <TableCell align="right">{row.callVol}</TableCell>
                      <TableCell align="center" sx={{ fontWeight: 700, borderLeft: 1, borderRight: 1, borderColor: 'divider' }}>
                        {row.strike}
                        {isAtm && <Chip size="small" color="primary" label="ATM" sx={{ ml: 0.5, height: 16, fontSize: 9 }} />}
                      </TableCell>
                      <TableCell align="right" sx={{ cursor: 'pointer', color: 'error.main' }}
                        onClick={() => openOrder('P', row, row.putBid, 'S')}>{fmt(row.putBid)}</TableCell>
                      <TableCell align="right" sx={{ cursor: 'pointer', color: 'error.main' }}
                        onClick={() => openOrder('P', row, row.putAsk, 'B')}>{fmt(row.putAsk)}</TableCell>
                      <TableCell align="right">{pct(row.putIV)}</TableCell>
                      <TableCell align="right">{row.putDelta.toFixed(2)}</TableCell>
                      <TableCell align="right">{row.putGamma.toFixed(3)}</TableCell>
                      <TableCell align="right">{row.putVega.toFixed(1)}</TableCell>
                      <TableCell align="right">{row.putOI}</TableCell>
                      <TableCell align="right">{row.putVol}</TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </Box>
          <Typography variant="caption" color="text.secondary" sx={{ p: 1.2, display: 'block' }}>
            点击 Bid/Ask 打开快捷下单 · 默认 ATM 高亮 · 红涨绿跌，买卖颜色与涨跌颜色分离
          </Typography>
        </CardContent>
      </Card>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>波动率微笑</Typography>
            <VolSmileChart data={rows} />
          </CardContent>
        </Card>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>偏斜与期限</Typography>
            <Stack spacing={1}>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">ATM IV</Typography>
                <Typography variant="body2">{pct(atm.callIV)}</Typography>
              </Stack>
              <Stack direction="row" justifyContent="space-between">
                <Typography variant="body2">25Δ Risk Reversal</Typography>
                <Typography variant="body2">{rr25} vol pt</Typography>
              </Stack>
              <Divider />
              <Typography variant="caption" color="text.secondary">
                报价状态：双边 · 未穿价 · 库存偏置 -0.02
              </Typography>
            </Stack>
          </CardContent>
        </Card>
      </Box>

      <Drawer anchor="right" open={Boolean(selected)} onClose={() => setSelected(null)}>
        <Box sx={{ width: 380, p: 3 }} data-testid="quick-order-drawer">
          <Typography variant="h6">快捷下单</Typography>
          <Typography variant="caption" color="text.secondary">
            {selected?.instrument} · {selected?.side === 'C' ? 'Call' : 'Put'} · K {selected?.strike} · {selected?.action === 'B' ? '买入' : '卖出'} · {venues.find((item) => item.id === venue)?.name ?? venue}
          </Typography>
          <Stack spacing={2} sx={{ mt: 2 }}>
            <TextField size="small" select label="方向" value={selected?.action ?? 'B'}
              onChange={(e) => setSelected((current) => current ? { ...current, action: e.target.value as 'B' | 'S' } : current)}>
              <MenuItem value="B">买入</MenuItem>
              <MenuItem value="S">卖出</MenuItem>
            </TextField>
            <TextField size="small" label="价格" value={price} onChange={(e) => setPrice(e.target.value)} />
            <TextField size="small" label="数量" value={qty} onChange={(e) => setQty(e.target.value)} />
            <Button variant="outlined" onClick={() => void runPreview()}>风控预检</Button>
            {preview && (
              <Stack spacing={0.5}>
                <Typography variant="body2">名义金额 {preview.notional.toLocaleString('zh-CN')}</Typography>
                <Typography variant="body2">预计保证金 {preview.margin.toLocaleString('zh-CN')}</Typography>
                <Typography variant="body2">可用 {preview.available.toLocaleString('zh-CN')}</Typography>
                <Chip size="small" color={preview.allowed ? 'success' : 'error'}
                  label={preview.allowed ? '风控通过' : '风控拒绝'} />
              </Stack>
            )}
            {preview?.requiresConfirmation && (
              <TextField size="small" label={`输入 ${selected?.instrument} 确认`}
                value={confirmText} onChange={(e) => setConfirmText(e.target.value)} />
            )}
            {!canTrade && <Alert severity="warning">当前角色 {role} 无交易权限，仅可查看。</Alert>}
            {error && <Alert severity="error">{error}</Alert>}
            {result && <Alert severity="success">{result}</Alert>}
            <Button variant="contained" onClick={() => void submit()}
              disabled={!canTrade || Boolean(preview && !preview.allowed)}>提交</Button>
          </Stack>
        </Box>
      </Drawer>
    </Stack>
  )
}
