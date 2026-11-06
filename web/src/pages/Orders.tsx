import { useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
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
  TablePagination,
  TableRow,
  Typography,
} from '@mui/material'

const PAGE_SIZE_OPTIONS = [10, 20, 50]

const mockOrders: OrderRow[] = [
  { id: 'QF000001', symbol: 'au2612C920', side: 'BUY', price: 15.82, qty: 2, filled: 2, status: 'FILLED', time: '09:29:58', venue: 'SIMLOCAL' },
  { id: 'QF000002', symbol: 'au2612P900', side: 'SELL', price: 6.88, qty: 2, filled: 0, status: 'OPEN', time: '09:29:57', venue: 'SIMLOCAL' },
]

const mockTrades: TradeRow[] = [
  { id: 'TR0001', orderId: 'QF000001', symbol: 'au2612C920', side: 'BUY', price: 15.82, qty: 2, time: '09:29:58' },
  { id: 'TR0002', orderId: 'QF000003', symbol: 'au2612', side: 'SELL', price: 918.4, qty: 1, time: '09:29:57' },
]

const statusColor: Record<string, 'success' | 'warning' | 'default' | 'error'> = {
  FILLED: 'success',
  OPEN: 'warning',
  NEW: 'warning',
  PARTIAL: 'warning',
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
  time: string
  venue?: string
}

type TradeRow = {
  id: string
  orderId: string
  symbol: string
  side: string
  price: number
  qty: number
  time: string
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
  created_at?: string
}

type ApiTrade = {
  trade_id: string
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  created_at?: string
}

type Page<T> = {
  items: T[]
  total: number
  page: number
  size: number
}

const orderId = (id: number) => `QF${String(id).slice(-6)}`

export default function Orders() {
  const [orders, setOrders] = useState<OrderRow[]>([])
  const [trades, setTrades] = useState<TradeRow[]>([])
  const [orderTotal, setOrderTotal] = useState(0)
  const [tradeTotal, setTradeTotal] = useState(0)
  const [orderPage, setOrderPage] = useState(0)
  const [tradePage, setTradePage] = useState(0)
  const [orderSize, setOrderSize] = useState(20)
  const [tradeSize, setTradeSize] = useState(20)
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<'MOCK' | 'API' | 'OFFLINE'>('MOCK')
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    apiGet<Page<ApiOrder>>(`/api/v1/orders/page?page=${orderPage + 1}&size=${orderSize}`)
      .then((result) => {
        if (cancelled) return
        setOrders(result.items.map((row) => ({
          id: orderId(row.client_order_id),
          symbol: row.instrument_id,
          side: row.side === 'B' ? 'BUY' : 'SELL',
          price: Number(row.price),
          qty: row.qty,
          filled: row.filled_qty,
          status: row.status,
          time: row.created_at ?? '-',
          venue: row.venue ?? '-',
        })))
        setOrderTotal(result.total)
        setSource('API')
      })
      .catch(() => {
        if (cancelled) return
        setOrders(mockOrders)
        setOrderTotal(mockOrders.length)
        setSource('MOCK')
      })
      .finally(() => { if (!cancelled) setLoading(false) })
    return () => { cancelled = true }
  }, [orderPage, orderSize, reloadKey])

  useEffect(() => {
    let cancelled = false
    apiGet<Page<ApiTrade>>(`/api/v1/trades/page?page=${tradePage + 1}&size=${tradeSize}`)
      .then((result) => {
        if (cancelled) return
        setTrades(result.items.map((row) => ({
          id: row.trade_id,
          orderId: orderId(row.client_order_id),
          symbol: row.instrument_id,
          side: row.side === 'B' ? 'BUY' : 'SELL',
          price: Number(row.price),
          qty: row.qty,
          time: row.created_at ?? '-',
        })))
        setTradeTotal(result.total)
        setSource((current) => current === 'MOCK' ? 'API' : current)
      })
      .catch(() => {
        if (cancelled) return
        setTrades(mockTrades)
        setTradeTotal(mockTrades.length)
      })
    return () => { cancelled = true }
  }, [tradePage, tradeSize, reloadKey])

  if (loading && orders.length === 0) return <PageSkeleton cards={4} />

  return (
    <Stack spacing={2} data-testid="orders-page">
      <Box>
        <Typography variant="h5">订单 / 成交</Typography>
        <Typography variant="caption" color="text.secondary">
          今日订单与成交 · 按时间倒序
        </Typography>
      </Box>
      <Button variant="outlined" color="warning" size="small" sx={{ alignSelf: 'flex-start' }}
        onClick={() => { void apiPost('/api/v1/manual/orders/cancel-all', {}).then(() => {
          setOrderPage(0)
          setReloadKey((v) => v + 1)
        }) }}>
        全撤
      </Button>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1, flexWrap: 'wrap' }}>
            <Chip size="small" label={`全部 ${orderTotal}`} color="primary" />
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
                <TableCell>时间</TableCell>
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
                <TableRow key={`${o.id}-${o.time}`} hover>
                  <TableCell>{o.id}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>{o.time}</TableCell>
                  <TableCell>{o.symbol}</TableCell>
                  <TableCell sx={{ color: o.side === 'BUY' ? 'success.main' : 'error.main' }}>{o.side}</TableCell>
                  <TableCell align="right">{o.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{o.qty}</TableCell>
                  <TableCell align="right">{o.filled}</TableCell>
                  <TableCell>
                    <Chip size="small" color={statusColor[o.status] ?? 'default'} label={o.status} />
                  </TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={o.venue ?? '-'} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <TablePagination
            component="div"
            count={orderTotal}
            page={orderPage}
            onPageChange={(_, page) => setOrderPage(page)}
            rowsPerPage={orderSize}
            onRowsPerPageChange={(event) => {
              setOrderSize(Number(event.target.value))
              setOrderPage(0)
            }}
            rowsPerPageOptions={PAGE_SIZE_OPTIONS}
            labelRowsPerPage="每页"
            labelDisplayedRows={({ from, to, count }) => `${from}-${to} / ${count}`}
          />
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 1 }}>
            <Typography variant="subtitle2">成交明细</Typography>
            <Chip size="small" label={`全部 ${tradeTotal}`} />
          </Stack>
          <Table size="small" data-testid="fills-table">
            <TableHead>
              <TableRow>
                <TableCell>成交号</TableCell>
                <TableCell>时间</TableCell>
                <TableCell>订单</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {trades.map((t) => (
                <TableRow key={t.id} hover>
                  <TableCell>{t.id}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>{t.time}</TableCell>
                  <TableCell>{t.orderId}</TableCell>
                  <TableCell>{t.symbol}</TableCell>
                  <TableCell sx={{ color: t.side === 'BUY' ? 'success.main' : 'error.main' }}>{t.side}</TableCell>
                  <TableCell align="right">{t.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{t.qty}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <TablePagination
            component="div"
            count={tradeTotal}
            page={tradePage}
            onPageChange={(_, page) => setTradePage(page)}
            rowsPerPage={tradeSize}
            onRowsPerPageChange={(event) => {
              setTradeSize(Number(event.target.value))
              setTradePage(0)
            }}
            rowsPerPageOptions={PAGE_SIZE_OPTIONS}
            labelRowsPerPage="每页"
            labelDisplayedRows={({ from, to, count }) => `${from}-${to} / ${count}`}
          />
        </CardContent>
      </Card>
    </Stack>
  )
}
