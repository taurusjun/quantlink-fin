import { useEffect, useMemo, useRef, useState } from 'react'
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
import { useMarketData } from '../hooks/useMarketData'
import { useVenues } from '../hooks/useVenues'
import { useRole } from '../hooks/useRole'
import { tokens } from '../theme/tokens'

type Row = {
  strike: number
  callInstrument: string
  putInstrument: string
  callBid: number
  callAsk: number
  callIV: number | null
  callDelta: number | null
  callGamma: number | null
  callVega: number | null
  callOI: number | null
  callVol: number | null
  putBid: number
  putAsk: number
  putIV: number | null
  putDelta: number | null
  putGamma: number | null
  putVega: number | null
  putOI: number | null
  putVol: number | null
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

const fmt = (v: number) => v > 0 ? v.toFixed(2) : '—'
const pct = (v: number | null) => v == null ? '—' : `${(v * 100).toFixed(1)}%`
const num = (v: number | null, digits: number) => v == null ? '—' : v.toFixed(digits)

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
  underlying_id?: string | null
  expiry?: number | null
  strike?: number | null
  call_put?: string | null
}

export default function OptionChain() {
  const [expiry, setExpiry] = useState('')
  const [underlying, setUnderlying] = useState('au2612')
  const [onlyTwoSided, setOnlyTwoSided] = useState(false)
  const [selected, setSelected] = useState<Selected | null>(null)
  const [qty, setQty] = useState('1')
  const [price, setPrice] = useState('')
  const [preview, setPreview] = useState<Preview | null>(null)
  const [result, setResult] = useState('')
  const [error, setError] = useState('')
  const [confirmText, setConfirmText] = useState('')
  const [busy, setBusy] = useState(false)
  const [previewKey, setPreviewKey] = useState('')
  const submitLock = useRef(false)

  const { ticks, connected, indicators } = useMarketData()
  const { venue, venues } = useVenues()
  const { canTrade, role } = useRole()
  const accountId = venues.find((item) => item.id === venue)?.accountId ?? ''
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const [chainRows, setChainRows] = useState<Row[]>([])

  const optionInstruments = useMemo(
    () => instruments.filter((item) => item.instrument_type === 'OPTION'),
    [instruments])
  const underlyings = useMemo(
    () => Array.from(new Set(optionInstruments.map((item) => item.underlying_id).filter(Boolean) as string[])),
    [optionInstruments])
  const expiries = useMemo(
    () => Array.from(new Set(optionInstruments
      .filter((item) => item.underlying_id === underlying && item.expiry != null)
      .map((item) => String(item.expiry))))
      .sort(),
    [optionInstruments, underlying])

  useEffect(() => {
    void apiGet<InstrumentOption[]>('/api/v1/instruments')
      .then((rows) => {
        setInstruments(rows)
        setError('')
      })
      .catch((ex) => {
        setInstruments([])
        setError(ex instanceof Error ? ex.message : '品种/期权链数据加载失败')
      })
  }, [])

  useEffect(() => {
    if (underlyings.length > 0 && !underlyings.includes(underlying)) {
      setUnderlying(underlyings[0])
    }
  }, [underlyings, underlying])

  useEffect(() => {
    if (expiries.length > 0 && !expiries.includes(expiry)) {
      setExpiry(expiries[0])
    }
  }, [expiries, expiry])

  const liveSpot = ticks[underlying]?.lastPrice ?? 0
  useEffect(() => {
    if (!underlying || !expiry) {
      setChainRows([])
      return
    }
    let cancelled = false
    const load = () => {
      void apiGet<Row[]>(`/api/v1/option-chain?underlying=${encodeURIComponent(underlying)}&expiry=${expiry}`)
        .then((rows) => {
          if (cancelled) return
          setChainRows(rows)
        })
        .catch((ex) => {
          if (cancelled) return
          setChainRows([])
          setError(ex instanceof Error ? ex.message : '期权链加载失败')
        })
    }
    load()
    const timer = window.setInterval(load, 2000)
    return () => {
      cancelled = true
      window.clearInterval(timer)
    }
  }, [underlying, expiry])

  const allRows = chainRows

  const atm = useMemo(() => {
    if (allRows.length === 0 || liveSpot <= 0) return null
    return allRows.reduce((best, row) =>
      Math.abs(row.strike - liveSpot) < Math.abs(best.strike - liveSpot) ? row : best, allRows[0])
  }, [allRows, liveSpot])
  const rows = onlyTwoSided
    ? allRows.filter((row) => row.callBid > 0 && row.putBid > 0)
    : allRows
  const ivRank = indicators['iv_rank_au']?.value ?? null
  const rr25 = indicators['rr25_au']?.value ?? null
  const delta = indicators['delta_pf']?.value ?? null
  const vega = indicators['vega_pf']?.value ?? null
  const tradeable = useMemo(() => new Set(optionInstruments
    .filter((item) => item.active)
    .map((item) => item.id)), [optionInstruments])

  const openOrder = (side: 'C' | 'P', row: Row, priceValue: number, action: 'B' | 'S') => {
    if (!canTrade) {
      setError(`当前角色 ${role} 无交易权限，仅可查看期权链`)
      return
    }
    const instrument = side === 'C' ? row.callInstrument : row.putInstrument
    if (!instrument) {
      setError(`${side === 'C' ? 'Call' : 'Put'} K${row.strike} 没有真实合约，不能下单`)
      return
    }
    if (!tradeable.has(instrument)) {
      setError(`${instrument} 未在品种配置中启用，不能下单`)
      return
    }
    if (!(priceValue > 0)) {
      setError(`${instrument} 没有实时双边报价，不能下单`)
      return
    }
    setSelected({ side, strike: row.strike, instrument, price: priceValue, action })
    setPrice(priceValue.toFixed(2))
    setQty('1')
    setPreview(null)
    setPreviewKey('')
    setResult('')
    setError('')
    setConfirmText('')
  }

  const currentPreviewKey = selected
    ? `${selected.instrument}|${selected.action}|${price}|${qty}`
    : ''

  const resetPreview = () => {
    setPreview(null)
    setPreviewKey('')
    setConfirmText('')
  }

  const runPreview = async () => {
    if (!selected || busy) return
    if (!accountId) {
      setError('当前场所没有绑定账户，禁止下单')
      return
    }
    setError('')
    setBusy(true)
    try {
      const key = currentPreviewKey
      const response = await apiPost<Preview>('/api/v1/manual/orders/preview', {
        accountId,
        instrumentId: selected.instrument,
        side: selected.action,
        offset: 'OPEN',
        exchange: venue,
        price: Number(price),
        qty: Number(qty),
      })
      setPreview(response)
      setPreviewKey(key)
      if (!response.allowed) setError(response.reasons.join('；'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '预检失败')
    } finally {
      setBusy(false)
    }
  }

  const submit = async () => {
    if (!selected || busy || submitLock.current) return
    submitLock.current = true
    if (!preview || previewKey !== currentPreviewKey || !preview.allowed) {
      setError('价格/数量/方向已变化或尚未预检，请重新预检')
      return
    }
    if (!accountId) {
      setError('当前场所没有绑定账户，禁止下单')
      return
    }
    setError('')
    setBusy(true)
    try {
      const response = await apiPost<{ clientOrderId: number; status: string }>('/api/v1/manual/orders', {
        accountId,
        instrumentId: selected.instrument,
        side: selected.action,
        offset: 'OPEN',
        exchange: venue,
        price: Number(price),
        qty: Number(qty),
        confirm: Boolean(preview?.requiresConfirmation) && confirmText === selected.instrument,
      })
      setResult(`订单 ${response.clientOrderId} · ${response.status}`)
      resetPreview()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '下单失败')
    } finally {
      submitLock.current = false
      setBusy(false)
    }
  }

  return (
    <Stack spacing={2} data-testid="option-chain-page">
      <Stack direction="row" justifyContent="space-between" alignItems="flex-end">
        <Box>
          <Typography variant="h5">期权链</Typography>
          <Typography variant="caption" color="text.secondary">
            {underlying} · 到期 {expiry || '—'} · 标的 {liveSpot > 0 ? liveSpot.toFixed(2) : '—'}
            · ATM {atm ? atm.strike : '—'} · 真实合约/行情
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <TextField size="small" select label="标的" value={underlying}
            onChange={(e) => setUnderlying(e.target.value)} sx={{ width: 140 }}>
            {underlyings.length === 0 && <MenuItem value={underlying} disabled>无期权标的</MenuItem>}
            {underlyings.map((item) => <MenuItem key={item} value={item}>{item}</MenuItem>)}
          </TextField>
          <TextField size="small" select label="到期" value={expiry}
            onChange={(e) => setExpiry(e.target.value)} sx={{ width: 120 }}>
            {expiries.length === 0 && <MenuItem value="" disabled>无到期</MenuItem>}
            {expiries.map((item) => <MenuItem key={item} value={item}>{item}</MenuItem>)}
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
        <Chip size="small" variant="outlined" label={`ATM ${atm ? atm.strike : '—'}`} />
        <Chip size="small" variant="outlined" label={`IV Rank ${ivRank == null ? '—' : Number(ivRank).toFixed(1)}`} />
        <Chip size="small" variant="outlined" label={`25Δ RR ${rr25 == null ? '—' : Number(rr25).toFixed(2)}`} />
        <Chip size="small" variant="outlined" label={`组合 Delta ${delta == null ? '—' : delta.toFixed(1)}`} />
        <Chip size="small" variant="outlined" label={`组合 Vega ${vega == null ? '—' : vega.toFixed(0)}`} />
        <Chip size="small" variant="outlined" label={`场所 ${venues.find((item) => item.id === venue)?.name ?? venue}`} />
      </Stack>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
      {!error && allRows.length === 0 && (
        <Alert severity="warning">当前标的/到期没有真实期权合约数据。</Alert>
      )}
      {allRows.length > 0 && (
        <Alert severity="info">
          价格来自实时行情；IV/Greeks/OI/成交量数据源未接入时显示 —，不会生成合成值。
        </Alert>
      )}

      <Card variant="outlined">
        <CardContent sx={{ p: 0, '&:last-child': { pb: 0 } }}>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" data-testid="option-chain-table" sx={{ minWidth: { xs: 980, lg: 1100 } }}>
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
                    <TableCell key={`c-${label}`} align="right" sx={label === 'OI' || label === 'Vol' ? { display: { xs: 'none', xl: 'table-cell' } } : undefined}>{label}</TableCell>
                  ))}
                  <TableCell align="center" sx={{ position: 'sticky', left: 0, zIndex: 4, bgcolor: 'background.paper' }}>K</TableCell>
                  {['Bid', 'Ask', 'IV', 'Delta', 'Gamma', 'Vega', 'OI', 'Vol'].map((label) => (
                    <TableCell key={`p-${label}`} align="right" sx={label === 'OI' || label === 'Vol' ? { display: { xs: 'none', xl: 'table-cell' } } : undefined}>{label}</TableCell>
                  ))}
                </TableRow>
              </TableHead>
              <TableBody>
                {rows.map((row) => {
                  const isAtm = atm?.strike === row.strike
                  return (
                    <TableRow key={row.strike} hover sx={isAtm ? { bgcolor: 'action.selected' } : undefined}>
                      <TableCell align="right" aria-disabled={row.callBid <= 0}
                        sx={{ cursor: row.callBid > 0 ? 'pointer' : 'default', color: row.callBid > 0 ? tokens.sideBuy : 'text.disabled' }}
                        onClick={() => row.callBid > 0 && openOrder('C', row, row.callBid, 'S')}>{fmt(row.callBid)}</TableCell>
                      <TableCell align="right" aria-disabled={row.callAsk <= 0}
                        sx={{ cursor: row.callAsk > 0 ? 'pointer' : 'default', color: row.callAsk > 0 ? tokens.sideBuy : 'text.disabled' }}
                        onClick={() => row.callAsk > 0 && openOrder('C', row, row.callAsk, 'B')}>{fmt(row.callAsk)}</TableCell>
                      <TableCell align="right">{pct(row.callIV)}</TableCell>
                      <TableCell align="right">{num(row.callDelta, 2)}</TableCell>
                      <TableCell align="right">{num(row.callGamma, 3)}</TableCell>
                      <TableCell align="right">{num(row.callVega, 1)}</TableCell>
                      <TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>{row.callOI ?? '—'}</TableCell>
                      <TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>{row.callVol ?? '—'}</TableCell>
                      <TableCell align="center" sx={{ fontWeight: 700, borderLeft: 1, borderRight: 1, borderColor: 'divider', position: 'sticky', left: 0, zIndex: 3, bgcolor: 'background.paper' }}>
                        {row.strike}
                        {isAtm && <Chip size="small" color="primary" label="ATM" sx={{ ml: 0.5, height: 16, fontSize: 9 }} />}
                      </TableCell>
                      <TableCell align="right" aria-disabled={row.putBid <= 0}
                        sx={{ cursor: row.putBid > 0 ? 'pointer' : 'default', color: row.putBid > 0 ? tokens.sideSell : 'text.disabled' }}
                        onClick={() => row.putBid > 0 && openOrder('P', row, row.putBid, 'S')}>{fmt(row.putBid)}</TableCell>
                      <TableCell align="right" aria-disabled={row.putAsk <= 0}
                        sx={{ cursor: row.putAsk > 0 ? 'pointer' : 'default', color: row.putAsk > 0 ? tokens.sideSell : 'text.disabled' }}
                        onClick={() => row.putAsk > 0 && openOrder('P', row, row.putAsk, 'B')}>{fmt(row.putAsk)}</TableCell>
                      <TableCell align="right">{pct(row.putIV)}</TableCell>
                      <TableCell align="right">{num(row.putDelta, 2)}</TableCell>
                      <TableCell align="right">{num(row.putGamma, 3)}</TableCell>
                      <TableCell align="right">{num(row.putVega, 1)}</TableCell>
                      <TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>{row.putOI ?? '—'}</TableCell>
                      <TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>{row.putVol ?? '—'}</TableCell>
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

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>偏斜与期限</Typography>
          <Stack spacing={1}>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">ATM IV</Typography>
              <Typography variant="body2">{atm ? pct(atm.callIV) : '—'}</Typography>
            </Stack>
            <Stack direction="row" justifyContent="space-between">
              <Typography variant="body2">25Δ Risk Reversal</Typography>
              <Typography variant="body2">{rr25 == null ? '—' : `${rr25} vol pt`}</Typography>
            </Stack>
            <Divider />
            <Typography variant="caption" color="text.secondary">
              IV/Greeks 数据源未接入时保持空值，不使用合成理论值。
            </Typography>
          </Stack>
        </CardContent>
      </Card>

      <Drawer anchor="right" open={Boolean(selected)} onClose={() => setSelected(null)}
        PaperProps={{ sx: { top: 56 } }}>
        <Box sx={{ width: 380, p: 3 }} data-testid="quick-order-drawer">
          <Typography variant="h6">快捷下单</Typography>
          <Typography variant="caption" color="text.secondary">
            {selected?.instrument} · {selected?.side === 'C' ? 'Call' : 'Put'} · K {selected?.strike} · {selected?.action === 'B' ? '买入' : '卖出'} · {venues.find((item) => item.id === venue)?.name ?? venue}
          </Typography>
          <Stack spacing={2} sx={{ mt: 2 }}>
            <TextField size="small" select label="方向" value={selected?.action ?? 'B'}
              onChange={(e) => {
                setSelected((current) => current ? { ...current, action: e.target.value as 'B' | 'S' } : current)
                resetPreview()
              }}>
              <MenuItem value="B">买入</MenuItem>
              <MenuItem value="S">卖出</MenuItem>
            </TextField>
            <TextField size="small" label="价格" value={price}
              onChange={(e) => { setPrice(e.target.value); resetPreview() }} />
            <TextField size="small" label="数量" value={qty}
              onChange={(e) => { setQty(e.target.value); resetPreview() }} />
            <Button variant="outlined" disabled={busy} onClick={() => void runPreview()}>
              {busy ? '预检中…' : '风控预检'}
            </Button>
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
            {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}
            {result && <Alert severity="success">{result}</Alert>}
            <Button variant="contained" onClick={() => void submit()}
              disabled={!canTrade || busy || !preview || previewKey !== currentPreviewKey
                || !preview.allowed}>提交</Button>
          </Stack>
        </Box>
      </Drawer>
    </Stack>
  )
}
