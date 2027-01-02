import { useEffect, useRef, useState } from 'react'
import { apiGet } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import { scopedTickKey, useMarketData } from '../hooks/useMarketData'
import DataTable from '../components/DataTable'
import {
  Alert, Box, Card, CardContent, MenuItem, Stack, TableBody, TableCell,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material'

type Row = {
  strike: number
  expiryDate: string
  daysToExpiry: number
  callInstrument: string
  putInstrument: string
  callBid: number | null
  callAsk: number | null
  callIV: number | null
  callDelta: number | null
  callGamma: number | null
  callVega: number | null
  callTheta: number | null
  callOI: number | null
  callVol: number | null
  callAgeMs: number | null
  callTheoretical: number | null
  putBid: number | null
  putAsk: number | null
  putIV: number | null
  putDelta: number | null
  putGamma: number | null
  putVega: number | null
  putTheta: number | null
  putOI: number | null
  putVol: number | null
  putAgeMs: number | null
  putTheoretical: number | null
}

type Greek = 'Delta' | 'Gamma' | 'Vega' | 'Theta'

const num = (value: number | null, digits = 3) =>
  value == null || !Number.isFinite(value) ? 'N/A' : value.toFixed(digits)

const quote = (bid: number | null, ask: number | null) =>
  bid == null || ask == null ? 'N/A' : `${bid.toFixed(3)} / ${ask.toFixed(3)}`

const oiVol = (oi: number | null, volume: number | null) =>
  oi == null && volume == null ? 'N/A' : `${oi == null ? '-' : Math.round(oi)} / ${volume ?? '-'}`

const age = (value: number | null) => value == null ? 'N/A' : `${(value / 1000).toFixed(0)}s`

const greekValue = (row: Row, side: 'call' | 'put', greek: Greek) =>
  row[`${side}${greek}` as keyof Row] as number | null

const ageColor = (value: number | null) => {
  if (value == null) return 'text.disabled'
  if (value > 3000) return 'error.main'
  if (value > 1000) return 'warning.main'
  return 'text.secondary'
}

export default function OptionChainV2() {
  const [underlying, setUnderlying] = useState('au2612')
  const [expiry, setExpiry] = useState('202612')
  const [counterpartyId, setCounterpartyId] = useState('')
  const [venues, setVenues] = useState<string[]>([])
  const [exchange, setExchange] = useState('SHFE')
  const [greek, setGreek] = useState<Greek>('Delta')
  const [rows, setRows] = useState<Row[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [tickRefresh, setTickRefresh] = useState(0)
  const { ticks } = useMarketData()
  const lastChainRefresh = useRef(0)
  const spotTick = counterpartyId
    ? ticks[scopedTickKey(counterpartyId, exchange, underlying)] : undefined
  useEffect(() => {
    if (!spotTick?.timestampMs) return
    const now = Date.now()
    if (now - lastChainRefresh.current < 1000) return
    lastChainRefresh.current = now
    setTickRefresh((n) => n + 1)
  }, [spotTick?.timestampMs])
  useEffect(() => {
    lastChainRefresh.current = 0
  }, [counterpartyId, exchange, underlying, expiry])

  useEffect(() => {
    apiGet<Array<{ venue_id: string; status: string }>>('/api/v1/execution/contexts')
      .then((rows) => {
        const ids = [...new Set(rows.filter((row) => row.status === 'RUNNING')
          .map((row) => row.venue_id).filter(Boolean))].sort()
        setVenues(ids)
        setCounterpartyId((current) => current && ids.includes(current) ? current : (ids[0] ?? ''))
      })
      .catch(() => setVenues([]))
  }, [])

  useEffect(() => {
    let cancelled = false
    if (!counterpartyId) return () => { cancelled = true }
    setLoading(true)
    setError('')
    const timer = window.setTimeout(() => {
      apiGet<Row[]>(`/api/v1/option-chain?underlying=${encodeURIComponent(underlying)}&expiry=${encodeURIComponent(expiry)}&counterpartyId=${encodeURIComponent(counterpartyId)}&exchange=${encodeURIComponent(exchange)}`)
        .then((data) => { if (!cancelled) setRows(data) })
        .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '期权链加载失败') })
        .finally(() => { if (!cancelled) setLoading(false) })
    }, 200)
    return () => { cancelled = true; window.clearTimeout(timer) }
  }, [underlying, expiry, counterpartyId, exchange, tickRefresh])

  const expiryDate = rows[0]?.expiryDate
  const daysToExpiry = rows[0]?.daysToExpiry
  const quotedStrikes = rows.filter((row) => row.callBid != null || row.putBid != null).length

  return (
    <Box data-testid="option-chain-page">
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <Box sx={{ flex: 1 }}>
          <Typography variant="h5">期权链</Typography>
          <Typography variant="body2" color="text.secondary">
            按标的/到期月/柜台读取 scoped 实时行情；无报价显示 N/A，不做全局合约 fallback。
          </Typography>
        </Box>
        <TextField size="small" label="标的" value={underlying}
          onChange={(event) => setUnderlying(event.target.value)} sx={{ width: 140 }} />
        <TextField size="small" label="到期月" value={expiry}
          onChange={(event) => setExpiry(event.target.value)} sx={{ width: 120 }} />
        <TextField select size="small" label="柜台" value={counterpartyId}
          onChange={(event) => setCounterpartyId(event.target.value)} sx={{ width: 170 }}>
          {venues.map((venue) => (
            <MenuItem key={venue} value={venue}>{venue}</MenuItem>
          ))}
        </TextField>
        <TextField size="small" label="交易所" value={exchange}
          onChange={(event) => setExchange(event.target.value)} sx={{ width: 100 }} />
        <TextField select size="small" label="Greeks" value={greek}
          onChange={(event) => setGreek(event.target.value as Greek)} sx={{ width: 110 }}>
          <MenuItem value="Delta">Delta</MenuItem>
          <MenuItem value="Gamma">Gamma</MenuItem>
          <MenuItem value="Vega">Vega</MenuItem>
          <MenuItem value="Theta">Theta</MenuItem>
        </TextField>
      </Stack>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {!loading && rows.length > 0 && quotedStrikes === 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          当前柜台 {counterpartyId} 没有期权报价；请切换柜台或检查该 venue 的行情/ORS 状态。
        </Alert>
      )}
      {!loading && rows.length > 0 && (
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
          {counterpartyId} · {underlying} · {expiry} · 有报价行权价 {quotedStrikes}/{rows.length}
        </Typography>
      )}
      {loading ? <PageSkeleton /> : (
        <Card variant="outlined">
          <CardContent sx={{ pb: 0 }}>
            <Typography variant="caption" color="text.secondary">
              {underlying} · {expiry} · {rows.length} 个行权价
              {expiryDate ? ` · 到期日按月末估算 ${expiryDate}（${daysToExpiry} 天）` : ''}
              {' · '}Vega 原始值/1.0 vol；IV chg 无历史样本时不显示
            </Typography>
          </CardContent>
          <IvSmile rows={rows} />
          <DataTable testId="option-chain-table">
            <TableHead>
              <TableRow>
                <TableCell align="center" colSpan={6}>Call</TableCell>
                <TableCell align="center" rowSpan={2}>行权价</TableCell>
                <TableCell align="center" colSpan={6}>Put</TableCell>
              </TableRow>
              <TableRow>
                <TableCell align="right">买/卖</TableCell>
                <TableCell align="right">理论</TableCell>
                <TableCell align="right">IV</TableCell>
                <TableCell align="right">{greek}</TableCell>
                <TableCell align="right">OI / Vol</TableCell>
                <TableCell align="right">龄</TableCell>
                <TableCell align="right">龄</TableCell>
                <TableCell align="right">OI / Vol</TableCell>
                <TableCell align="right">{greek}</TableCell>
                <TableCell align="right">IV</TableCell>
                <TableCell align="right">理论</TableCell>
                <TableCell align="right">买/卖</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.strike}>
                  <TableCell align="right">{quote(row.callBid, row.callAsk)}</TableCell>
                  <TableCell align="right">{num(row.callTheoretical)}</TableCell>
                  <TableCell align="right">{num(row.callIV)}</TableCell>
                  <TableCell align="right">{num(greekValue(row, 'call', greek))}</TableCell>
                  <TableCell align="right">{oiVol(row.callOI, row.callVol)}</TableCell>
                  <TableCell align="right" sx={{ color: ageColor(row.callAgeMs) }}>{age(row.callAgeMs)}</TableCell>
                  <TableCell align="center"><strong>{row.strike}</strong></TableCell>
                  <TableCell align="right" sx={{ color: ageColor(row.putAgeMs) }}>{age(row.putAgeMs)}</TableCell>
                  <TableCell align="right">{oiVol(row.putOI, row.putVol)}</TableCell>
                  <TableCell align="right">{num(greekValue(row, 'put', greek))}</TableCell>
                  <TableCell align="right">{num(row.putIV)}</TableCell>
                  <TableCell align="right">{num(row.putTheoretical)}</TableCell>
                  <TableCell align="right">{quote(row.putBid, row.putAsk)}</TableCell>
                </TableRow>
              ))}
              {!rows.length && <TableRow><TableCell colSpan={13}>该柜台/标的/到期月没有期权链数据</TableCell></TableRow>}
            </TableBody>
          </DataTable>
        </Card>
      )}
    </Box>
  )
}

function IvSmile({ rows }: { rows: Row[] }) {
  const usable = rows.filter((row) => row.strike > 0
    && (row.callIV != null || row.putIV != null))
  if (usable.length < 2) return null
  const strikes = usable.map((row) => row.strike)
  const minStrike = Math.min(...strikes)
  const maxStrike = Math.max(...strikes)
  const ivs = usable.flatMap((row) => [row.callIV, row.putIV])
    .filter((value): value is number => value != null && value > 0)
  if (!ivs.length) return null
  const minIv = Math.min(...ivs)
  const maxIv = Math.max(...ivs)
  const x = (strike: number) => 40 + ((strike - minStrike) / ((maxStrike - minStrike) || 1)) * 520
  const y = (iv: number) => 150 - ((iv - minIv) / ((maxIv - minIv) || 1)) * 120
  const points = (side: 'call' | 'put') => usable
    .filter((row) => row[`${side}IV`] != null)
    .map((row) => `${x(row.strike)},${y(Number(row[`${side}IV`]))}`)
    .join(' ')
  return (
    <Box sx={{ px: 2, pt: 1 }} data-testid="iv-smile">
      <svg viewBox="0 0 600 180" width="100%" height="180" role="img" aria-label="IV 微笑曲线">
        <line x1="40" y1="150" x2="560" y2="150" stroke="currentColor" opacity="0.2" />
        <polyline points={points('call')} fill="none" stroke="#1976d2" strokeWidth="2" />
        <polyline points={points('put')} fill="none" stroke="#ed6c02" strokeWidth="2" />
        <text x="40" y="170" fontSize="10" fill="currentColor">{minStrike}</text>
        <text x="520" y="170" fontSize="10" fill="currentColor">{maxStrike}</text>
        <text x="8" y="24" fontSize="10" fill="#1976d2">Call IV</text>
        <text x="8" y="38" fontSize="10" fill="#ed6c02">Put IV</text>
      </svg>
    </Box>
  )
}
