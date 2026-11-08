import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPut } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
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

type Fee = {
  account_id: string
  instrument_id: string
  exchange: string
  fee_money_buy: number
  fee_money_sell: number
  fee_volume_buy: number
  fee_volume_sell: number
  multiplier: number
  prev_settle: number
}

type Account = { id: string; name: string }

type Margin = {
  account_id: string
  instrument_id: string
  exchange: string
  hedge_flag: string
  long_margin_ratio_by_money: number
  long_margin_ratio_by_volume: number
  short_margin_ratio_by_money: number
  short_margin_ratio_by_volume: number
  is_relative: boolean
}

export default function Fees() {
  const [fees, setFees] = useState<Fee[]>([])
  const [margins, setMargins] = useState<Margin[]>([])
  const [accounts, setAccounts] = useState<Account[]>([])
  const [account, setAccount] = useState('')
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [editing, setEditing] = useState<Fee | null>(null)
  const [form, setForm] = useState<Fee | null>(null)

  const reload = useCallback(async () => {
    try {
      const [rows, accountRows, marginRows] = await Promise.all([
        apiGet<Fee[]>('/api/v1/instrument-fees'),
        apiGet<Account[]>('/api/v1/accounts/config'),
        apiGet<Margin[]>('/api/v1/instrument-margins').catch(() => []),
      ])
      setFees(rows)
      setAccounts(accountRows)
      setMargins(marginRows)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载费率失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void reload() }, [reload])

  const openEdit = (fee: Fee) => {
    setEditing(fee)
    setForm({ ...fee })
  }

  const save = async () => {
    if (!form) return
    try {
      await apiPut(`/api/v1/instrument-fees/${encodeURIComponent(form.account_id)}/${encodeURIComponent(form.instrument_id)}`, {
        exchange: form.exchange,
        feeMoneyBuy: form.fee_money_buy,
        feeMoneySell: form.fee_money_sell,
        feeVolumeBuy: form.fee_volume_buy,
        feeVolumeSell: form.fee_volume_sell,
        multiplier: form.multiplier,
        prevSettle: form.prev_settle,
      })
      setEditing(null)
      setForm(null)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存费率失败')
    }
  }

  if (loading) return <PageSkeleton cards={2} />

  const filtered = account ? fees.filter((fee) => fee.account_id === account) : fees

  return (
    <Stack spacing={2} data-testid="fees-page">
      <Box>
        <Typography variant="h5">费率配置</Typography>
        <Typography variant="caption" color="text.secondary">
          费率按柜台账户 + 合约隔离；同一合约在不同账户可以不同。
        </Typography>
      </Box>

      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Stack direction="row" spacing={1} alignItems="center">
        <TextField size="small" select label="账户" value={account}
          onChange={(e) => setAccount(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">全部账户</MenuItem>
          {accounts.map((item) => <MenuItem key={item.id} value={item.id}>{item.id} · {item.name}</MenuItem>)}
        </TextField>
        <Button size="small" variant="outlined" onClick={() => void reload()}>刷新</Button>
      </Stack>

      <Card variant="outlined">
        <CardContent>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>账户</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>交易所</TableCell>
                <TableCell align="right">金额买</TableCell>
                <TableCell align="right">金额卖</TableCell>
                <TableCell align="right">手数买</TableCell>
                <TableCell align="right">手数卖</TableCell>
                <TableCell align="right">乘数</TableCell>
                <TableCell align="right">昨结</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {filtered.map((fee) => (
                <TableRow key={`${fee.account_id}:${fee.instrument_id}`} hover>
                  <TableCell>{fee.account_id}</TableCell>
                  <TableCell>{fee.instrument_id}</TableCell>
                  <TableCell>{fee.exchange}</TableCell>
                  <TableCell align="right">{fee.fee_money_buy}</TableCell>
                  <TableCell align="right">{fee.fee_money_sell}</TableCell>
                  <TableCell align="right">{fee.fee_volume_buy}</TableCell>
                  <TableCell align="right">{fee.fee_volume_sell}</TableCell>
                  <TableCell align="right">{fee.multiplier}</TableCell>
                  <TableCell align="right">{fee.prev_settle}</TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => openEdit(fee)}>编辑</Button>
                  </TableCell>
                </TableRow>
              ))}
              {filtered.length === 0 && (
                <TableRow><TableCell colSpan={10} align="center">暂无费率</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>保证金率（CTP 静态表）</Typography>
          <Typography variant="caption" color="text.secondary">
            手续费与保证金分表；保证金由 margin_refresh 按 CTP ReqQryInstrumentMarginRate 刷新。
          </Typography>
          <Table size="small" sx={{ mt: 1 }}>
            <TableHead>
              <TableRow>
                <TableCell>账户</TableCell><TableCell>合约</TableCell><TableCell>交易所</TableCell>
                <TableCell>套保</TableCell><TableCell align="right">多/金额</TableCell>
                <TableCell align="right">多/手数</TableCell><TableCell align="right">空/金额</TableCell>
                <TableCell align="right">空/手数</TableCell><TableCell>相对</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {margins.filter((row) => !account || row.account_id === account).map((row) => (
                <TableRow key={`${row.account_id}:${row.instrument_id}:${row.hedge_flag}`} hover>
                  <TableCell>{row.account_id}</TableCell>
                  <TableCell>{row.instrument_id}</TableCell>
                  <TableCell>{row.exchange}</TableCell>
                  <TableCell>{row.hedge_flag}</TableCell>
                  <TableCell align="right">{row.long_margin_ratio_by_money}</TableCell>
                  <TableCell align="right">{row.long_margin_ratio_by_volume}</TableCell>
                  <TableCell align="right">{row.short_margin_ratio_by_money}</TableCell>
                  <TableCell align="right">{row.short_margin_ratio_by_volume}</TableCell>
                  <TableCell>{row.is_relative ? '是' : '否'}</TableCell>
                </TableRow>
              ))}
              {margins.length === 0 && (
                <TableRow><TableCell colSpan={9} align="center">暂无保证金数据，OPEN 风控应 fail-closed</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Dialog open={editing !== null} onClose={() => { setEditing(null); setForm(null) }} fullWidth maxWidth="sm">
        <DialogTitle>编辑费率 · {editing?.account_id} / {editing?.instrument_id}</DialogTitle>
        <DialogContent>
          {form && (
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField size="small" label="交易所" value={form.exchange}
                onChange={(e) => setForm({ ...form, exchange: e.target.value })} />
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="金额买" value={form.fee_money_buy}
                  onChange={(e) => setForm({ ...form, fee_money_buy: Number(e.target.value) })} />
                <TextField size="small" fullWidth label="金额卖" value={form.fee_money_sell}
                  onChange={(e) => setForm({ ...form, fee_money_sell: Number(e.target.value) })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="手数买" value={form.fee_volume_buy}
                  onChange={(e) => setForm({ ...form, fee_volume_buy: Number(e.target.value) })} />
                <TextField size="small" fullWidth label="手数卖" value={form.fee_volume_sell}
                  onChange={(e) => setForm({ ...form, fee_volume_sell: Number(e.target.value) })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField size="small" fullWidth label="乘数" value={form.multiplier}
                  onChange={(e) => setForm({ ...form, multiplier: Number(e.target.value) })} />
                <TextField size="small" fullWidth label="昨结" value={form.prev_settle}
                  onChange={(e) => setForm({ ...form, prev_settle: Number(e.target.value) })} />
              </Stack>
            </Stack>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => { setEditing(null); setForm(null) }}>取消</Button>
          <Button variant="contained" onClick={() => void save()}>保存</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
