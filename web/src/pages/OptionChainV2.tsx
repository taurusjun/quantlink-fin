import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert, Box, Card, CardContent, Stack, Table, TableBody, TableCell,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material'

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
  putBid: number
  putAsk: number
  putIV: number | null
  putDelta: number | null
  putGamma: number | null
  putVega: number | null
}

const num = (value: number | null, digits = 3) =>
  value == null || !Number.isFinite(value) ? '-' : value.toFixed(digits)

export default function OptionChainV2() {
  const [underlying, setUnderlying] = useState('au2612')
  const [expiry, setExpiry] = useState('202612')
  const [counterpartyId, setCounterpartyId] = useState('SIMVENUE')
  const [exchange, setExchange] = useState('SHFE')
  const [rows, setRows] = useState<Row[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    setError('')
    const timer = window.setTimeout(() => {
      apiGet<Row[]>(`/api/v1/option-chain?underlying=${encodeURIComponent(underlying)}&expiry=${encodeURIComponent(expiry)}&counterpartyId=${encodeURIComponent(counterpartyId)}&exchange=${encodeURIComponent(exchange)}`)
        .then((data) => { if (!cancelled) setRows(data) })
        .catch((ex) => { if (!cancelled) setError(ex instanceof Error ? ex.message : '期权链加载失败') })
        .finally(() => { if (!cancelled) setLoading(false) })
    }, 200)
    return () => { cancelled = true; window.clearTimeout(timer) }
  }, [underlying, expiry, counterpartyId, exchange])

  return (
    <Box>
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <Box sx={{ flex: 1 }}>
          <Typography variant="h5">期权链</Typography>
          <Typography variant="body2" color="text.secondary">
            独立于旧柜台切换器；按标的和到期月读取实时行情与 Greeks。
          </Typography>
        </Box>
        <TextField size="small" label="标的" value={underlying}
          onChange={(event) => setUnderlying(event.target.value)} sx={{ width: 160 }} />
        <TextField size="small" label="到期月" value={expiry}
          onChange={(event) => setExpiry(event.target.value)} sx={{ width: 140 }} />
        <TextField size="small" label="柜台" value={counterpartyId}
          onChange={(event) => setCounterpartyId(event.target.value)} sx={{ width: 150 }} />
        <TextField size="small" label="交易所" value={exchange}
          onChange={(event) => setExchange(event.target.value)} sx={{ width: 120 }} />
      </Stack>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {loading ? <PageSkeleton /> : (
        <Card variant="outlined">
          <CardContent sx={{ pb: 0 }}>
            <Typography variant="caption" color="text.secondary">
              {underlying} · {expiry} · {rows.length} 个行权价
            </Typography>
          </CardContent>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell align="right">Call 买/卖</TableCell>
              <TableCell align="right">Call IV</TableCell>
              <TableCell align="right">Call Δ</TableCell>
              <TableCell align="center">行权价</TableCell>
              <TableCell align="right">Put 买/卖</TableCell>
              <TableCell align="right">Put IV</TableCell>
              <TableCell align="right">Put Δ</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.strike}>
                  <TableCell align="right">{row.callBid.toFixed(3)} / {row.callAsk.toFixed(3)}</TableCell>
                  <TableCell align="right">{num(row.callIV)}</TableCell>
                  <TableCell align="right">{num(row.callDelta)}</TableCell>
                  <TableCell align="center"><strong>{row.strike}</strong></TableCell>
                  <TableCell align="right">{row.putBid.toFixed(3)} / {row.putAsk.toFixed(3)}</TableCell>
                  <TableCell align="right">{num(row.putIV)}</TableCell>
                  <TableCell align="right">{num(row.putDelta)}</TableCell>
                </TableRow>
              ))}
              {!rows.length && <TableRow><TableCell colSpan={7}>没有期权链数据</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Card>
      )}
    </Box>
  )
}
