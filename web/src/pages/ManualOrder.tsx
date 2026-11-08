import { useEffect, useRef, useState } from 'react'
import { useOnline } from '../hooks/useOnline'
import { useVenues } from '../hooks/useVenues'
import { useRole } from '../hooks/useRole'
import { apiGet, apiPost } from '../api/client'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  MenuItem,
  Stack,
  TextField,
  Typography,
} from '@mui/material'

type ManualOrderResult = {
  clientOrderId: number
  status: string
  source: string
  aeronPublished: boolean
}

type InstrumentOption = {
  id: string
  exchange: string
  instrument_type: string
  active: boolean
  tick_size?: number
  lot_size?: number
  multiplier?: number
}

type TickOption = {
  instrumentId: string
  lastPrice: number
  bidPrice?: number
  askPrice?: number
}

type Preview = {
  allowed: boolean
  reasons: string[]
  warnings: string[]
  requiresConfirmation: boolean
  notional: number
  margin: number
  available: number
  instrumentType: string
  tickSize: number
  lotSize: number
  multiplier: number
  reduceOnly: boolean
  offset?: string
  resolvedOffset?: string
}

const OFFSETS: Array<[string, string]> = [
  ['OPEN', '开仓'],
  ['CLOSE', '平仓（自动）'],
  ['CLOSE_TODAY', '平今'],
  ['CLOSE_YESTERDAY', '平昨'],
]

const offsetLabel = (value: string) => OFFSETS.find(([id]) => id === value)?.[1] ?? value

export default function ManualOrder() {
  const [accountId, setAccountId] = useState('')
  const [instrumentId, setInstrumentId] = useState('au2612')
  const [side, setSide] = useState('B')
  const [offset, setOffset] = useState('OPEN')
  const [timeInForce, setTimeInForce] = useState('DAY')
  const [orderType, setOrderType] = useState('LIMIT')
  const [reduceOnly, setReduceOnly] = useState(false)
  const [price, setPrice] = useState('')
  const [qty, setQty] = useState('1')
  const [instruments, setInstruments] = useState<InstrumentOption[]>([])
  const [ticks, setTicks] = useState<Record<string, TickOption>>({})
  const [result, setResult] = useState<ManualOrderResult | null>(null)
  const [preview, setPreview] = useState<Preview | null>(null)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [confirmText, setConfirmText] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submitLock = useRef(false)
  const idempotencyKey = useRef('')
  const online = useOnline()
  const { venue, venues } = useVenues()
  const { canTrade, role } = useRole()
  const venueInfo = venues.find((item) => item.id === venue)
  const tick = ticks[instrumentId]
  const lastPrice = tick?.lastPrice
  const selectedInstrument = instruments.find((instrument) => instrument.id === instrumentId)
  const splitTodayYesterday = ['SHFE', 'INE'].includes((selectedInstrument?.exchange ?? '').toUpperCase())
  const availableOffsets = splitTodayYesterday
    ? OFFSETS
    : OFFSETS.filter(([value]) => value === 'OPEN' || value === 'CLOSE')

  useEffect(() => {
    if (!availableOffsets.some(([value]) => value === offset)) {
      setOffset('OPEN')
    }
  }, [availableOffsets, offset])

  useEffect(() => {
    void apiGet<InstrumentOption[]>('/api/v1/instruments')
      .then((rows) => setInstruments(rows.filter((row) => row.active)))
      .catch(() => setInstruments([]))
    const loadTicks = () => {
      void apiGet<TickOption[]>('/api/v1/market/ticks')
        .then((rows) => setTicks(Object.fromEntries(rows.map((row) => [row.instrumentId, row]))))
        .catch(() => setTicks({}))
    }
    loadTicks()
    const timer = window.setInterval(loadTicks, 2000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const tag = (event.target as HTMLElement | null)?.tagName
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
      if (event.key.toLowerCase() === 'b') setSide('B')
      if (event.key.toLowerCase() === 's') setSide('S')
      if (event.key === 'F2') document.querySelector<HTMLInputElement>('[data-testid="manual-price"]')?.focus()
      if (event.key === 'Escape') setConfirmOpen(false)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  useEffect(() => {
    // Never carry a previous instrument's price into a contract without a tick.
    setPrice(lastPrice != null ? String(lastPrice) : '')
    setPreview(null)
    setConfirmOpen(false)
    setConfirmText('')
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [instrumentId])

  useEffect(() => {
    if (lastPrice != null) setPrice((current) => current || String(lastPrice))
  }, [lastPrice])

  useEffect(() => {
    if (venueInfo?.accountId) setAccountId(venueInfo.accountId)
  }, [venueInfo?.accountId])

  const body = {
    accountId,
    instrumentId,
    side,
    offset,
    timeInForce,
    orderType,
    reduceOnly,
    price: Number(price),
    qty: Number(qty),
    exchange: venueInfo?.venueId ?? venue,
  }

  const priceDeviation = lastPrice != null && Number(price) > 0
    ? (Number(price) - lastPrice) / lastPrice
    : 0

  const check = async () => {
    if (!online) {
      setError('离线只读，禁止下单')
      return
    }
    if (lastPrice == null || !Number.isFinite(lastPrice)) {
      setError('当前合约无实时行情，禁止下单')
      return
    }
    setError('')
    setResult(null)
    setBusy(true)
    try {
      const response = await apiPost<Preview>('/api/v1/manual/orders/preview', body)
      setPreview(response)
      if (!response.allowed) {
        setError(response.reasons.join('；'))
      } else {
        // Always require a human confirmation. A preview must never place an order
        // in one click, regardless of server-side thresholds.
        setConfirmText('')
        setConfirmOpen(true)
      }
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '预检失败')
    } finally {
      setBusy(false)
    }
  }

  const submit = async (confirm: boolean) => {
    if (busy || submitLock.current) return
    submitLock.current = true
    if (!preview || !preview.allowed) {
      setError('预检已失效，请重新预检')
      setConfirmOpen(false)
      return
    }
    setError('')
    setBusy(true)
    try {
      if (!idempotencyKey.current) idempotencyKey.current = crypto.randomUUID()
      const response = await apiPost<ManualOrderResult>('/api/v1/manual/orders', { ...body, confirm },
        { 'Idempotency-Key': idempotencyKey.current })
      setResult(response)
      setConfirmOpen(false)
      setPreview(null)
      idempotencyKey.current = ''
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '下单失败')
    } finally {
      submitLock.current = false
      setBusy(false)
    }
  }

  return (
    <Stack spacing={2} data-testid="manual-order-page">
      <Box>
        <Typography variant="h5">手工交易</Typography>
        <Typography variant="caption" color="text.secondary">
          预检 → 二次确认 → 下单；服务端风控不可绕过 · 写入审计
        </Typography>
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1.05fr 0.95fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
            <Typography variant="subtitle1">订单要素</Typography>
            <Chip size="small" color={venueInfo?.type === 'SIM' ? 'primary' : 'warning'} label={`执行场所 ${venueInfo?.name ?? venue}`} />
          </Stack>
            <Stack spacing={2}>
              <TextField size="small" select label="账户" value={accountId}
                onChange={(e) => setAccountId(e.target.value)}>
                {venues.filter((item) => item.accountId).map((item) => (
                  <MenuItem key={`${item.id}:${item.accountId}`} value={item.accountId}>
                    {item.accountId} · {item.name}
                  </MenuItem>
                ))}
                {!venues.some((item) => item.accountId === accountId) && accountId && (
                  <MenuItem value={accountId}>{accountId}</MenuItem>
                )}
              </TextField>
              <TextField size="small" select label="合约" value={instrumentId}
                onChange={(e) => setInstrumentId(e.target.value)}
                inputProps={{ 'data-testid': 'manual-instrument' }}>
                {instruments.map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.instrument_type}
                  </MenuItem>
                ))}
                {!instruments.some((instrument) => instrument.id === instrumentId) && (
                  <MenuItem value={instrumentId}>{instrumentId}</MenuItem>
                )}
              </TextField>
              <Stack direction="row" spacing={1}>
                <TextField size="small" select label="方向" value={side} fullWidth
                  onChange={(e) => setSide(e.target.value)}>
                  <MenuItem value="B">买入</MenuItem>
                  <MenuItem value="S">卖出</MenuItem>
                </TextField>
                <TextField size="small" select label="开平" value={offset} fullWidth
                  onChange={(e) => setOffset(e.target.value)}>
                  {availableOffsets.map(([value, label]) => (
                    <MenuItem key={value} value={value}>{label}</MenuItem>
                  ))}
                </TextField>
              </Stack>
              <Stack direction="row" spacing={1}>
                <TextField size="small" select label="订单类型" value={orderType} fullWidth
                  onChange={(e) => setOrderType(e.target.value)}>
                  <MenuItem value="LIMIT">限价</MenuItem>
                </TextField>
                <TextField size="small" select label="TIF" value={timeInForce} fullWidth
                  onChange={(e) => setTimeInForce(e.target.value)}>
                  {['DAY', 'FAK', 'FOK', 'IOC'].map((value) => (
                    <MenuItem key={value} value={value}>{value}</MenuItem>
                  ))}
                </TextField>
                <TextField size="small" select label="只减仓" value={reduceOnly ? 'Y' : 'N'} fullWidth
                  onChange={(e) => setReduceOnly(e.target.value === 'Y')}>
                  <MenuItem value="N">否</MenuItem>
                  <MenuItem value="Y">是</MenuItem>
                </TextField>
              </Stack>
              <Stack direction="row" spacing={1} alignItems="center">
                <TextField size="small" label="价格" value={price} fullWidth
                  type="number" onChange={(e) => setPrice(e.target.value)}
                  helperText={lastPrice != null
                    ? `最新价 ${lastPrice} · 买一 ${tick?.bidPrice ?? '—'} / 卖一 ${tick?.askPrice ?? '—'}`
                    : '等待行情'}
                  inputProps={{ 'data-testid': 'manual-price', step: selectedInstrument?.tick_size ?? 'any' }} />
                <Button size="small" variant="outlined" disabled={lastPrice == null}
                  onClick={() => lastPrice != null && setPrice(String(lastPrice))}>
                  最新价 {lastPrice ?? '—'}
                </Button>
              </Stack>
              <TextField size="small" label="数量" value={qty} type="number"
                onChange={(e) => setQty(e.target.value)}
                inputProps={{ 'data-testid': 'manual-qty', step: selectedInstrument?.lot_size ?? 1, min: 1 }} />
              {Math.abs(priceDeviation) > 0.005 && (
                <Alert severity="warning">
                  价格偏离最新价 {(priceDeviation * 100).toFixed(2)}%，请确认不是过期价格。
                </Alert>
              )}
              <Button variant="contained" onClick={() => void check()}
                disabled={busy || !online || !canTrade || lastPrice == null} data-testid="manual-submit">
                {busy ? '校验中…' : '预检'}
              </Button>
              {!online && <Alert severity="error">离线只读：恢复网络后才能下单。</Alert>}
              {!canTrade && <Alert severity="warning">当前角色 {role} 无交易权限，仅可查看。</Alert>}
              <Alert severity="warning">
                服务端会校验合约、tick、lot、可用资金、名义金额和只减仓状态；前端校验只是提示。
              </Alert>
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" sx={{ mb: 2 }}>风险预览</Typography>
            {preview ? (
              <Stack spacing={1.2}>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="body2">名义金额</Typography>
                  <Typography variant="body2" fontWeight={600}>
                    {preview.notional.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}
                  </Typography>
                </Stack>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="body2">预计保证金</Typography>
                  <Typography variant="body2">{preview.margin.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}</Typography>
                </Stack>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="body2">可用资金</Typography>
                  <Typography variant="body2">{preview.available.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}</Typography>
                </Stack>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="body2">合约参数</Typography>
                  <Typography variant="body2">
                    {preview.instrumentType} · tick {preview.tickSize} · lot {preview.lotSize} · ×{preview.multiplier}
                  </Typography>
                </Stack>
                <Divider />
                <Stack direction="row" spacing={1}>
                  <Chip size="small" color={preview.allowed ? 'success' : 'error'}
                    label={preview.allowed ? '风控通过' : '风控拒绝'} />
                  {preview.requiresConfirmation && <Chip size="small" color="warning" label="需二次确认" />}
                  {preview.reduceOnly && <Chip size="small" color="warning" label="只减仓" />}
                  <Chip size="small" variant="outlined" label={`请求 ${offsetLabel(preview.offset ?? offset)}`} />
                  <Chip size="small" color="primary" variant="outlined"
                    label={`解析 ${offsetLabel(preview.resolvedOffset ?? preview.offset ?? offset)}`} />
                </Stack>
                {preview.reasons.map((reason) => <Alert key={reason} severity="error">{reason}</Alert>)}
                {preview.warnings.map((warning) => <Alert key={warning} severity="warning">{warning}</Alert>)}
              </Stack>
            ) : (
              <Typography variant="body2" color="text.secondary">
                填写订单并点击「预检并提交」，这里会显示名义金额、保证金、可用资金和风控结果。
              </Typography>
            )}
            {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
            {result && (
              <Alert severity={result.aeronPublished ? 'success' : 'info'} sx={{ mt: 2 }}>
                订单 {result.clientOrderId} · {result.status} · {result.aeronPublished ? '已发送 AerOn' : 'Aeron 桥未启用'}
              </Alert>
            )}
          </CardContent>
        </Card>
      </Box>

      <Dialog open={confirmOpen} onClose={() => setConfirmOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>二次确认 · 手工单</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Alert severity="warning">
              名义金额 {preview?.notional.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}，
              预计保证金 {preview?.margin.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}。
            </Alert>
            <Typography variant="body2">
              {side === 'B' ? '买入' : '卖出'} · {offsetLabel(offset)} {instrumentId} · {qty} 手 @ {price}
              <br />
              执行场所：{venueInfo?.name ?? venue}
            </Typography>
            <TextField size="small" label={`输入合约 ${instrumentId} 以确认`}
              value={confirmText} onChange={(e) => setConfirmText(e.target.value)} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmOpen(false)}>取消</Button>
          <Button variant="contained" color="warning"
            disabled={busy || confirmText !== instrumentId}
            onClick={() => void submit(true)}>
            {busy ? '提交中…' : '确认下单'}
          </Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
