import { useCallback, useEffect, useState } from 'react'
import { apiGet, apiPost } from '../api/client'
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
import AddIcon from '@mui/icons-material/Add'

type Venue = { id: string; name: string }
type Account = {
  id: string
  name: string
  broker: string
  venue_id: string | null
  venue_name: string | null
  investor_id: string
  broker_id: string
  account_type: string
  active: boolean
  status: string
  balance: number
  available: number
  margin: number
}

const EMPTY = {
  id: '',
  name: '',
  broker: 'CTP',
  venueId: '',
  investorId: '',
  brokerId: '',
  accountType: 'TRADING',
  active: true,
  balance: '0',
  available: '0',
  margin: '0',
}

export default function Accounts({ embedded = false }: { embedded?: boolean } = {}) {
  const [accounts, setAccounts] = useState<Account[]>([])
  const [venues, setVenues] = useState<Venue[]>([])
  const [loading, setLoading] = useState(true)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<string | null>(null)
  const [form, setForm] = useState({ ...EMPTY })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const reload = useCallback(async () => {
    try {
      const [rows, venueRows] = await Promise.all([
        apiGet<Account[]>('/api/v1/accounts/config'),
        apiGet<Array<{ id: string; name: string }>>('/api/v1/exchanges'),
      ])
      setAccounts(rows)
      setVenues(venueRows)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载账户失败')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void reload() }, [reload])

  const openCreate = () => {
    setEditing(null)
    setForm({ ...EMPTY })
    setOpen(true)
  }

  const openEdit = (row: Account) => {
    setEditing(row.id)
    setForm({
      id: row.id,
      name: row.name,
      broker: row.broker,
      venueId: row.venue_id ?? '',
      investorId: row.investor_id ?? '',
      brokerId: row.broker_id ?? '',
      accountType: row.account_type,
      active: row.active,
      balance: String(row.balance),
      available: String(row.available),
      margin: String(row.margin),
    })
    setOpen(true)
  }

  const save = async () => {
    setError('')
    try {
      await apiPost('/api/v1/accounts/config', {
        id: form.id.trim(),
        name: form.name.trim(),
        broker: form.broker,
        venueId: form.venueId || null,
        investorId: form.investorId,
        brokerId: form.brokerId,
        accountType: form.accountType,
        active: form.active,
        balance: Number(form.balance) || 0,
        available: Number(form.available) || 0,
        margin: Number(form.margin) || 0,
      })
      setOpen(false)
      setNotice(`已保存账户 ${form.id}`)
      await reload()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存账户失败')
    }
  }

  if (loading) return <PageSkeleton cards={2} />

  return (
    <Stack spacing={2} data-testid="accounts-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant={embedded ? 'subtitle1' : 'h5'}>柜台账户</Typography>
          {!embedded && (
            <Typography variant="caption" color="text.secondary">
              账户归属柜台；ORS 再绑定账户。密码/密钥不在页面明文展示。
            </Typography>
          )}
        </Box>
        <Button variant="contained" size="small" startIcon={<AddIcon />} onClick={openCreate}>
          新增账户
        </Button>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>账户</TableCell>
                <TableCell>名称</TableCell>
                <TableCell>柜台</TableCell>
                <TableCell>BrokerID</TableCell>
                <TableCell>InvestorID</TableCell>
                <TableCell>类型</TableCell>
                <TableCell align="right">余额</TableCell>
                <TableCell align="right">可用</TableCell>
                <TableCell>状态</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {accounts.map((row) => (
                <TableRow key={row.id} hover>
                  <TableCell sx={{ fontWeight: 600 }}>{row.id}</TableCell>
                  <TableCell>{row.name}</TableCell>
                  <TableCell>{row.venue_name ?? row.venue_id ?? '—'}</TableCell>
                  <TableCell>{row.broker_id || '—'}</TableCell>
                  <TableCell>{row.investor_id || '—'}</TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={row.account_type} /></TableCell>
                  <TableCell align="right">{Number(row.balance).toLocaleString('zh-CN')}</TableCell>
                  <TableCell align="right">{Number(row.available).toLocaleString('zh-CN')}</TableCell>
                  <TableCell>
                    <Chip size="small" color={row.active ? 'success' : 'default'} label={row.active ? '启用' : '停用'} />
                  </TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => openEdit(row)}>编辑</Button>
                  </TableCell>
                </TableRow>
              ))}
              {accounts.length === 0 && (
                <TableRow><TableCell colSpan={10} align="center">暂无账户</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{editing ? `编辑账户 ${editing}` : '新增柜台账户'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="账户 ID" value={form.id}
                disabled={Boolean(editing)}
                onChange={(e) => setForm({ ...form, id: e.target.value })} />
              <TextField size="small" fullWidth label="账户名称" value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="柜台" value={form.venueId}
                onChange={(e) => setForm({ ...form, venueId: e.target.value })}>
                <MenuItem value="">—</MenuItem>
                {venues.map((venue) => <MenuItem key={venue.id} value={venue.id}>{venue.id} · {venue.name}</MenuItem>)}
              </TextField>
              <TextField size="small" fullWidth label="Broker" value={form.broker}
                onChange={(e) => setForm({ ...form, broker: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="BrokerID" value={form.brokerId}
                onChange={(e) => setForm({ ...form, brokerId: e.target.value })} />
              <TextField size="small" fullWidth label="InvestorID" value={form.investorId}
                onChange={(e) => setForm({ ...form, investorId: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="账户类型" value={form.accountType}
                onChange={(e) => setForm({ ...form, accountType: e.target.value })}>
                <MenuItem value="TRADING">TRADING</MenuItem>
                <MenuItem value="FIXTURE">FIXTURE</MenuItem>
              </TextField>
              <TextField size="small" select fullWidth label="状态" value={form.active ? 'true' : 'false'}
                onChange={(e) => setForm({ ...form, active: e.target.value === 'true' })}>
                <MenuItem value="true">启用</MenuItem>
                <MenuItem value="false">停用</MenuItem>
              </TextField>
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="余额" value={form.balance}
                onChange={(e) => setForm({ ...form, balance: e.target.value })} />
              <TextField size="small" fullWidth label="可用" value={form.available}
                onChange={(e) => setForm({ ...form, available: e.target.value })} />
              <TextField size="small" fullWidth label="保证金" value={form.margin}
                onChange={(e) => setForm({ ...form, margin: e.target.value })} />
            </Stack>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void save()}>保存</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
