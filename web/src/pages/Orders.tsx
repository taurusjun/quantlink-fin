import { useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import { formatDateTime } from '../utils/format'
import { tokens } from '../theme/tokens'
import { useVenues } from '../hooks/useVenues'
import { DateTimePicker } from '@mui/x-date-pickers/DateTimePicker'
import type { Dayjs } from 'dayjs'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Checkbox,
  Chip,
  Divider,
  Drawer,
  Menu,
  MenuItem,
  Stack,
  Table,
  TableContainer,
  TextField,
  TableBody,
  TableCell,
  TableHead,
  TablePagination,
  TableRow,
  Typography,
} from '@mui/material'

const PAGE_SIZE_OPTIONS = [10, 20, 50]

const statusColor: Record<string, 'success' | 'warning' | 'default' | 'error'> = {
  FILLED: 'success',
  OPEN: 'warning',
  CANCEL_REQUESTED: 'warning',
  CANCEL_FAILED: 'error',
  ACK_TIMEOUT: 'error',
  NEW: 'warning',
  PARTIAL: 'warning',
  CANCELED: 'default',
  REJECTED: 'error',
}

type OrderRow = {
  id: string
  rawId: number
  symbol: string
  side: string
  price: number
  qty: number
  filled: number
  status: string
  time: string
  venue?: string
  accountId?: string
  source?: string
  error?: string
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
  account_id?: string
  error_msg?: string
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
  counts?: OrderCounts
}

type OrderCounts = {
  total: number
  open: number
  filled: number
  canceled: number
}

type OrderStatusFilter = 'ALL' | 'OPEN' | 'FILLED' | 'CANCELED'

const orderId = (id: number) => `QF${String(id).slice(-6)}`

const pickerSx = {
  minWidth: 210,
  '& .MuiIconButton-root': { color: 'text.secondary' },
  '& .MuiSvgIcon-root': { fontSize: 20 },
}

export default function Orders() {
  const [orders, setOrders] = useState<OrderRow[]>([])
  const [density, setDensity] = useState<'small' | 'medium'>(() => (localStorage.getItem('qf_orders_density') === 'medium' ? 'medium' : 'small'))
  const [columnAnchor, setColumnAnchor] = useState<null | HTMLElement>(null)
  const [hiddenColumns, setHiddenColumns] = useState<Set<string>>(() => new Set(JSON.parse(localStorage.getItem('qf_orders_hidden') ?? '[]') as string[]))
  const toggleColumn = (key: string) => {
    setHiddenColumns((current) => {
      const next = new Set(current)
      next.has(key) ? next.delete(key) : next.add(key)
      localStorage.setItem('qf_orders_hidden', JSON.stringify([...next]))
      return next
    })
  }
  const [trades, setTrades] = useState<TradeRow[]>([])
  const [orderTotal, setOrderTotal] = useState(0)
  const [tradeTotal, setTradeTotal] = useState(0)
  const [orderPage, setOrderPage] = useState(0)
  const [tradePage, setTradePage] = useState(0)
  const [orderSize, setOrderSize] = useState(20)
  const [orderFilter, setOrderFilter] = useState<OrderStatusFilter>(() => {
    const saved = localStorage.getItem('qf_orders_filter')
    return saved === 'ALL' || saved === 'FILLED' || saved === 'CANCELED' ? saved : 'OPEN'
  })
  const [orderCounts, setOrderCounts] = useState<OrderCounts>({ total: 0, open: 0, filled: 0, canceled: 0 })
  const [startValue, setStartValue] = useState<Dayjs | null>(null)
  const [endValue, setEndValue] = useState<Dayjs | null>(null)
  const [startOpen, setStartOpen] = useState(false)
  const [endOpen, setEndOpen] = useState(false)
  const [range, setRange] = useState<{ start?: number; end?: number }>({})
  const [tradeSize, setTradeSize] = useState(20)
  const [loading, setLoading] = useState(true)
  const [accounts, setAccounts] = useState<Array<{ id: string; name: string }>>([])
  const [accountFilter, setAccountFilter] = useState(() => localStorage.getItem('qf_orders_account') ?? '')
  const { venues } = useVenues()
  const [source, setSource] = useState<'API' | 'OFFLINE' | 'ERROR'>('API')
  const [dataError, setDataError] = useState('')
  const [cancelBusy, setCancelBusy] = useState<number | null>(null)
  const [cancelMessage, setCancelMessage] = useState('')
  const [search, setSearch] = useState('')
  const [refreshTick, setRefreshTick] = useState(0)
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set())
  const [detailOrder, setDetailOrder] = useState<OrderRow | null>(null)
  const [cancelResults, setCancelResults] = useState<Record<number, string>>({})

  const rangeQuery = `${range.start != null ? `&startMs=${range.start}` : ''}${range.end != null ? `&endMs=${range.end}` : ''}`

  useEffect(() => {
    void apiGet<Array<{ id: string; name: string }>>('/api/v1/accounts')
      .then(setAccounts).catch(() => setAccounts([]))
  }, [])

  const accountQuery = accountFilter ? `&accountId=${encodeURIComponent(accountFilter)}` : ''
  useEffect(() => {
    const timer = window.setInterval(() => setRefreshTick((value) => value + 1), 5000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    localStorage.setItem('qf_orders_filter', orderFilter)
    localStorage.setItem('qf_orders_account', accountFilter)
  }, [orderFilter, accountFilter])

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    apiGet<Page<ApiOrder>>(`/api/v1/orders/page?page=${orderPage + 1}&size=${orderSize}&status=${orderFilter}${rangeQuery}${accountQuery}`)
      .then((result) => {
        if (cancelled) return
        setOrders(result.items.map((row) => ({
          id: orderId(row.client_order_id),
          rawId: row.client_order_id,
          symbol: row.instrument_id,
          side: row.side === 'B' ? 'BUY' : 'SELL',
          price: Number(row.price),
          qty: row.qty,
          filled: row.filled_qty,
          status: row.status,
          time: row.created_at ?? '-',
          venue: row.venue ?? '-',
          accountId: row.account_id ?? '-',
          source: row.source ?? '-',
          error: row.error_msg ?? '',
        })))
        setOrderTotal(result.total)
        if (result.counts) setOrderCounts(result.counts)
        setSource('API')
        setDataError('')
      })
      .catch(() => {
        if (cancelled) return
        setOrders([])
        setOrderTotal(0)
        setOrderCounts({ total: 0, open: 0, filled: 0, canceled: 0 })
        setSource('ERROR')
        setDataError('订单数据不可用，禁止撤单或下单')
      })
      .finally(() => { if (!cancelled) setLoading(false) })
  return () => { cancelled = true }
  }, [orderPage, orderSize, orderFilter, rangeQuery, accountQuery, refreshTick])

  useEffect(() => {
    let cancelled = false
    apiGet<Page<ApiTrade>>(`/api/v1/trades/page?page=${tradePage + 1}&size=${tradeSize}${rangeQuery}`)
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
        setSource((current) => current === 'ERROR' ? current : 'API')
      })
      .catch(() => {
        if (cancelled) return
        setTrades([])
        setTradeTotal(0)
        setDataError('成交数据不可用')
      })
    return () => { cancelled = true }
  }, [tradePage, tradeSize, rangeQuery])

  const canCancel = (status: string) => source === 'API'
    && ['NEW', 'OPEN', 'PARTIAL', 'SENT', 'CANCEL_FAILED'].includes(status)

  const cancelOrder = async (row: OrderRow, skipConfirm = false) => {
    if (!skipConfirm && !window.confirm(`确认撤销订单 ${row.id}？`)) return
    setCancelBusy(row.rawId)
    setCancelMessage('')
    setDataError('')
    try {
      const result = await apiPost<{ status?: string; canceled?: boolean }>(
        `/api/v1/strategy/orders/${row.rawId}/cancel`, {})
      const text = `撤单请求：${result.status ?? (result.canceled ? '已提交' : '失败')}`
      setCancelMessage(`订单 ${row.id} ${text}`)
      setCancelResults((current) => ({ ...current, [row.rawId]: text }))
      setOrders((current) => current.map((item) => item.rawId === row.rawId
        ? { ...item, status: result.status ?? item.status }
        : item))
    } catch (ex) {
      const text = `撤单失败：${ex instanceof Error ? ex.message : '未知错误'}`
      setDataError(text)
      setCancelResults((current) => ({ ...current, [row.rawId]: text }))
    } finally {
      setCancelBusy(null)
    }
  }

  const cancelSelected = async () => {
    const targets = orders.filter((order) => selectedIds.has(order.rawId) && canCancel(order.status))
    if (targets.length === 0) return
    if (!window.confirm(`撤单 ${targets.length} 笔？`)) return
    for (const order of targets) {
      await cancelOrder(order, true)
    }
    setSelectedIds(new Set())
  }

  const visibleOrders = orders.filter((o) =>
    !search || o.id.includes(search) || o.symbol.includes(search))

  if (loading && orders.length === 0) return <PageSkeleton variant="table" />

  const exportCsv = () => {
    const headers = ['client_order_id', 'account_id', 'instrument_id', 'side',
      'price', 'qty', 'filled_qty', 'status', 'venue', 'created_at']
    const lines = [headers.join(',')].concat(orders.map((o) => [
      o.rawId, o.accountId ?? '', o.symbol, o.side, o.price, o.qty,
      o.filled, o.status, o.venue ?? '', o.time,
    ].map((value) => `"${String(value ?? '').replaceAll('"', '""')}"`).join(',')))
    const url = URL.createObjectURL(new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' }))
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `orders-${new Date().toISOString().slice(0, 10)}.csv`
    anchor.click()
    URL.revokeObjectURL(url)
  }

  return (
    <Stack spacing={2} data-testid="orders-page">
      <Box>
        <Typography variant="h5">订单 / 成交</Typography>
        <Typography variant="caption" color="text.secondary">
          全部订单与成交 · 按时间倒序 · 可按状态/时间筛选
        </Typography>
      </Box>
      <Card variant="outlined">
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }}>
            <Typography variant="subtitle2" sx={{ minWidth: 64 }}>时间范围</Typography>
            <DateTimePicker
              label="开始时间"
              value={startValue}
              onChange={setStartValue}
              open={startOpen}
              onOpen={() => setStartOpen(true)}
              onClose={() => setStartOpen(false)}
              format="YYYY-MM-DD HH:mm"
              ampm={false}
              views={['year', 'month', 'day', 'hours', 'minutes']}
              slotProps={{ textField: { size: 'small', sx: pickerSx, onClick: () => setStartOpen(true) } }}
            />
            <DateTimePicker
              label="结束时间"
              value={endValue}
              onChange={setEndValue}
              open={endOpen}
              onOpen={() => setEndOpen(true)}
              onClose={() => setEndOpen(false)}
              format="YYYY-MM-DD HH:mm"
              ampm={false}
              views={['year', 'month', 'day', 'hours', 'minutes']}
              slotProps={{ textField: { size: 'small', sx: pickerSx, onClick: () => setEndOpen(true) } }}
            />
            <Button
              size="small"
              variant="contained"
              onClick={() => {
                const start = startValue?.valueOf()
                const end = endValue?.endOf('minute').valueOf()
                setRange({ start, end })
                setOrderFilter('ALL')
                setOrderPage(0)
                setTradePage(0)
              }}
            >
              应用
            </Button>
            <Button
              size="small"
              onClick={() => {
                setStartValue(null)
                setEndValue(null)
                setRange({})
                setOrderFilter('ALL')
                setOrderPage(0)
                setTradePage(0)
              }}
            >
              清除
            </Button>
            <Typography variant="caption" color="text.secondary">
              统计和分页都按此范围
            </Typography>
          </Stack>
        </CardContent>
      </Card>

      {dataError && <Alert severity="error">{dataError}</Alert>}
      {cancelMessage && <Alert severity="info" onClose={() => setCancelMessage('')}>{cancelMessage}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1, flexWrap: 'wrap' }}>
            <Chip
              clickable
              size="small"
              color={orderFilter === 'ALL' ? 'primary' : 'default'}
              variant={orderFilter === 'ALL' ? 'filled' : 'outlined'}
              label={`全部 ${orderCounts.total}`}
              onClick={() => { setOrderFilter('ALL'); setOrderPage(0) }}
            />
            <Chip
              clickable
              size="small"
              color={orderFilter === 'OPEN' ? 'warning' : 'default'}
              variant={orderFilter === 'OPEN' ? 'filled' : 'outlined'}
              label={`未完成 ${orderCounts.open}`}
              onClick={() => { setOrderFilter('OPEN'); setOrderPage(0) }}
            />
            <Chip
              clickable
              size="small"
              color={orderFilter === 'FILLED' ? 'success' : 'default'}
              variant={orderFilter === 'FILLED' ? 'filled' : 'outlined'}
              label={`FILLED ${orderCounts.filled}`}
              onClick={() => { setOrderFilter('FILLED'); setOrderPage(0) }}
            />
            <Chip
              clickable
              size="small"
              color={orderFilter === 'CANCELED' ? 'default' : 'default'}
              variant={orderFilter === 'CANCELED' ? 'filled' : 'outlined'}
              label={`CANCELED ${orderCounts.canceled}`}
              onClick={() => { setOrderFilter('CANCELED'); setOrderPage(0) }}
            />
            <Chip size="small" color={source === 'API' ? 'success' : source === 'OFFLINE' ? 'warning' : 'error'} label={source} />
          </Stack>
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
            <TextField size="small" select label="账户" value={accountFilter}
              onChange={(event) => { setAccountFilter(event.target.value); setOrderPage(0) }}
              sx={{ minWidth: 200 }}>
              <MenuItem value="">全部账户</MenuItem>
              {accounts.map((account) => (
                <MenuItem key={account.id} value={account.id}>{account.id} · {account.name}</MenuItem>
              ))}
            </TextField>
            <TextField size="small" label="搜索订单/合约" value={search}
              onChange={(event) => setSearch(event.target.value)} sx={{ minWidth: 180 }} />
            <Box sx={{ flex: 1 }} />
            <Button size="small" variant="outlined" onClick={() => {
              const next = density === 'small' ? 'medium' : 'small'
              setDensity(next)
              localStorage.setItem('qf_orders_density', next)
            }}>{density === 'small' ? '紧凑' : '标准'}</Button>
            <Button size="small" variant="outlined" onClick={(event) => setColumnAnchor(event.currentTarget)}>列</Button>
            <Button size="small" variant="outlined" onClick={exportCsv}>导出 CSV</Button>
            <Button size="small" variant="outlined" color="warning"
              disabled={selectedIds.size === 0} onClick={() => void cancelSelected()}>
              批量撤单 {selectedIds.size > 0 ? `(${selectedIds.size})` : ''}
            </Button>
            <Menu anchorEl={columnAnchor} open={Boolean(columnAnchor)} onClose={() => setColumnAnchor(null)}>
              {[['accountId', '账户'], ['time', '时间'], ['venue', '场所']].map(([key, label]) => (
                <MenuItem key={key} onClick={() => toggleColumn(key)}>
                  {hiddenColumns.has(key) ? '显示' : '隐藏'} {label}
                </MenuItem>
              ))}
            </Menu>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <TableContainer sx={{ maxHeight: 560 }}>
          <Table size={density} stickyHeader data-testid="orders-table">
            <TableHead>
              <TableRow>
                <TableCell padding="checkbox">
                  <Checkbox size="small" checked={visibleOrders.length > 0
                    && visibleOrders.every((order) => selectedIds.has(order.rawId))}
                    onChange={(event) => setSelectedIds(event.target.checked
                      ? new Set(visibleOrders.map((order) => order.rawId)) : new Set())} />
                </TableCell>
                <TableCell>订单号</TableCell>
                {!hiddenColumns.has('accountId') && <TableCell>账户</TableCell>}
                {!hiddenColumns.has('time') && <TableCell>时间</TableCell>}
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell align="right">已成交</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>来源</TableCell>
                {!hiddenColumns.has('venue') && <TableCell>场所</TableCell>}
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visibleOrders.map((o) => (
                <TableRow key={`${o.id}-${o.time}`} hover>
                  <TableCell padding="checkbox">
                    <Checkbox size="small" checked={selectedIds.has(o.rawId)}
                      onChange={(event) => {
                        setSelectedIds((current) => {
                          const next = new Set(current)
                          event.target.checked ? next.add(o.rawId) : next.delete(o.rawId)
                          return next
                        })
                      }} />
                  </TableCell>
                  <TableCell>{o.id}</TableCell>
                  {!hiddenColumns.has('accountId') && <TableCell>{o.accountId}</TableCell>}
                  {!hiddenColumns.has('time') && <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>{formatDateTime(o.time)}</TableCell>}
                  <TableCell>{o.symbol}</TableCell>
                  <TableCell sx={{ color: o.side === 'BUY' ? tokens.sideBuy : tokens.sideSell }}>{o.side}</TableCell>
                  <TableCell align="right">{o.price.toFixed(2)}</TableCell>
                  <TableCell align="right">{o.qty}</TableCell>
                  <TableCell align="right">{o.filled}</TableCell>
                  <TableCell>
                    <Chip size="small" color={statusColor[o.status] ?? 'default'} label={o.status} title={o.error || undefined} />
                  </TableCell>
                  {!hiddenColumns.has('venue') && <TableCell><Chip size="small" variant="outlined" label={venues.find((v) => v.id === o.venue)?.name ?? o.venue ?? '-'} /></TableCell>}
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => setDetailOrder(o)}>详情</Button>
                    {canCancel(o.status) ? (
                      <Button size="small" color="warning" disabled={cancelBusy === o.rawId}
                        onClick={() => void cancelOrder(o)}>
                        {cancelBusy === o.rawId ? '提交中…' : '撤单'}
                      </Button>
                    ) : null}
                    {cancelResults[o.rawId] && (
                      <Typography variant="caption" color="text.secondary" display="block">
                        {cancelResults[o.rawId]}
                      </Typography>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          </TableContainer>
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

      <Drawer anchor="right" open={detailOrder !== null} onClose={() => setDetailOrder(null)}>
        <Box sx={{ width: 380, p: 3 }}>
          <Typography variant="h6">订单详情</Typography>
          {detailOrder && (
            <Stack spacing={1.2} sx={{ mt: 2 }}>
              {[['订单号', detailOrder.id], ['账户', detailOrder.accountId],
                ['合约', detailOrder.symbol], ['方向', detailOrder.side],
                ['价格', detailOrder.price.toFixed(2)], ['数量', String(detailOrder.qty)],
                ['已成交', String(detailOrder.filled)], ['状态', detailOrder.status],
                ['来源', detailOrder.source ?? '—'], ['场所', detailOrder.venue ?? '—'],
                ['时间', formatDateTime(detailOrder.time)], ['错误', detailOrder.error || '—']]
                .map(([label, value]) => (
                  <Stack key={label} direction="row" justifyContent="space-between">
                    <Typography variant="body2" color="text.secondary">{label}</Typography>
                    <Typography variant="body2">{value}</Typography>
                  </Stack>
                ))}
            </Stack>
          )}
        </Box>
      </Drawer>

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
                {!hiddenColumns.has('time') && <TableCell>时间</TableCell>}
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
                  <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>{formatDateTime(t.time)}</TableCell>
                  <TableCell>{t.orderId}</TableCell>
                  <TableCell>{t.symbol}</TableCell>
                  <TableCell sx={{ color: t.side === 'BUY' ? tokens.sideBuy : tokens.sideSell }}>{t.side}</TableCell>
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
