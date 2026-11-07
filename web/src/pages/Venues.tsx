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
import Accounts from './Accounts'

type Venue = {
  id: string
  name: string
  type: 'SIM' | 'CTP'
  enabled: boolean
  configured: boolean
  frontAddress: string
  mdAddress: string
  brokerId: string
  investorId: string
  sortOrder: number
}

const EMPTY = {
  id: '',
  name: '',
  venueType: 'CTP',
  enabled: true,
  frontAddress: '',
  mdAddress: '',
  brokerId: '',
  investorId: '',
  sortOrder: '100',
}

export default function Venues() {
  const [venues, setVenues] = useState<Venue[]>([])
  const [loading, setLoading] = useState(true)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<string | null>(null)
  const [form, setForm] = useState({ ...EMPTY })
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const reload = useCallback(async () => {
    try {
      setVenues(await apiGet<Venue[]>('/api/v1/exchanges'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载柜台失败')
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

  const openEdit = (row: Venue) => {
    setEditing(row.id)
    setForm({
      id: row.id,
      name: row.name,
      venueType: row.type,
      enabled: row.configured,
      frontAddress: row.frontAddress ?? '',
      mdAddress: row.mdAddress ?? '',
      brokerId: row.brokerId ?? '',
      investorId: row.investorId ?? '',
      sortOrder: String(row.sortOrder ?? 100),
    })
    setOpen(true)
  }

  const save = async () => {
    setError('')
    if (!form.id.trim() || !form.name.trim()) {
      setError('柜台代码和名称必填')
      return
    }
    const payload = {
      id: form.id.trim().toUpperCase(),
      name: form.name.trim(),
      venueType: form.venueType,
      enabled: form.enabled,
      frontAddress: form.frontAddress.trim(),
      mdAddress: form.mdAddress.trim(),
      brokerId: form.brokerId.trim(),
      investorId: form.investorId.trim(),
      sortOrder: Number(form.sortOrder) || 100,
    }
    try {
      if (editing) {
        await apiPut(`/api/v1/exchanges/${editing}`, payload)
        setNotice(`已更新柜台 ${form.id}`)
      } else {
        await apiPost('/api/v1/exchanges', payload)
        setNotice(`已新增柜台 ${form.id}`)
      }
      setOpen(false)
      await reload()
      window.dispatchEvent(new Event('qf-venues-changed'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存柜台失败')
    }
  }

  const toggle = async (row: Venue) => {
    try {
      await apiPut(`/api/v1/exchanges/${row.id}`, { enabled: !row.configured })
      await reload()
      window.dispatchEvent(new Event('qf-venues-changed'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '更新柜台失败')
    }
  }

  if (loading) return <PageSkeleton cards={2} />

  return (
    <Stack spacing={2} data-testid="venues-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">柜台与账户</Typography>
          <Typography variant="caption" color="text.secondary">
            交易所柜台与归属账户一起配置；合约基础数据和费率仍独立。
          </Typography>
        </Box>
        <Button variant="contained" size="small" startIcon={<AddIcon />} onClick={openCreate}>
          新增柜台
        </Button>
      </Stack>

      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {error && <Alert severity="error" onClose={() => setError('')}>{error}</Alert>}

      <Card variant="outlined">
        <CardContent>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>柜台代码</TableCell>
                <TableCell>名称</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>交易前置</TableCell>
                <TableCell>行情前置</TableCell>
                <TableCell>Broker</TableCell>
                <TableCell>Investor</TableCell>
                <TableCell>状态</TableCell>
                <TableCell align="right">排序</TableCell>
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {venues.map((row) => (
                <TableRow key={row.id} hover>
                  <TableCell sx={{ fontWeight: 600 }}>{row.id}</TableCell>
                  <TableCell>{row.name}</TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={row.type} /></TableCell>
                  <TableCell>{row.frontAddress || '—'}</TableCell>
                  <TableCell>{row.mdAddress || '—'}</TableCell>
                  <TableCell>{row.brokerId || '—'}</TableCell>
                  <TableCell>{row.investorId || '—'}</TableCell>
                  <TableCell>
                    <Chip size="small" color={row.configured ? 'success' : 'default'}
                      label={row.configured ? (row.enabled ? '启用' : '配置已启用/Adapter离线') : '停用'} />
                  </TableCell>
                  <TableCell align="right">{row.sortOrder}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => openEdit(row)}>编辑</Button>
                    <Button size="small" color={row.configured ? 'warning' : 'success'}
                      onClick={() => void toggle(row)}>
                      {row.configured ? '停用' : '启用'}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Accounts />

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{editing ? `编辑柜台 ${editing}` : '新增交易所柜台'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="柜台代码" value={form.id}
                disabled={Boolean(editing)}
                onChange={(e) => setForm({ ...form, id: e.target.value })} />
              <TextField size="small" fullWidth label="显示名称" value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="类型" value={form.venueType}
                onChange={(e) => setForm({ ...form, venueType: e.target.value })}>
                <MenuItem value="SIM">SIM（进程内模拟）</MenuItem>
                <MenuItem value="CTP">CTP（真实柜台）</MenuItem>
              </TextField>
              <TextField size="small" fullWidth label="排序" value={form.sortOrder}
                onChange={(e) => setForm({ ...form, sortOrder: e.target.value })} />
            </Stack>
            <TextField size="small" fullWidth label="交易前置" value={form.frontAddress}
              placeholder="tcp://host:port"
              onChange={(e) => setForm({ ...form, frontAddress: e.target.value })} />
            <TextField size="small" fullWidth label="行情前置" value={form.mdAddress}
              placeholder="tcp://host:port"
              onChange={(e) => setForm({ ...form, mdAddress: e.target.value })} />
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="BrokerID" value={form.brokerId}
                onChange={(e) => setForm({ ...form, brokerId: e.target.value })} />
              <TextField size="small" fullWidth label="InvestorID" value={form.investorId}
                onChange={(e) => setForm({ ...form, investorId: e.target.value })} />
            </Stack>
            <TextField size="small" select label="状态" value={form.enabled ? 'true' : 'false'}
              onChange={(e) => setForm({ ...form, enabled: e.target.value === 'true' })}>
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
    </Stack>
  )
}
