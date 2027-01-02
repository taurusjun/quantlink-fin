import { Fragment, useEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import dayjs from 'dayjs'
import { apiGet, apiPost } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import DataTable from '../components/DataTable'
import { useConfirm } from '../components/ConfirmDialog'
import FreshnessBadge from '../components/FreshnessBadge'
import { useMarketEvent } from '../hooks/useMarketData'
import { formatDateTime } from '../utils/format'
import {
  Alert, Box, Button, Card, Checkbox, Chip, Dialog, DialogActions, DialogContent,
  DialogTitle, Divider, MenuItem, Stack, Tab, TableBody,
  TableCell, TableHead, TablePagination, TableRow, Tabs, TextField, Typography,
} from '@mui/material'

type Order = {
  id: number
  client_order_id: number
  account_id: string
  strategy_id?: string | null
  instrument_id: string
  side: string
  offset_flag?: string
  price: number
  qty: number
  filled_qty: number
  status: string
  source: string
  venue: string
  book_id?: string
  environment?: string
  exchange_order_id?: string
  created_at: string
  error_msg?: string
  cancel_attempts?: number
}

type Trade = {
  trade_id: string
  client_order_id: number
  account_id: string
  strategy_id?: string | null
  book_id?: string
  instrument_id: string
  side: string
  price: number
  qty: number
  fee: number
  counterparty_id?: string
  exchange?: string
  environment?: string
  created_at: string
}

type PositionRow = {
  account_id: string
  instrument_id: string
  long_qty: number
  short_qty: number
  avg_price: number
  updated_at?: string
}

type Page<T> = { items: T[]; total: number; page: number; size: number; asOf?: string }
type Account = { id: string; name: string }
type StrategyOption = { id: string; name: string }

const statusColor = (value: string): 'success' | 'warning' | 'error' | 'default' => {
  if (value === 'FILLED') return 'success'
  if (value === 'REJECTED' || value === 'FAILED') return 'error'
  if (['OPEN', 'NEW', 'PARTIAL', 'CANCEL_REQUESTED'].includes(value)) return 'warning'
  return 'default'
}

const csvValue = (value: unknown) => {
  const text = value == null ? '' : String(value)
  return `"${text.replaceAll('"', '""')}"`
}

export default function OrdersV2() {
  const confirm = useConfirm()
  const [searchParams, setSearchParams] = useSearchParams()
  const [tab, setTab] = useState(0)
  const [accounts, setAccounts] = useState<Account[]>([])
  const [strategies, setStrategies] = useState<StrategyOption[]>([])
  const [accountId, setAccountId] = useState(searchParams.get('accountId') ?? '')
  const [strategyId, setStrategyId] = useState(searchParams.get('strategyId') ?? '')
  // The blotter opens on what still needs action: today's unfinished orders.
  const [status, setStatus] = useState('OPEN')
  const [range, setRange] = useState<'TODAY' | 'ALL'>('TODAY')
  const [orders, setOrders] = useState<Order[]>([])
  const [trades, setTrades] = useState<Trade[]>([])
  const [positions, setPositions] = useState<PositionRow[]>([])
  const [orderTotal, setOrderTotal] = useState(0)
  const [tradeTotal, setTradeTotal] = useState(0)
  const [asOf, setAsOf] = useState('')
  const [page, setPage] = useState(0)
  const [size, setSize] = useState(20)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [reloadTick, setReloadTick] = useState(0)
  const [selected, setSelected] = useState<number[]>([])
  const [batchMessage, setBatchMessage] = useState('')
  const [detailOrder, setDetailOrder] = useState<Order | null>(null)
  const [detailTrades, setDetailTrades] = useState<Trade[]>([])
  const [detailLoading, setDetailLoading] = useState(false)

  useEffect(() => {
    apiGet<Account[]>('/api/v1/accounts').then(setAccounts).catch(() => setAccounts([]))
    apiGet<{ strategies: StrategyOption[] }>('/api/v1/strategy-center/overview')
      .then((data) => setStrategies(data.strategies ?? []))
      .catch(() => setStrategies([]))
  }, [])

  useEffect(() => {
    setSelected([])
    setBatchMessage('')
  }, [tab, page, status, range, accountId, strategyId])

  // Orders/trades arrive on the global socket; refresh the blotter instead of polling.
  const [positionTick, setPositionTick] = useState(0)
  const reloadTimer = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    const type = String(payload.type ?? '')
    if (['order', 'order-update', 'trade', 'trade-update', 'execution', 'strategy-view'].includes(type)) {
      if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
      reloadTimer.current = window.setTimeout(() => setReloadTick((n) => n + 1), 400)
    }
    if (type === 'account_position' || type === 'strategy-view') {
      setPositionTick((n) => n + 1)
    }
  })
  useEffect(() => () => {
    if (reloadTimer.current) window.clearTimeout(reloadTimer.current)
  }, [])

  // Positions feed the tab badge; load them on mount so the count is never 0.
  useEffect(() => {
    let cancelled = false
    apiGet<PositionRow[]>('/api/v1/positions')
      .then((data) => {
        if (!cancelled) setPositions(accountId ? data.filter((row) => row.account_id === accountId) : data)
      })
      .catch(() => { /* the positions tab shows the error when opened */ })
    return () => { cancelled = true }
  }, [accountId, positionTick])

  useEffect(() => {
    if (tab === 2) {
      setLoading(false)
      return
    }
    let cancelled = false
    setLoading(true)
    setError('')
    const timeQuery = range === 'TODAY'
      ? `&startMs=${dayjs().startOf('day').valueOf()}&endMs=${dayjs().endOf('day').valueOf()}`
      : ''
    const query = `page=${page + 1}&size=${size}`
      + `${accountId ? `&accountId=${encodeURIComponent(accountId)}` : ''}`
      + `${strategyId ? `&strategyId=${encodeURIComponent(strategyId)}` : ''}`
      + timeQuery
    const request = tab === 0
      ? apiGet<Page<Order>>(`/api/v1/orders/page?${query}&status=${status}`)
        .then((result) => {
          if (cancelled) return
          setOrders(result.items)
          setOrderTotal(result.total)
          setAsOf(result.asOf ?? '')
        })
      : apiGet<Page<Trade>>(`/api/v1/trades/page?${query}`)
        .then((result) => {
          if (cancelled) return
          setTrades(result.items)
          setTradeTotal(result.total)
          setAsOf(result.asOf ?? '')
        })
    request.catch((ex) => {
      if (!cancelled) setError(ex instanceof Error ? ex.message : '加载失败')
    }).finally(() => {
      if (!cancelled) setLoading(false)
    })
    return () => { cancelled = true }
  }, [tab, page, size, accountId, strategyId, status, range, reloadTick])

  const [cancelStates, setCancelStates] = useState<Record<number, string>>({})
  const cancelOrder = async (order: Order): Promise<boolean> => {
    setCancelStates((current) => ({ ...current, [order.id]: '撤单中' }))
    try {
      // The cancel endpoint is keyed by client_order_id (CTP OrderRef),
      // never by the orders.id surrogate primary key.
      const result = await apiPost<{ canceled: boolean; status: string }>(
        `/api/v1/strategy/orders/${order.client_order_id}/cancel`, {})
      const next = result.canceled ? 'CANCEL_REQUESTED' : `CANCEL_FAILED(${result.status})`
      setCancelStates((current) => ({ ...current, [order.id]: result.canceled ? '撤单已发' : '撤单失败' }))
      setOrders((current) => current.map((row) =>
        row.id === order.id ? { ...row, status: next } : row))
      return result.canceled
    } catch (ex) {
      setCancelStates((current) => ({
        ...current, [order.id]: ex instanceof Error ? ex.message : '撤单失败',
      }))
      return false
    }
  }

  const cancelMany = async (targets: Order[]) => {
    if (!targets.length) return
    const lines = targets.slice(0, 12).map((order, index) =>
      `${index + 1}. ${order.client_order_id} ${order.instrument_id} `
      + `${order.side === 'B' ? '买' : '卖'}${order.offset_flag ?? ''} `
      + `${order.qty}手 ${order.account_id} ${order.strategy_id ?? 'MANUAL'}`)
    if (targets.length > 12) lines.push(`… 共 ${targets.length} 笔`)
    const ok = await confirm({
      title: `撤单 ${targets.length} 笔`,
      message: `${lines.join('\n')}\n\n将逐单提交撤单请求，失败的单据会保留原因。`,
      confirmLabel: `撤 ${targets.length} 笔`,
      danger: true,
    })
    if (!ok) return
    let submitted = 0
    for (const order of targets) {
      if (await cancelOrder(order)) submitted += 1
    }
    setSelected([])
    setBatchMessage(`已提交 ${submitted}/${targets.length} 笔撤单`
      + (submitted < targets.length ? `，${targets.length - submitted} 笔失败` : ''))
  }

  const cancelFiltered = async () => {
    const timeQuery = range === 'TODAY'
      ? `&startMs=${dayjs().startOf('day').valueOf()}&endMs=${dayjs().endOf('day').valueOf()}`
      : ''
    const query = `page=1&size=200`
      + `${accountId ? `&accountId=${encodeURIComponent(accountId)}` : ''}`
      + `${strategyId ? `&strategyId=${encodeURIComponent(strategyId)}` : ''}`
      + `${timeQuery}&status=${status}`
    try {
      const result = await apiGet<Page<Order>>(`/api/v1/orders/page?${query}`)
      const targets = result.items.filter((order) =>
        ['OPEN', 'NEW', 'PARTIAL'].includes(order.status))
      if (!targets.length) {
        setBatchMessage('当前筛选没有可撤的未完成订单')
        return
      }
      if (result.total > targets.length) {
        setBatchMessage(`当前筛选共 ${result.total} 笔，本次只撤前 ${targets.length} 笔`)
      }
      await cancelMany(targets)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载筛选订单失败')
    }
  }

  const openDetail = async (order: Order) => {
    setDetailOrder(order)
    setDetailTrades([])
    setDetailLoading(true)
    try {
      const result = await apiGet<Page<Trade>>(
        `/api/v1/trades/page?page=1&size=100&clientOrderId=${order.client_order_id}`)
      setDetailTrades(result.items)
    } catch {
      setDetailTrades([])
    } finally {
      setDetailLoading(false)
    }
  }

  const updateStrategy = (value: string) => {
    setStrategyId(value)
    setPage(0)
    const next = new URLSearchParams(searchParams)
    if (value) next.set('strategyId', value)
    else next.delete('strategyId')
    setSearchParams(next, { replace: true })
  }

  const exportCsv = () => {
    const rows: Array<Record<string, unknown>> = tab === 0
      ? orders as unknown as Array<Record<string, unknown>>
      : tab === 1
        ? trades as unknown as Array<Record<string, unknown>>
        : positions as unknown as Array<Record<string, unknown>>
    if (!rows.length) return
    const headers = Object.keys(rows[0])
    const lines = [headers.map(csvValue).join(','),
      ...rows.map((row) => headers.map((header) => csvValue(row[header])).join(','))]
    const blob = new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `orders-${tab === 0 ? 'orders' : tab === 1 ? 'trades' : 'positions'}-${dayjs().format('YYYYMMDD-HHmmss')}.csv`
    anchor.click()
    URL.revokeObjectURL(url)
  }

  const positionsByAccount = useMemo(() => {
    const grouped = new Map<string, PositionRow[]>()
    for (const position of positions) {
      const list = grouped.get(position.account_id) ?? []
      list.push(position)
      grouped.set(position.account_id, list)
    }
    return [...grouped.entries()].sort(([left], [right]) => left.localeCompare(right))
  }, [positions])

  return (
    <Box data-testid="orders-page">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="h5">订单与成交</Typography>
          <Typography variant="body2" color="text.secondary">
            按账户/策略归属查看；默认今日，支持导出；总持仓按账户分组。
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
          <TextField select size="small" label="账户" value={accountId}
            onChange={(event) => { setAccountId(event.target.value); setPage(0) }}
            sx={{ minWidth: 170 }}>
            <MenuItem value="">全部账户</MenuItem>
            {accounts.map((account) => (
              <MenuItem key={account.id} value={account.id}>{account.name} · {account.id}</MenuItem>
            ))}
          </TextField>
          <TextField select size="small" label="策略" value={strategyId}
            onChange={(event) => updateStrategy(event.target.value)} sx={{ minWidth: 190 }}>
            <MenuItem value="">全部策略</MenuItem>
            {strategies.map((strategy) => (
              <MenuItem key={strategy.id} value={strategy.id}>{strategy.name} · {strategy.id}</MenuItem>
            ))}
          </TextField>
          <TextField select size="small" label="时间" value={range}
            onChange={(event) => { setRange(event.target.value as 'TODAY' | 'ALL'); setPage(0) }}
            sx={{ width: 110 }}>
            <MenuItem value="TODAY">今日</MenuItem>
            <MenuItem value="ALL">全部</MenuItem>
          </TextField>
          {tab === 0 && <TextField select size="small" label="状态" value={status}
            onChange={(event) => { setStatus(event.target.value); setPage(0) }} sx={{ width: 120 }}>
            <MenuItem value="ALL">全部</MenuItem>
            <MenuItem value="OPEN">未完成</MenuItem>
            <MenuItem value="FILLED">已成交</MenuItem>
            <MenuItem value="CANCELED">已撤</MenuItem>
            <MenuItem value="REJECTED">拒绝</MenuItem>
          </TextField>}
          {tab === 0 && (
            <>
              <Button variant="outlined" color="warning" disabled={!selected.length}
                onClick={() => void cancelMany(orders.filter((order) => selected.includes(order.id)))}>
                撤选中 ({selected.length})
              </Button>
              <Button variant="outlined" color="warning" disabled={orderTotal === 0}
                onClick={() => void cancelFiltered()}>撤当前筛选 ({orderTotal})</Button>
            </>
          )}
          <Button variant="outlined" onClick={exportCsv} disabled={loading}>导出 CSV</Button>
        </Stack>
      </Stack>
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
        <Chip size="small" label={strategyId ? `策略 ${strategyId}` : '全部策略'} />
        <FreshnessBadge asOf={asOf} label="订单/成交" />
      </Stack>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {batchMessage && <Alert severity="info" sx={{ mb: 2 }}
        onClose={() => setBatchMessage('')}>{batchMessage}</Alert>}
      <Card variant="outlined">
        <Tabs value={tab} onChange={(_, value) => { setTab(value); setPage(0) }}>
          <Tab label={`订单 (${orderTotal})`} />
          <Tab label={`成交 (${tradeTotal})`} />
          <Tab label={`总持仓 (${positions.length})`} />
        </Tabs>
        <Divider />
        {loading ? <PageSkeleton /> : tab === 0 ? (
          <DataTable testId="orders-table">
            <TableHead><TableRow>
              <TableCell padding="checkbox">
                <Checkbox size="small"
                  checked={orders.length > 0 && orders.every((order) => selected.includes(order.id))}
                  indeterminate={selected.length > 0
                    && !orders.every((order) => selected.includes(order.id))}
                  onChange={(_, checked) => setSelected(checked
                    ? orders.map((order) => order.id) : [])} />
              </TableCell>
              <TableCell>订单</TableCell><TableCell>账户</TableCell><TableCell>策略</TableCell>
              <TableCell>合约</TableCell><TableCell>方向</TableCell><TableCell align="right">价格</TableCell>
              <TableCell align="right">数量/成交</TableCell><TableCell>状态</TableCell>
              <TableCell>来源/柜台</TableCell><TableCell>环境</TableCell><TableCell>时间</TableCell>
              <TableCell>操作</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {orders.map((order) => (
                <TableRow key={order.client_order_id} hover>
                  <TableCell padding="checkbox">
                    <Checkbox size="small" checked={selected.includes(order.id)}
                      onChange={(_, checked) => setSelected((current) => checked
                        ? [...current, order.id]
                        : current.filter((id) => id !== order.id))} />
                  </TableCell>
                  <TableCell>{order.client_order_id}</TableCell>
                  <TableCell>{order.account_id}</TableCell>
                  <TableCell>{order.strategy_id ?? 'MANUAL'}</TableCell>
                  <TableCell>{order.instrument_id}</TableCell>
                  <TableCell>{order.side === 'B' ? '买' : '卖'} {order.offset_flag}</TableCell>
                  <TableCell align="right">{Number(order.price).toFixed(4)}</TableCell>
                  <TableCell align="right">{order.qty} / {order.filled_qty}</TableCell>
                  <TableCell><Chip size="small" label={order.status} color={statusColor(order.status)} /></TableCell>
                  <TableCell>{order.source} · {order.venue}</TableCell>
                  <TableCell>{order.environment ?? '-'}</TableCell>
                  <TableCell>{formatDateTime(order.created_at)}</TableCell>
                  <TableCell>
                    <Button size="small" onClick={() => void openDetail(order)}>详情</Button>
                    {['OPEN', 'NEW', 'PARTIAL'].includes(order.status) ? (
                      <Button size="small" variant="outlined" color="warning"
                        disabled={cancelStates[order.id] === '撤单中'}
                        onClick={() => void cancelOrder(order)}>撤单</Button>
                    ) : <Typography variant="caption" color="text.secondary">
                      {cancelStates[order.id] ?? '—'}
                    </Typography>}
                    {cancelStates[order.id] && ['OPEN', 'NEW', 'PARTIAL'].includes(order.status)
                      && <Typography variant="caption" display="block" color="text.secondary">
                        {cancelStates[order.id]}
                      </Typography>}
                  </TableCell>
                </TableRow>
              ))}
              {!orders.length && <TableRow><TableCell colSpan={13}>没有订单</TableCell></TableRow>}
            </TableBody>
          </DataTable>
        ) : tab === 1 ? (
          <DataTable>
            <TableHead><TableRow>
              <TableCell>成交</TableCell><TableCell>订单</TableCell><TableCell>账户</TableCell>
              <TableCell>归属</TableCell><TableCell>合约</TableCell><TableCell>方向</TableCell>
              <TableCell align="right">价格</TableCell><TableCell align="right">数量</TableCell>
              <TableCell align="right">费用</TableCell>
              <TableCell>柜台/交易所</TableCell><TableCell>环境</TableCell><TableCell>时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {trades.map((trade) => (
                <TableRow key={trade.trade_id}>
                  <TableCell><Typography variant="caption">{trade.trade_id}</Typography></TableCell>
                  <TableCell>{trade.client_order_id}</TableCell>
                  <TableCell>{trade.account_id}</TableCell>
                  <TableCell>{trade.strategy_id ?? 'MANUAL/UNASSIGNED'}</TableCell>
                  <TableCell>{trade.instrument_id}</TableCell>
                  <TableCell>{trade.side === 'B' ? '买' : '卖'}</TableCell>
                  <TableCell align="right">{Number(trade.price).toFixed(4)}</TableCell>
                  <TableCell align="right">{trade.qty}</TableCell>
                  <TableCell align="right">{Number(trade.fee ?? 0).toFixed(2)}</TableCell>
                  <TableCell>{trade.counterparty_id ?? '-'} · {trade.exchange ?? '-'}</TableCell>
                  <TableCell>{trade.environment ?? '-'}</TableCell>
                  <TableCell>{formatDateTime(trade.created_at)}</TableCell>
                </TableRow>
              ))}
              {!trades.length && <TableRow><TableCell colSpan={12}>没有成交</TableCell></TableRow>}
            </TableBody>
          </DataTable>
        ) : (
          <DataTable>
            <TableHead><TableRow>
              <TableCell>账户</TableCell><TableCell>合约</TableCell>
              <TableCell align="right">多</TableCell><TableCell align="right">空</TableCell>
              <TableCell align="right">净</TableCell><TableCell align="right">均价</TableCell>
              <TableCell>更新时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {positionsByAccount.map(([account, rows]) => (
                <Fragment key={account}>
                  <TableRow>
                    <TableCell colSpan={7} sx={{ bgcolor: 'action.hover' }}>
                      <Typography variant="subtitle2">{account}</Typography>
                    </TableCell>
                  </TableRow>
                  {rows.map((position) => (
                    <TableRow key={`${position.account_id}-${position.instrument_id}`}>
                      <TableCell>{position.account_id}</TableCell>
                      <TableCell>{position.instrument_id}</TableCell>
                      <TableCell align="right">{position.long_qty}</TableCell>
                      <TableCell align="right">{position.short_qty}</TableCell>
                      <TableCell align="right">{position.long_qty - position.short_qty}</TableCell>
                      <TableCell align="right">{Number(position.avg_price).toFixed(4)}</TableCell>
                      <TableCell>{position.updated_at ? formatDateTime(position.updated_at) : '-'}</TableCell>
                    </TableRow>
                  ))}
                </Fragment>
              ))}
              {!positions.length && <TableRow><TableCell colSpan={7}>没有持仓</TableCell></TableRow>}
            </TableBody>
          </DataTable>
        )}
        {tab < 2 && <TablePagination component="div" count={tab === 0 ? orderTotal : tradeTotal}
          page={page} rowsPerPage={size} onPageChange={(_, value) => setPage(value)}
          onRowsPerPageChange={(event) => { setSize(Number(event.target.value)); setPage(0) }}
          rowsPerPageOptions={[10, 20, 50, 100]} />}
      </Card>

      <Dialog open={Boolean(detailOrder)} onClose={() => setDetailOrder(null)}
        fullWidth maxWidth="md">
        <DialogTitle>
          订单 {detailOrder?.client_order_id} · {detailOrder?.instrument_id}
        </DialogTitle>
        <DialogContent>
          {detailOrder && (
            <Stack spacing={2} sx={{ mt: 0.5 }}>
              <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(3, 1fr)' }, gap: 1.5 }}>
                <Detail label="账户" value={detailOrder.account_id} />
                <Detail label="策略" value={detailOrder.strategy_id ?? 'MANUAL'} />
                <Detail label="状态" value={detailOrder.status} />
                <Detail label="方向" value={`${detailOrder.side === 'B' ? '买' : '卖'} ${detailOrder.offset_flag ?? ''}`} />
                <Detail label="价格" value={Number(detailOrder.price).toFixed(4)} />
                <Detail label="数量" value={`${detailOrder.filled_qty}/${detailOrder.qty}`} />
                <Detail label="来源/柜台" value={`${detailOrder.source} · ${detailOrder.venue}`} />
                <Detail label="环境" value={detailOrder.environment ?? '—'} />
                <Detail label="柜台订单号" value={detailOrder.exchange_order_id || '—'} />
                <Detail label="撤单次数" value={`${detailOrder.cancel_attempts ?? 0}`} />
                <Detail label="创建时间" value={formatDateTime(detailOrder.created_at)} />
              </Box>
              {detailOrder.error_msg && (
                <Alert severity="error">拒单/错误：{detailOrder.error_msg}</Alert>
              )}
              <Typography variant="subtitle2">成交明细</Typography>
              <DataTable>
                <TableHead><TableRow>
                  <TableCell>成交</TableCell><TableCell>价格</TableCell>
                  <TableCell align="right">数量</TableCell><TableCell align="right">费用</TableCell>
                  <TableCell>柜台/交易所</TableCell><TableCell>时间</TableCell>
                </TableRow></TableHead>
                <TableBody>
                  {detailTrades.map((trade) => (
                    <TableRow key={trade.trade_id}>
                      <TableCell>{trade.trade_id}</TableCell>
                      <TableCell>{Number(trade.price).toFixed(4)}</TableCell>
                      <TableCell align="right">{trade.qty}</TableCell>
                      <TableCell align="right">{Number(trade.fee ?? 0).toFixed(2)}</TableCell>
                      <TableCell>{trade.counterparty_id ?? '—'} · {trade.exchange ?? '—'}</TableCell>
                      <TableCell>{formatDateTime(trade.created_at)}</TableCell>
                    </TableRow>
                  ))}
                  {!detailTrades.length && (
                    <TableRow><TableCell colSpan={6} align="center">
                      {detailLoading ? '加载中…' : '无成交'}
                    </TableCell></TableRow>
                  )}
                </TableBody>
              </DataTable>
            </Stack>
          )}
        </DialogContent>
        <DialogActions>
          {detailOrder && ['OPEN', 'NEW', 'PARTIAL'].includes(detailOrder.status) && (
            <Button color="warning" variant="outlined"
              onClick={async () => { await cancelOrder(detailOrder); setDetailOrder(null) }}>
              撤单
            </Button>
          )}
          <Button onClick={() => setDetailOrder(null)}>关闭</Button>
        </DialogActions>
      </Dialog>
    </Box>
  )
}

function Detail({ label, value }: { label: string; value: string }) {
  return (
    <Box>
      <Typography variant="caption" color="text.secondary">{label}</Typography>
      <Typography variant="body2">{value}</Typography>
    </Box>
  )
}
