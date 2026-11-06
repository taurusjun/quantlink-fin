import { useState } from 'react'
import { useOnline } from '../hooks/useOnline'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  MenuItem,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import { apiPost } from '../api/client'

type ManualOrderResult = {
  clientOrderId: number
  status: string
  source: string
  aeronPublished: boolean
}

export default function ManualOrder() {
  const [accountId, setAccountId] = useState('TEST-001')
  const [instrumentId, setInstrumentId] = useState('au2612')
  const [side, setSide] = useState('B')
  const [price, setPrice] = useState('918.42')
  const [qty, setQty] = useState('1')
  const [result, setResult] = useState<ManualOrderResult | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const online = useOnline()

  const submit = async () => {
    if (!online) {
      setError('离线只读，禁止下单')
      return
    }
    setError('')
    setResult(null)
    setBusy(true)
    try {
      const response = await apiPost<ManualOrderResult>('/api/v1/manual/orders', {
        accountId,
        instrumentId,
        side,
        price: Number(price),
        qty: Number(qty),
      })
      setResult(response)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '下单失败')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Stack spacing={2} data-testid="manual-order-page">
      <Box>
        <Typography variant="h5">手工交易</Typography>
        <Typography variant="caption" color="text.secondary">
          人工应急单 · 写入审计 · 可选经 Aeron 发送到 Runtime
        </Typography>
      </Box>

      <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 2 }}>
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" sx={{ mb: 2 }}>
              下单
            </Typography>
            <Stack spacing={2}>
              <TextField size="small" label="账户" value={accountId}
                onChange={(e) => setAccountId(e.target.value)} />
              <TextField size="small" label="合约" value={instrumentId}
                onChange={(e) => setInstrumentId(e.target.value)}
                inputProps={{ 'data-testid': 'manual-instrument' }} />
              <TextField size="small" select label="方向" value={side}
                onChange={(e) => setSide(e.target.value)}>
                <MenuItem value="B">买入</MenuItem>
                <MenuItem value="S">卖出</MenuItem>
              </TextField>
              <TextField size="small" label="价格" value={price}
                onChange={(e) => setPrice(e.target.value)}
                inputProps={{ 'data-testid': 'manual-price' }} />
              <TextField size="small" label="数量" value={qty}
                onChange={(e) => setQty(e.target.value)}
                inputProps={{ 'data-testid': 'manual-qty' }} />
              <Button variant="contained" onClick={() => void submit()}
                disabled={busy || !online} data-testid="manual-submit">
                {busy ? '提交中…' : '提交手工单'}
              </Button>
              {!online && <Alert severity="error">离线只读：恢复网络后才能下单。</Alert>}
              <Alert severity="warning">
                手工单绕过策略，但仍写入审计；生产环境需二次确认与额度控制。
              </Alert>
            </Stack>
          </CardContent>
        </Card>

        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" sx={{ mb: 2 }}>
              结果
            </Typography>
            {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
            {result ? (
              <Stack spacing={1}>
                <Alert severity={result.aeronPublished ? 'success' : 'info'}>
                  {result.aeronPublished
                    ? '已写入数据库并发送到 Aeron'
                    : '已写入数据库（Aeron 桥未启用）'}
                </Alert>
                <Typography variant="body2">订单号：{result.clientOrderId}</Typography>
                <Typography variant="body2">状态：{result.status}</Typography>
                <Typography variant="body2">来源：{result.source}</Typography>
              </Stack>
            ) : (
              <Typography variant="body2" color="text.secondary">
                提交后显示订单号与 Aeron 投递状态。
              </Typography>
            )}
          </CardContent>
        </Card>
      </Box>
    </Stack>
  )
}
