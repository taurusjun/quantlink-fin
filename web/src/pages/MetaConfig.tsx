import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost, apiPut } from '../api/client'
import PageSkeleton from '../components/PageSkeleton'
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
  Switch,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import AddIcon from '@mui/icons-material/Add'

type Instrument = {
  id: string
  exchange: string
  product: string
  instrument_type: 'FUTURE' | 'OPTION'
  underlying_id: string | null
  expiry: number | null
  strike: number | null
  call_put: string | null
  multiplier: number
  tick_size: number
  lot_size: number
  active: boolean
}

type EditableSession = {
  type: 'DAY' | 'NIGHT'
  enabled: boolean
  start: string
  end: string
}

const SESSION_DEFAULTS: EditableSession[] = [
  { type: 'DAY', enabled: true, start: '09:00', end: '15:00' },
  { type: 'NIGHT', enabled: false, start: '21:00', end: '02:30' },
]

const EMPTY = {
  id: '',
  exchange: 'SHFE',
  product: 'au',
  instrumentType: 'FUTURE',
  underlyingId: '',
  expiry: '',
  strike: '',
  callPut: '',
  multiplier: '1',
  tickSize: '',
  lotSize: '1',
  active: true,
}

export default function MetaConfig() {
  const [rows, setRows] = useState<Instrument[]>([])
  const [loading, setLoading] = useState(true)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<string | null>(null)
  const [form, setForm] = useState({ ...EMPTY })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [sessionTarget, setSessionTarget] = useState<Instrument | null>(null)
  const [sessions, setSessions] = useState<EditableSession[]>(SESSION_DEFAULTS)
  const [sessionBusy, setSessionBusy] = useState(false)

  const reload = useCallback(async () => {
    try {
      const data = await apiGet<Instrument[]>('/api/v1/instruments')
      setRows(data)
      setLoading(false)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载品种失败')
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void reload()
  }, [reload])

  const openCreate = () => {
    setEditing(null)
    setForm({ ...EMPTY, id: '' })
    setOpen(true)
  }

  const openEdit = (row: Instrument) => {
    setEditing(row.id)
    setForm({
      id: row.id,
      exchange: row.exchange,
      product: row.product,
      instrumentType: row.instrument_type,
      underlyingId: row.underlying_id ?? '',
      expiry: row.expiry == null ? '' : String(row.expiry),
      strike: row.strike == null ? '' : String(row.strike),
      callPut: row.call_put ?? '',
      multiplier: String(row.multiplier),
      tickSize: String(row.tick_size),
      lotSize: String(row.lot_size),
      active: row.active,
    })
    setOpen(true)
  }

  const save = async () => {
    setError('')
    if (!form.id.trim()) {
      setError('品种代码必填')
      return
    }
    if (!(Number(form.tickSize) > 0)) {
      setError('最小变动必填，且须大于 0')
      return
    }
    const payload = {
      id: form.id.trim(),
      exchange: form.exchange.trim(),
      product: form.product.trim(),
      instrumentType: form.instrumentType,
      underlyingId: form.underlyingId.trim() || null,
      expiry: form.expiry === '' ? null : Number(form.expiry),
      strike: form.strike === '' ? null : Number(form.strike),
      callPut: form.callPut || null,
      multiplier: Number(form.multiplier) || 1,
      tickSize: Number(form.tickSize),
      lotSize: Number(form.lotSize) || 1,
      active: form.active,
    }
    try {
      if (editing) {
        await apiPut(`/api/v1/instruments/${editing}`, payload)
        setNotice(`已更新 ${form.id}`)
      } else {
        await apiPost('/api/v1/instruments', payload)
        setNotice(`已新增 ${form.id}`)
      }
      setOpen(false)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存失败')
    }
  }

  const toggle = async (row: Instrument) => {
    setError('')
    try {
      await apiPut(`/api/v1/instruments/${row.id}`, { active: !row.active })
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '更新状态失败')
    }
  }

  const openSessions = async (row: Instrument) => {
    setSessionTarget(row)
    setSessionBusy(true)
    setError('')
    try {
      const data = await apiGet<Array<{ session_type: 'DAY' | 'NIGHT'; start_time: string; end_time: string }>>(
        `/api/v1/instruments/${encodeURIComponent(row.id)}/sessions`,
      )
      const nightDefault = ['SHFE', 'INE'].includes(row.exchange)
        ? { start: '21:00', end: '02:30' }
        : { start: '21:00', end: '23:00' }
      const base: EditableSession[] = [
        { type: 'DAY', enabled: true, start: '09:00', end: '15:00' },
        {
          type: 'NIGHT',
          enabled: data.some((item) => item.session_type === 'NIGHT'),
          start: data.find((item) => item.session_type === 'NIGHT')?.start_time ?? nightDefault.start,
          end: data.find((item) => item.session_type === 'NIGHT')?.end_time ?? nightDefault.end,
        },
      ]
      setSessions(base.map((item) => {
        const saved = data.find((rowItem) => rowItem.session_type === item.type)
        return saved ? { ...item, enabled: true, start: saved.start_time, end: saved.end_time } : item
      }))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载交易时段失败')
      setSessions(SESSION_DEFAULTS)
    } finally {
      setSessionBusy(false)
    }
  }

  const saveSessions = async () => {
    if (!sessionTarget) return
    setSessionBusy(true)
    setError('')
    try {
      await apiPut(`/api/v1/instruments/${encodeURIComponent(sessionTarget.id)}/sessions`,
        sessions.filter((item) => item.enabled).map((item) => ({
          sessionType: item.type,
          startTime: item.start,
          endTime: item.end,
        })))
      setNotice(`已更新 ${sessionTarget.id} 交易时段`)
      setSessionTarget(null)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存交易时段失败')
    } finally {
      setSessionBusy(false)
    }
  }

  if (loading) return <PageSkeleton cards={4} />

  return (
    <Stack spacing={2} data-testid="meta-config-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">合约配置</Typography>
          <Typography variant="caption" color="text.secondary">
            合约基础数据（Instruments）：合约代码、交易所、乘数、最小变动、最小下单、期权属性；不包含柜台、账户、费率
          </Typography>
        </Box>
        <Button variant="contained" size="small" startIcon={<AddIcon />} onClick={openCreate}>
          新增品种
        </Button>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" spacing={1} sx={{ mb: 1 }}>
            <Chip size="small" color="primary" label={`全部 ${rows.length}`} />
            <Chip size="small" variant="outlined" label={`启用 ${rows.filter((r) => r.active).length}`} />
            <Chip size="small" variant="outlined" label={`停用 ${rows.filter((r) => !r.active).length}`} />
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="instrument-meta-table">
            <TableHead>
              <TableRow>
                <TableCell>品种代码</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>交易所</TableCell>
                <TableCell>产品</TableCell>
                <TableCell>标的</TableCell>
                <TableCell align="right">乘数</TableCell>
                <TableCell align="right">最小变动</TableCell>
                <TableCell align="right">最小下单</TableCell>
                <TableCell>状态</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.id} hover>
                  <TableCell sx={{ fontWeight: 600 }}>{row.id}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined" label={row.instrument_type}
                      color={row.instrument_type === 'OPTION' ? 'warning' : 'default'} />
                  </TableCell>
                  <TableCell>{row.exchange}</TableCell>
                  <TableCell>{row.product}</TableCell>
                  <TableCell>{row.underlying_id ?? '—'}</TableCell>
                  <TableCell align="right">{row.multiplier}</TableCell>
                  <TableCell align="right">{Number(row.tick_size)}</TableCell>
                  <TableCell align="right">{row.lot_size}</TableCell>
                  <TableCell>
                    <Chip size="small" color={row.active ? 'success' : 'default'} label={row.active ? '启用' : '停用'} />
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => openEdit(row)}>编辑</Button>
                    <Button size="small" onClick={() => void openSessions(row)}>时段</Button>
                    <Button size="small" color={row.active ? 'warning' : 'success'} onClick={() => void toggle(row)}>
                      {row.active ? '停用' : '启用'}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Alert severity="info">
        停用的合约不会出现在指标和策略的下拉框中；已有引用不会被删除。
      </Alert>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{editing ? `编辑品种 ${editing}` : '新增品种'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="品种代码" value={form.id} disabled={Boolean(editing)}
                onChange={(e) => setForm({ ...form, id: e.target.value })} />
              <TextField size="small" select fullWidth label="类型" value={form.instrumentType}
                onChange={(e) => setForm({ ...form, instrumentType: e.target.value })}>
                <MenuItem value="FUTURE">FUTURE</MenuItem>
                <MenuItem value="OPTION">OPTION</MenuItem>
              </TextField>
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="交易所" value={form.exchange}
                onChange={(e) => setForm({ ...form, exchange: e.target.value })} />
              <TextField size="small" fullWidth label="产品" value={form.product}
                onChange={(e) => setForm({ ...form, product: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="标的代码" value={form.underlyingId}
                onChange={(e) => setForm({ ...form, underlyingId: e.target.value })} />
              <TextField size="small" fullWidth label="到期 yyyymm" value={form.expiry}
                onChange={(e) => setForm({ ...form, expiry: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="行权价" value={form.strike}
                onChange={(e) => setForm({ ...form, strike: e.target.value })} />
              <TextField size="small" select fullWidth label="Call/Put" value={form.callPut}
                onChange={(e) => setForm({ ...form, callPut: e.target.value })}>
                <MenuItem value="">—</MenuItem>
                <MenuItem value="C">C</MenuItem>
                <MenuItem value="P">P</MenuItem>
              </TextField>
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="合约乘数" value={form.multiplier}
                onChange={(e) => setForm({ ...form, multiplier: e.target.value })} />
              <TextField size="small" fullWidth label="最小变动" value={form.tickSize}
                onChange={(e) => setForm({ ...form, tickSize: e.target.value })} />
              <TextField size="small" fullWidth label="最小下单" value={form.lotSize}
                onChange={(e) => setForm({ ...form, lotSize: e.target.value })} />
            </Stack>
            <TextField size="small" select label="状态" value={form.active ? 'true' : 'false'}
              onChange={(e) => setForm({ ...form, active: e.target.value === 'true' })}>
              <MenuItem value="true">启用</MenuItem>
              <MenuItem value="false">停用</MenuItem>
            </TextField>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void save()}>保存</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={sessionTarget !== null} onClose={() => !sessionBusy && setSessionTarget(null)}
        fullWidth maxWidth="sm">
        <DialogTitle>交易时段 · {sessionTarget?.id}</DialogTitle>
        <DialogContent>
          <Typography variant="caption" color="text.secondary">
            收盘前停止/强平按当前时段结束时间计算；不启用的时段不会交易。
          </Typography>
          <Stack spacing={2} sx={{ mt: 2 }}>
            {sessions.map((session, index) => (
              <Card key={session.type} variant="outlined">
                <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
                  <Stack direction="row" spacing={1.5} alignItems="center">
                    <Switch checked={session.enabled}
                      onChange={(_, checked) => setSessions((current) => current.map((item, itemIndex) =>
                        itemIndex === index ? { ...item, enabled: checked } : item))} />
                    <Typography sx={{ minWidth: 70 }}>{session.type}</Typography>
                    <TextField size="small" type="time" label="开始" value={session.start}
                      disabled={!session.enabled}
                      onChange={(event) => setSessions((current) => current.map((item, itemIndex) =>
                        itemIndex === index ? { ...item, start: event.target.value } : item))} />
                    <TextField size="small" type="time" label="结束" value={session.end}
                      disabled={!session.enabled}
                      onChange={(event) => setSessions((current) => current.map((item, itemIndex) =>
                        itemIndex === index ? { ...item, end: event.target.value } : item))} />
                  </Stack>
                </CardContent>
              </Card>
            ))}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setSessionTarget(null)} disabled={sessionBusy}>取消</Button>
          <Button variant="contained" onClick={() => void saveSessions()} disabled={sessionBusy}>保存时段</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
