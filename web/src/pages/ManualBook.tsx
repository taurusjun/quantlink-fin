import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
import { isTickAligned, roundToTick } from '../utils/format'
import PageSkeleton from '../components/PageSkeleton'
import { useConfirm } from '../components/ConfirmDialog'
import { scopedTickKey, useMarketData, useMarketEvent } from '../hooks/useMarketData'
import {
  Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent,
  DialogTitle, Divider, FormControlLabel, MenuItem, Stack, Switch, Tab,
  Table, TableBody, TableCell, TableHead, TableRow, Tabs,
  TextField, Typography,
} from '@mui/material'
import Autocomplete from '@mui/material/Autocomplete'

type Book = {
  book_id: string
  book_type: string
  account_id: string
  display_name: string
  account_name?: string
}

type Position = {
  book_id: string
  account_id: string
  instrument_id: string
  exchange?: string
  counterparty_id?: string
  today_long?: number
  today_short?: number
  yesterday_long?: number
  yesterday_short?: number
  long_qty: number
  short_qty: number
  avg_price: number
  realized_pnl?: number
  fees?: number
  updated_at?: string
}

type Order = {
  client_order_id: number
  book_id: string
  account_id: string
  instrument_id: string
  side: string
  offset_flag?: string
  price: number
  qty: number
  filled_qty: number
  status: string
  source: string
  venue: string
  environment?: string
  created_at: string
}

type Trade = {
  trade_id: string
  client_order_id: number
  book_id: string
  account_id: string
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

type Overview = {
  asOf: string
  books: Book[]
  positions: Position[]
  orders: Order[]
  trades: Trade[]
}

type RuntimeRiskReport = {
  available?: boolean
  asOf?: string
  utilization?: number | null
  source?: string
  limits?: Record<string, number>
  used?: Record<string, number>
  remaining?: Record<string, number>
}

type ManualPreview = {
  allowed: boolean
  reasons: string[]
  warnings: string[]
  requiresConfirmation: boolean
  notional: number
  margin: number
  available: number
  resolvedOffset?: string
  exchange?: string
}

const money = (value: unknown) => {
  const number = typeof value === 'number' ? value : Number(value ?? 0)
  return Number.isFinite(number) ? number.toFixed(2) : '0.00'
}

const statusColor = (value: string): 'success' | 'warning' | 'error' | 'default' => {
  if (['FILLED', 'CANCELED'].includes(value)) return 'success'
  if (['REJECTED', 'FAILED', 'SEND_FAILED', 'CANCEL_FAILED'].includes(value)) return 'error'
  if (['NEW', 'OPEN', 'PARTIAL', 'CANCEL_REQUESTED', 'SENT'].includes(value)) return 'warning'
  return 'default'
}

const isOpen = (status: string) =>
  ['NEW', 'OPEN', 'PARTIAL', 'SENT', 'CANCEL_REQUESTED', 'ACK_TIMEOUT', 'CANCEL_FAILED']
    .includes(status)

export default function ManualBook() {
  const confirm = useConfirm()
  const { ticks } = useMarketData()
  const [data, setData] = useState<Overview | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [tab, setTab] = useState(0)
  const [busyId, setBusyId] = useState<number | null>(null)
  const [close, setClose] = useState<Position | null>(null)
  const [closeSide, setCloseSide] = useState('S')
  const [closeQty, setCloseQty] = useState('0')
  const [closePrice, setClosePrice] = useState('0')
  const [closePreview, setClosePreview] = useState<ManualPreview | null>(null)
  const [closeConfirm, setCloseConfirm] = useState(false)
  const [closeBusy, setCloseBusy] = useState(false)
  const [newOpen, setNewOpen] = useState(false)
  const [newAccount, setNewAccount] = useState('')
  const [newInstrument, setNewInstrument] = useState('au2612')
  const [newSide, setNewSide] = useState('B')
  const [newOffset, setNewOffset] = useState('OPEN')
  const [newPrice, setNewPrice] = useState('0')
  const newPriceTouched = useRef(false)
  const [newQty, setNewQty] = useState('1')
  const [newTif, setNewTif] = useState('DAY')
  const [newQuote, setNewQuote] = useState<{
    instrumentId: string
    exchange: string
    lastPrice: number
    bidPrice: number
    askPrice: number
    timestampMs: number
    counterpartyId?: string
  } | null>(null)
  const [newPreview, setNewPreview] = useState<ManualPreview | null>(null)
  const [newConfirm, setNewConfirm] = useState(false)
  const [newBusy, setNewBusy] = useState(false)
  const [instruments, setInstruments] = useState<Array<{ id: string; active?: boolean }>>([])
  const [riskLimit, setRiskLimit] = useState<Record<string, unknown> | null>(null)
  const [runtimeRisk, setRuntimeRisk] = useState<RuntimeRiskReport | null>(null)
  const [reduceOnly, setReduceOnly] = useState(false)
  const [reduceAccount, setReduceAccount] = useState('')
  const [reduceState, setReduceState] = useState<Record<string, string>>({})
  const [reduceBusy, setReduceBusy] = useState(false)

  const [venueByAccount, setVenueByAccount] = useState<Record<string, string>>({})

  useEffect(() => {
    apiGet<Array<{ account_id: string; venue_id: string; status: string }>>('/api/v1/execution/contexts')
      .then((rows) => {
        const map: Record<string, string> = {}
        for (const row of rows) {
          if (row.status === 'RUNNING' && row.account_id && row.venue_id) {
            map[row.account_id] = row.venue_id
          }
        }
        setVenueByAccount(map)
      })
      .catch(() => setVenueByAccount({}))
  }, [])

  const venueForAccount = (account: string) => venueByAccount[account] ?? ''

  const load = useCallback(() => {
    setLoading(true)
    setError('')
    apiGet<Overview>('/api/v1/manual-book')
      .then(setData)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '手工簿加载失败'))
      .finally(() => setLoading(false))
  }, [])

  const reloadQuiet = useCallback(() => {
    apiGet<Overview>('/api/v1/manual-book')
      .then(setData)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '手工簿刷新失败'))
  }, [])
  const wsReload = useRef<number | undefined>(undefined)
  useMarketEvent((payload) => {
    const type = String(payload.type ?? '')
    if (!['strategy-view', 'account_position', 'account_snapshot'].includes(type)) return
    if (wsReload.current) window.clearTimeout(wsReload.current)
    wsReload.current = window.setTimeout(reloadQuiet, 400)
  })
  useEffect(() => () => {
    if (wsReload.current) window.clearTimeout(wsReload.current)
  }, [])

  const loadState = useCallback(() => {
    apiGet<Record<string, string>>('/api/v1/emergency/state')
      .then(setReduceState)
      .catch(() => setReduceState({}))
  }, [])

  useEffect(() => {
    load()
    loadState()
  }, [load, loadState])

  useEffect(() => {
    apiGet<Array<{ id: string; active?: boolean }>>('/api/v1/instruments')
      .then((rows) => setInstruments(rows.filter((row) => row.active !== false)))
      .catch(() => setInstruments([]))
    apiGet<Record<string, string>>('/api/v1/emergency/state')
      .then((state) => setReduceOnly(state.reduce_only === 'true'))
      .catch(() => setReduceOnly(false))
  }, [])

  useEffect(() => {
    if (!newAccount) { setRiskLimit(null); setRuntimeRisk(null); return }
    apiGet<Record<string, unknown>>(`/api/v1/account-risk-limits/${encodeURIComponent(newAccount)}`)
      .then(setRiskLimit)
      .catch(() => setRiskLimit(null))
    apiGet<RuntimeRiskReport>(
      `/api/v1/strategy-runtime/risk-report?accountId=${encodeURIComponent(newAccount)}`)
      .then(setRuntimeRisk)
      .catch(() => setRuntimeRisk(null))
  }, [newAccount])

  useEffect(() => {
    if (reduceOnly && newOffset === 'OPEN') setNewOffset('CLOSE')
  }, [reduceOnly, newOffset])

  useEffect(() => {
    if (!newOpen || !newAccount || !newInstrument) {
      setNewQuote(null)
      return
    }
    let cancelled = false
    apiGet<{
      instrumentId: string
      exchange: string
      lastPrice: number
      bidPrice: number
      askPrice: number
      timestampMs: number
      counterpartyId?: string
    }>(`/api/v1/manual-book/quote?accountId=${encodeURIComponent(newAccount)}&instrumentId=${encodeURIComponent(newInstrument)}`)
      .then((quote) => {
        if (cancelled) return
        setNewQuote(quote)
        // Only seed the order price before the trader edits it. Live quotes
        // are displayed separately and must never overwrite manual input.
        if (!newPriceTouched.current && quote.lastPrice > 0) {
          setNewPrice(String(quote.lastPrice))
        }
      })
      .catch(() => { /* no scoped quote: keep manual price */ })
    return () => { cancelled = true }
  }, [newOpen, newAccount, newInstrument])

  const newQuoteKey = newQuote
    ? scopedTickKey(newQuote.counterpartyId ?? venueForAccount(newAccount),
      newQuote.exchange ?? '', newInstrument)
    : ''
  const liveNewQuote = newQuoteKey ? ticks[newQuoteKey] : undefined
  const displayedNewQuote = liveNewQuote ?? newQuote
  const applyNewPrice = (value: number | undefined) => {
    if (!Number.isFinite(value) || !value || value <= 0) return
    newPriceTouched.current = true
    setNewPrice(String(value))
    setNewPreview(null)
  }
  const resetNewPrice = () => {
    newPriceTouched.current = false
    setNewPrice('0')
  }
  const newTickSize = Number((newPreview as { tickSize?: number } | null)?.tickSize ?? 0)
  const newPriceValue = Number(newPrice)
  const newPriceAligned = !newTickSize
    || (Number.isFinite(newPriceValue) && isTickAligned(newPriceValue, newTickSize))
  const instrumentIds = instruments.map((row) => row.id)
  const instrumentKnown = instrumentIds.length === 0 || instrumentIds.includes(newInstrument)
  const openBlocked = reduceOnly && newOffset === 'OPEN'
  const limitNotional = Number(riskLimit?.max_notional ?? riskLimit?.maxNotional ?? 0)
  const limitGross = Number(riskLimit?.max_gross_position ?? riskLimit?.maxGrossPosition ?? 0)
  const riskUtilization = Number(runtimeRisk?.utilization ?? 0)
  const riskReported = Boolean(runtimeRisk?.available)
  const riskBlocked = riskReported && riskUtilization >= 1
  const riskTone = riskUtilization >= 1 ? 'error'
    : riskUtilization >= 0.8 ? 'warning' : 'info' 

  useEffect(() => {
    if (!reduceAccount && data?.books.length) setReduceAccount(data.books[0].account_id)
  }, [data, reduceAccount])

  const openOrders = useMemo(
    () => (data?.orders ?? []).filter((order) => isOpen(order.status)), [data])
  const manualAccounts = useMemo(
    () => [...new Set((data?.books ?? []).map((book) => book.account_id))]
      .filter((account) => account !== 'SIMLOCAL-001')
      .sort((left, right) => left.localeCompare(right)),
    [data])

  const cancel = async (order: Order) => {
    if (!(await confirm({
      title: '撤销手工单',
      message: `撤单 ${order.client_order_id}？只撤 MANUAL book 订单。`,
      confirmLabel: '撤单',
      danger: true,
    }))) return
    setBusyId(order.client_order_id)
    try {
      const result = await apiPost<{ status: string; published: boolean }>(
        `/api/v1/manual-book/orders/${order.client_order_id}/cancel`, {})
      setMessage(`撤单 ${order.client_order_id}: ${result.status}${result.published ? '' : '（Aeron 未连接）'}`)
      load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '撤单失败')
    } finally {
      setBusyId(null)
    }
  }

  const openClose = (position: Position) => {
    const long = Number(position.long_qty ?? 0)
    const short = Number(position.short_qty ?? 0)
    const side = long > 0 ? 'S' : 'B'
    const qty = long > 0 ? long : short
    setClose(position)
    setCloseSide(side)
    setCloseQty(String(qty))
    setClosePrice(String(position.avg_price ?? 0))
    setClosePreview(null)
    setCloseConfirm(false)
  }

  const previewClose = async () => {
    if (!close) return
    setCloseBusy(true)
    setError('')
    try {
      const preview = await apiPost<ManualPreview>('/api/v1/manual/orders/preview', {
        accountId: close.account_id,
        instrumentId: close.instrument_id,
        side: closeSide,
        price: Number(closePrice),
        qty: Number(closeQty),
        exchange: close.counterparty_id,
        offset: 'CLOSE',
        timeInForce: 'DAY',
        orderType: 'LIMIT',
        reduceOnly: true,
      })
      setClosePreview(preview)
      setCloseConfirm(false)
      if (!preview.allowed) setError(`预览未通过：${preview.reasons.join('；')}`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '平仓预览失败')
    } finally {
      setCloseBusy(false)
    }
  }

  const submitClose = async () => {
    if (!close || !closePreview?.allowed) return
    if (closePreview.requiresConfirmation && !closeConfirm) {
      setError('名义金额超过阈值，请勾选二次确认')
      return
    }
    setCloseBusy(true)
    try {
      const result = await apiPost<{ clientOrderId: number; status: string }>(
        '/api/v1/manual/orders', {
          accountId: close.account_id,
          instrumentId: close.instrument_id,
          side: closeSide,
          price: Number(closePrice),
          qty: Number(closeQty),
          exchange: close.counterparty_id,
          offset: 'CLOSE',
          timeInForce: 'DAY',
          orderType: 'LIMIT',
          reduceOnly: true,
          confirm: true,
        })
      setMessage(`平仓单 ${result.clientOrderId}: ${result.status}`)
      setClose(null)
      setClosePreview(null)
      load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '平仓提交失败')
    } finally {
      setCloseBusy(false)
    }
  }

  const toggleReduceOnly = async (enabled: boolean) => {
    if (!reduceAccount) return
    setReduceBusy(true)
    setError('')
    try {
      await apiPost('/api/v1/emergency/reduce-only', { accountId: reduceAccount, enabled })
      setMessage(`${reduceAccount} 只减仓：${enabled ? '开启' : '关闭'}`)
      loadState()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '只减仓切换失败')
    } finally {
      setReduceBusy(false)
    }
  }

  const newOrderPayload = () => ({
    accountId: newAccount,
    instrumentId: newInstrument,
    side: newSide,
    price: Number(newPrice),
    qty: Number(newQty),
    exchange: venueForAccount(newAccount),
    offset: newOffset,
    timeInForce: newTif,
    orderType: 'LIMIT',
  })

  const openNewOrder = () => {
    const preferred = manualAccounts[0] ?? ''
    setNewAccount(preferred)
    setNewInstrument('au2612')
    setNewSide('B')
    setNewOffset('OPEN')
    resetNewPrice()
    setNewQty('1')
    setNewTif('DAY')
    setNewPreview(null)
    setNewConfirm(false)
    setNewOpen(true)
  }

  const previewNewOrder = async () => {
    if (!newAccount) return
    setNewBusy(true)
    setError('')
    try {
      const preview = await apiPost<ManualPreview>('/api/v1/manual/orders/preview', newOrderPayload())
      setNewPreview(preview)
      setNewConfirm(false)
      if (!preview.allowed) setError(`预览未通过：${preview.reasons.join('；')}`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '手工单预览失败')
    } finally {
      setNewBusy(false)
    }
  }

  const submitNewOrder = async () => {
    if (!newPreview?.allowed) return
    if (newPreview.requiresConfirmation && !newConfirm) {
      setError('名义金额超过阈值，请勾选二次确认')
      return
    }
    setNewBusy(true)
    try {
      const result = await apiPost<{ clientOrderId: number; status: string }>(
        '/api/v1/manual/orders', { ...newOrderPayload(), confirm: true })
      setMessage(`手工单 ${result.clientOrderId}: ${result.status}`)
      setNewOpen(false)
      setNewPreview(null)
      load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '手工单提交失败')
    } finally {
      setNewBusy(false)
    }
  }

  const reduceOn = reduceState[`reduce_only:account:${reduceAccount}`] === 'true'
    || reduceState['reduce_only'] === 'true'

  return (
    <Box data-testid="manual-book-page">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="h5">手工簿</Typography>
          <Typography variant="body2" color="text.secondary">
            独立 MANUAL book；不进入策略排名或自动收盘。撤单/平仓只作用于本簿。
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap alignItems="center">
          <Chip size="small" label={`${data?.books.length ?? 0} 个手工簿`} />
          <Chip size="small" label={`${openOrders.length} 个未完成订单`} />
          <Button size="small" variant="contained" onClick={openNewOrder}>新建手工单</Button>
          <Button size="small" variant="outlined" onClick={load}>刷新</Button>
        </Stack>
      </Stack>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {message && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setMessage('')}>{message}</Alert>}

      <Card variant="outlined" sx={{ mb: 2 }}>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ xs: 'stretch', md: 'center' }}
          sx={{ p: 2 }}>
          <Typography variant="subtitle2">账户只减仓</Typography>
          <TextField select size="small" label="账户" value={reduceAccount}
            onChange={(event) => setReduceAccount(event.target.value)} sx={{ minWidth: 200 }}>
            {manualAccounts.map((account) => (
              <MenuItem key={account} value={account}>{account}</MenuItem>
            ))}
          </TextField>
          <FormControlLabel control={<Switch checked={reduceOn} disabled={reduceBusy || !reduceAccount}
            onChange={(event) => toggleReduceOnly(event.target.checked)} />}
            label={reduceOn ? '只减仓中（禁止开仓）' : '允许双边交易'} />
          <Typography variant="caption" color="text.secondary">
            只减仓作用于该账户全部策略与手工单；开启时自动撤开仓挂单。
          </Typography>
        </Stack>
      </Card>

      <Card variant="outlined">
        <Tabs value={tab} onChange={(_, value) => setTab(value)}>
          <Tab label={`持仓 (${data?.positions.length ?? 0})`} />
          <Tab label={`订单 (${data?.orders.length ?? 0})`} />
          <Tab label={`成交 (${data?.trades.length ?? 0})`} />
        </Tabs>
        <Divider />
        {loading ? <PageSkeleton /> : tab === 0 ? (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>账户 / 簿</TableCell><TableCell>合约</TableCell>
              <TableCell align="right">多</TableCell><TableCell align="right">空</TableCell>
              <TableCell align="right">均价</TableCell><TableCell align="right">已实现</TableCell>
              <TableCell align="right">费用</TableCell><TableCell>更新</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {(data?.positions ?? []).map((position) => (
                <TableRow key={`${position.book_id}-${position.account_id}-${position.instrument_id}`}>
                  <TableCell>
                    <Typography variant="body2">{position.account_id}</Typography>
                    <Typography variant="caption" color="text.secondary">{position.book_id}</Typography>
                  </TableCell>
                  <TableCell>{position.instrument_id} · {position.exchange ?? '-'}</TableCell>
                  <TableCell align="right">{position.long_qty}</TableCell>
                  <TableCell align="right">{position.short_qty}</TableCell>
                  <TableCell align="right">{money(position.avg_price)}</TableCell>
                  <TableCell align="right">{money(position.realized_pnl)}</TableCell>
                  <TableCell align="right">{money(position.fees)}</TableCell>
                  <TableCell>{position.updated_at ?? '-'}</TableCell>
                  <TableCell align="right">
                    <Button size="small" variant="outlined"
                      disabled={Number(position.long_qty) + Number(position.short_qty) <= 0}
                      onClick={() => openClose(position)}>平仓</Button>
                  </TableCell>
                </TableRow>
              ))}
              {!data?.positions.length && <TableRow><TableCell colSpan={9}>没有手工簿持仓</TableCell></TableRow>}
            </TableBody>
          </Table>
        ) : tab === 1 ? (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>订单</TableCell><TableCell>账户</TableCell><TableCell>合约</TableCell>
              <TableCell>方向</TableCell><TableCell align="right">价格</TableCell>
              <TableCell align="right">数量/成交</TableCell><TableCell>状态</TableCell>
              <TableCell>环境</TableCell><TableCell>时间</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {(data?.orders ?? []).map((order) => (
                <TableRow key={order.client_order_id}>
                  <TableCell>{order.client_order_id}</TableCell>
                  <TableCell>{order.account_id}</TableCell>
                  <TableCell>{order.instrument_id}</TableCell>
                  <TableCell>{order.side === 'B' ? '买' : '卖'} {order.offset_flag}</TableCell>
                  <TableCell align="right">{money(order.price)}</TableCell>
                  <TableCell align="right">{order.qty} / {order.filled_qty}</TableCell>
                  <TableCell><Chip size="small" label={order.status} color={statusColor(order.status)} /></TableCell>
                  <TableCell>{order.environment ?? '-'}</TableCell>
                  <TableCell>{order.created_at}</TableCell>
                  <TableCell align="right">
                    {isOpen(order.status) && (
                      <Button size="small" color="warning" disabled={busyId === order.client_order_id}
                        onClick={() => cancel(order)}>撤单</Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {!data?.orders.length && <TableRow><TableCell colSpan={10}>没有手工簿订单</TableCell></TableRow>}
            </TableBody>
          </Table>
        ) : (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>成交</TableCell><TableCell>订单</TableCell><TableCell>账户</TableCell>
              <TableCell>合约</TableCell><TableCell>方向</TableCell>
              <TableCell align="right">价格</TableCell><TableCell align="right">数量</TableCell>
              <TableCell align="right">费用</TableCell><TableCell>环境</TableCell><TableCell>时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(data?.trades ?? []).map((trade) => (
                <TableRow key={trade.trade_id}>
                  <TableCell><Typography variant="caption">{trade.trade_id}</Typography></TableCell>
                  <TableCell>{trade.client_order_id}</TableCell>
                  <TableCell>{trade.account_id}</TableCell>
                  <TableCell>{trade.instrument_id}</TableCell>
                  <TableCell>{trade.side === 'B' ? '买' : '卖'}</TableCell>
                  <TableCell align="right">{money(trade.price)}</TableCell>
                  <TableCell align="right">{trade.qty}</TableCell>
                  <TableCell align="right">{money(trade.fee)}</TableCell>
                  <TableCell>{trade.environment ?? '-'}</TableCell>
                  <TableCell>{trade.created_at}</TableCell>
                </TableRow>
              ))}
              {!data?.trades.length && <TableRow><TableCell colSpan={10}>没有手工簿成交</TableCell></TableRow>}
            </TableBody>
          </Table>
        )}
      </Card>

      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
        asOf {data?.asOf ? new Date(data.asOf).toLocaleString('zh-CN') : '-'}
      </Typography>

      <Dialog open={newOpen} onClose={() => !newBusy && setNewOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>新建手工单</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Alert severity="info">手工单进入 MANUAL book，不进入策略排名或策略自动收盘。</Alert>
            <TextField select label="账户" value={newAccount}
              onChange={(event) => {
                setNewAccount(event.target.value)
                resetNewPrice()
                setNewPreview(null)
              }} fullWidth>
              {manualAccounts.map((account) => (
                <MenuItem key={account} value={account}>{account}</MenuItem>
              ))}
            </TextField>
            <Autocomplete freeSolo options={instrumentIds} value={newInstrument}
              onChange={(_, value) => {
                setNewInstrument(value ?? '')
                resetNewPrice()
                setNewPreview(null)
              }}
              onInputChange={(_, value) => {
                if (value === newInstrument) return
                setNewInstrument(value)
                resetNewPrice()
                setNewPreview(null)
              }}
              renderInput={(params) => (
                <TextField {...params} label="合约" fullWidth
                  error={!instrumentKnown}
                  helperText={instrumentKnown ? '支持输入代码筛选' : '合约不存在或未启用'} />
              )} />
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
              <Typography variant="caption" color="text.secondary">当前行情</Typography>
              <Chip size="small" variant="outlined" clickable
                disabled={!(displayedNewQuote?.lastPrice && displayedNewQuote.lastPrice > 0)}
                label={`最新 ${displayedNewQuote?.lastPrice ? money(displayedNewQuote.lastPrice) : '--'}`}
                onClick={() => applyNewPrice(displayedNewQuote?.lastPrice)} />
              <Chip size="small" variant="outlined" clickable
                disabled={!(displayedNewQuote?.bidPrice && displayedNewQuote.bidPrice > 0)}
                label={`买一 ${displayedNewQuote?.bidPrice ? money(displayedNewQuote.bidPrice) : '--'}`}
                onClick={() => applyNewPrice(displayedNewQuote?.bidPrice)} />
              <Chip size="small" variant="outlined" clickable
                disabled={!(displayedNewQuote?.askPrice && displayedNewQuote.askPrice > 0)}
                label={`卖一 ${displayedNewQuote?.askPrice ? money(displayedNewQuote.askPrice) : '--'}`}
                onClick={() => applyNewPrice(displayedNewQuote?.askPrice)} />
              <Typography variant="caption" color="text.secondary">点击填入委托价</Typography>
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField select label="方向" value={newSide}
                onChange={(event) => { setNewSide(event.target.value); setNewPreview(null) }} sx={{ width: 120 }}>
                <MenuItem value="B">买</MenuItem>
                <MenuItem value="S">卖</MenuItem>
              </TextField>
              <TextField select label="开平" value={newOffset}
                onChange={(event) => { setNewOffset(event.target.value); setNewPreview(null) }} sx={{ width: 140 }}>
                <MenuItem value="OPEN" disabled={reduceOnly}>开仓{reduceOnly ? '（只减仓）' : ''}</MenuItem>
                <MenuItem value="CLOSE">平仓</MenuItem>
                <MenuItem value="CLOSE_TODAY">平今</MenuItem>
              </TextField>
              <TextField label="委托价格" value={newPrice}
                error={!newPriceAligned}
                helperText={newTickSize > 0
                  ? `最小变动 ${newTickSize}${newPriceAligned ? '' : '，需为整数倍'}`
                  : '手动输入；当前行情见上方'}
                onBlur={() => {
                  if (newTickSize > 0 && Number.isFinite(newPriceValue)) {
                    setNewPrice(String(roundToTick(newPriceValue, newTickSize)))
                  }
                }}
                onChange={(event) => {
                  newPriceTouched.current = true
                  setNewPrice(event.target.value)
                  setNewPreview(null)
                }} fullWidth />
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField label="数量" value={newQty}
                onChange={(event) => { setNewQty(event.target.value); setNewPreview(null) }} sx={{ width: 140 }} />
              <TextField select label="TIF" value={newTif}
                onChange={(event) => { setNewTif(event.target.value); setNewPreview(null) }} sx={{ width: 120 }}>
                <MenuItem value="DAY">DAY</MenuItem>
                <MenuItem value="IOC">IOC</MenuItem>
                <MenuItem value="FOK">FOK</MenuItem>
              </TextField>
              <Typography variant="caption" color="text.secondary" sx={{ alignSelf: 'center' }}>
                柜台：{displayedNewQuote?.counterpartyId ?? venueForAccount(newAccount)}
                {' · '}交易所 {displayedNewQuote?.exchange ?? '-'}
                {displayedNewQuote ? '' : ' · 无 scoped 行情'}
              </Typography>
            </Stack>
            {runtimeRisk?.available && (
              <Alert severity={riskTone as 'error' | 'warning' | 'info'}>
                运行体风控额度：挂单 {Number(runtimeRisk.used?.openOrders ?? 0)}
                /{Number(runtimeRisk.limits?.maxOpenOrders ?? 0)}
                {' · '}成交 {Number(runtimeRisk.used?.tradedQty ?? 0)}
                /{Number(runtimeRisk.limits?.maxTradedQty ?? 0)}
                {' · '}总持仓 {Number(runtimeRisk.used?.grossPosition ?? 0)}
                /{Number(runtimeRisk.limits?.maxGrossPosition ?? 0)}
                {' · '}使用率 {(riskUtilization * 100).toFixed(1)}%
                {riskBlocked ? '（已达上限，禁止开仓）' : ''}
              </Alert>
            )}
            {newPreview && (
              <Alert severity={!newPreview.allowed ? 'error'
                : newPreview.requiresConfirmation ? 'warning' : 'success'}>
                名义 {money(newPreview.notional)} · 保证金 {money(newPreview.margin)}
                {' · '}可用 {money(newPreview.available)}
                {limitNotional > 0 && <><br />账户限额 名义 ≤ {money(limitNotional)}
                  {limitGross > 0 ? ` · 总持仓 ≤ ${limitGross}` : ''}</>}
                <br />
                解析开平 {newPreview.resolvedOffset ?? newOffset} · 交易所 {newPreview.exchange ?? '-'}
                {newPreview.reasons.map((reason) => <div key={reason}>{reason}</div>)}
                {newPreview.warnings.map((warning) => <div key={warning}>{warning}</div>)}
              </Alert>
            )}
            {newPreview?.requiresConfirmation && (
              <FormControlLabel control={<Switch checked={newConfirm}
                onChange={(event) => setNewConfirm(event.target.checked)} />}
                label="名义金额超过阈值，确认提交" />
            )}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setNewOpen(false)} disabled={newBusy}>取消</Button>
          <Button onClick={previewNewOrder}
            disabled={newBusy || !newAccount || !newPriceAligned || !instrumentKnown
              || openBlocked || riskBlocked}>预览</Button>
          <Button variant="contained" onClick={submitNewOrder}
            disabled={newBusy || !newPreview?.allowed || !newPriceAligned
              || !instrumentKnown || openBlocked || riskBlocked}>提交</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={Boolean(close)} onClose={() => !closeBusy && setClose(null)} fullWidth maxWidth="sm">
        <DialogTitle>手工簿平仓 · {close?.instrument_id}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Alert severity="info">
              只平 MANUAL book；账户 {close?.account_id}，簿 {close?.book_id}。
            </Alert>
            <Stack direction="row" spacing={1}>
              <TextField label="方向" value={closeSide} disabled sx={{ width: 100 }} />
              <TextField label="数量" value={closeQty} onChange={(event) => {
                setCloseQty(event.target.value); setClosePreview(null)
              }} sx={{ width: 120 }} />
              <TextField label="价格" value={closePrice} onChange={(event) => {
                setClosePrice(event.target.value); setClosePreview(null)
              }} fullWidth />
            </Stack>
            {closePreview && (
              <Alert severity={closePreview.allowed ? 'success' : 'error'}>
                <Typography variant="body2">
                  名义 {money(closePreview.notional)} · 保证金 {money(closePreview.margin)}
                  {' · '}可用 {money(closePreview.available)}
                </Typography>
                <Typography variant="caption" display="block">
                  解析开平 {closePreview.resolvedOffset ?? 'CLOSE'} · 交易所 {closePreview.exchange ?? '-'}
                </Typography>
                {closePreview.warnings.map((warning) => (
                  <Typography key={warning} variant="caption" display="block">{warning}</Typography>
                ))}
                {closePreview.reasons.map((reason) => (
                  <Typography key={reason} variant="caption" display="block">{reason}</Typography>
                ))}
              </Alert>
            )}
            {closePreview?.requiresConfirmation && (
              <FormControlLabel control={<Switch checked={closeConfirm}
                onChange={(event) => setCloseConfirm(event.target.checked)} />}
                label="我已确认平仓名义金额与方向" />
            )}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setClose(null)} disabled={closeBusy}>取消</Button>
          <Button onClick={previewClose} disabled={closeBusy}>预览</Button>
          <Button variant="contained" disabled={closeBusy || !closePreview?.allowed}
            onClick={submitClose}>提交平仓</Button>
        </DialogActions>
      </Dialog>
    </Box>
  )
}
