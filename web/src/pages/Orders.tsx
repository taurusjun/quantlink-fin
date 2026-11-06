import { useEffect, useState } from 'react'
import { apiGetOrCache, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Divider,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material'

const mockOrders = [
  { id: 'QF000001', symbol: 'au2612C920', side: 'BUY', price: 15.82, qty: 2, filled: 2, status: 'FILLED' },
  { id: 'QF000002', symbol: 'au2612P900', side: 'SELL', price: 6.88, qty: 2, filled: 0, status: 'OPEN' },
  { id: 'QF000003', symbol: 'au2612', side: 'SELL', price: 918.4, qty: 1, filled: 1, status: 'FILLED' },
  { id: 'QF000004', symbol: 'ag2612', side: 'BUY', price: 7819.0, qty: 1, filled: 0, status: 'CANCELED' },
]

const statusColor: Record<string, 'success' | 'warning' | 'default' | 'error'> = {
  FILLED: 'success',
  OPEN: 'warning',
  CANCELED: 'default',
  REJECTED: 'error',
}

type OrderRow = {
  id: string
  symbol: string
  side: string
  price: number
  qty: number
  filled: number
  status: string
  venue?: string
}

type ApiOrder = {
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  filled_qty: number
  status: string
  source: string
  venue?: string
}

export default function Orders() {
  const [orders, setOrders] = useState<OrderRow[]>([])
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false
    apiGetOrCache<ApiOrder[]>('/api/v1/orders', 'orders')
      .then((result) => {
        const rows = result.data
        if (cancelled) return
        setOrders(rows.map((row) => ({
          id: `QF${String(row.client_order_id).slice(-6)}`,
          symbol: row.instrument_id,
          side: row.side === 'B' ? 'BUY' : 'SELL',
          price: Number(row.price),
          qty: row.qty,
          filled: row.filled_qty,
          status: row.status,
          venue: row.venue ?? 'SIM',
        })))
        setSource(result.source)
        setLoading(false)
      })
      .catch(() => { setOrders(mockOrders); setSource('MOCK'); setLoading(false) })
    return () => { cancelled = true }
  }, [reloadKey])

  if (loading) return <PageSkeleton cards={4} />

  return (
    <Stack spacing={2} data-testid="orders-page">
      <Box>
        <Typography variant="h5">订单 / 成交</Typography>
        <Typography variant="caption" color="text.secondary">
          SIM · 今日 · 订单与成交
        </Typography>
      </Box>
      <Button variant="outlined" color="warning" size="small"
        onClick={() => { void apiPost('/api/v1/manual/orders/cancel-all', {}).then(() => setReloadKey((v) => v + 1)) }}>
        全撤
      </Button>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" label={`全部 ${orders.length}`} color="primary" />
            <Chip size="small" variant="outlined" label={`OPEN ${orders.filter((o) => o.status === 'OPEN' || o.status === 'NEW').length}`} />
            <Chip size="small" variant="outlined" label={`FILLED ${orders.filter((o) => o.status === 'FILLED').length}`} />
            <Chip size="small" variant="outlined" label={`CANCELED ${orders.filter((o) => o.status === 'CANCELED').length}`} />
            <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'default'} label={source} />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="orders-table">
            <TableHead>
              <TableRow>
                <TableCell>订单号</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell align="right">已成交</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>场所</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {orders.map((o) => (
                <TableRow key={o.id} hover>
                  <TableCell>{o.id}</TableCell>
                  <TableCell>{o.symbol}</TableCell>
                  <TableCell sx={{ color: o.side === 'BUY' ? 'success.main' : 'error.main' }}>{o.side}</TableCell>
                  <TableCell align="right">{o.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{o.qty}</TableCell>
                  <TableCell align="right">{o.filled}</TableCell>
                  <TableCell>
                    <Chip size="small" color={statusColor[o.status]} label={o.status} />
                  </TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={o.venue ?? 'SIM'} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>
            成交明细
          </Typography>
          <Table size="small" data-testid="fills-table">
            <TableHead>
              <TableRow>
                <TableCell>成交号</TableCell>
                <TableCell>订单</TableCell>
                <TableCell>合约</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell>时间</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              <TableRow hover>
                <TableCell>TR0001</TableCell>
                <TableCell>QF000001</TableCell>
                <TableCell>au2612C920</TableCell>
                <TableCell align="right">15.82</TableCell>
                <TableCell align="right">2</TableCell>
                <TableCell>09:29:58</TableCell>
              </TableRow>
              <TableRow hover>
                <TableCell>TR0002</TableCell>
                <TableCell>QF000003</TableCell>
                <TableCell>au2612</TableCell>
                <TableCell align="right">918.40</TableCell>
                <TableCell align="right">1</TableCell>
                <TableCell>09:29:57</TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </CardContent>
      </Card>
    </Stack>
  )
}
