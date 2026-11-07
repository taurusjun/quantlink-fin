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
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import AddIcon from '@mui/icons-material/Add'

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

const EMPTY_VENUE = {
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

const EMPTY_ACCOUNT = {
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
  tickSize: '0.01',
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
  const [venues, setVenues] = useState<Venue[]>([])
  const [venueOpen, setVenueOpen] = useState(false)
  const [venueEditing, setVenueEditing] = useState<string | null>(null)
  const [venueForm, setVenueForm] = useState({ ...EMPTY_VENUE })
  const [accounts, setAccounts] = useState<Account[]>([])
  const [accountOpen, setAccountOpen] = useState(false)
  const [accountEditing, setAccountEditing] = useState<string | null>(null)
  const [accountForm, setAccountForm] = useState({ ...EMPTY_ACCOUNT })

  const reloadVenues = useCallback(async () => {
    try {
      setVenues(await apiGet<Venue[]>('/api/v1/exchanges'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载柜台失败')
    }
  }, [])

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

  const reloadAccounts = useCallback(async () => {
    try {
      setAccounts(await apiGet<Account[]>('/api/v1/accounts/config'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '加载账户失败')
    }
  }, [])

  useEffect(() => {
    void reload()
    void reloadVenues()
    void reloadAccounts()
  }, [reload, reloadVenues, reloadAccounts])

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
      tickSize: Number(form.tickSize) || 0.01,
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

  const openVenueCreate = () => {
    setVenueEditing(null)
    setVenueForm({ ...EMPTY_VENUE })
    setVenueOpen(true)
  }

  const openVenueEdit = (row: Venue) => {
    setVenueEditing(row.id)
    setVenueForm({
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
    setVenueOpen(true)
  }

  const saveVenue = async () => {
    setError('')
    if (!venueForm.id.trim() || !venueForm.name.trim()) {
      setError('柜台代码和名称必填')
      return
    }
    const payload = {
      id: venueForm.id.trim().toUpperCase(),
      name: venueForm.name.trim(),
      venueType: venueForm.venueType,
      enabled: venueForm.enabled,
      frontAddress: venueForm.frontAddress.trim(),
      mdAddress: venueForm.mdAddress.trim(),
      brokerId: venueForm.brokerId.trim(),
      investorId: venueForm.investorId.trim(),
      sortOrder: Number(venueForm.sortOrder) || 100,
    }
    try {
      if (venueEditing) {
        await apiPut(`/api/v1/exchanges/${venueEditing}`, payload)
        setNotice(`已更新柜台 ${venueForm.id}`)
      } else {
        await apiPost('/api/v1/exchanges', payload)
        setNotice(`已新增柜台 ${venueForm.id}`)
      }
      setVenueOpen(false)
      await reloadVenues()
      window.dispatchEvent(new Event('qf-venues-changed'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存柜台失败')
    }
  }

  const toggleVenue = async (row: Venue) => {
    setError('')
    try {
      await apiPut(`/api/v1/exchanges/${row.id}`, { enabled: !row.configured })
      await reloadVenues()
      window.dispatchEvent(new Event('qf-venues-changed'))
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '更新柜台状态失败')
    }
  }

  const openAccountCreate = () => {
    setAccountEditing(null)
    setAccountForm({ ...EMPTY_ACCOUNT })
    setAccountOpen(true)
  }

  const openAccountEdit = (row: Account) => {
    setAccountEditing(row.id)
    setAccountForm({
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
    setAccountOpen(true)
  }

  const saveAccount = async () => {
    setError('')
    try {
      await apiPost('/api/v1/accounts/config', {
        id: accountForm.id.trim(),
        name: accountForm.name.trim(),
        broker: accountForm.broker,
        venueId: accountForm.venueId || null,
        investorId: accountForm.investorId,
        brokerId: accountForm.brokerId,
        accountType: accountForm.accountType,
        active: accountForm.active,
        balance: Number(accountForm.balance) || 0,
        available: Number(accountForm.available) || 0,
        margin: Number(accountForm.margin) || 0,
      })
      setAccountOpen(false)
      setNotice(`已保存账户 ${accountForm.id}`)
      await reloadAccounts()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存账户失败')
    }
  }

  if (loading) return <PageSkeleton cards={4} />

  return (
    <Stack spacing={2} data-testid="meta-config-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Box>
          <Typography variant="h5">品种配置</Typography>
          <Typography variant="caption" color="text.secondary">
            品种是统一枚举；指标、策略、手工交易只能从这里选择，不再手输代码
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
                  <TableCell align="right">
                    <Button size="small" onClick={() => openEdit(row)}>编辑</Button>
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

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Box>
              <Typography variant="subtitle2">交易所柜台</Typography>
              <Typography variant="caption" color="text.secondary">
                启用后立即出现在顶部场所下拉；CTP 柜台仍需对应 C++ Adapter 在线
              </Typography>
            </Box>
            <Button size="small" variant="outlined" startIcon={<AddIcon />} onClick={openVenueCreate}>
              新增柜台
            </Button>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small" data-testid="venue-config-table">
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
                    <Button size="small" onClick={() => openVenueEdit(row)}>编辑</Button>
                    <Button size="small" color={row.configured ? 'warning' : 'success'}
                      onClick={() => void toggleVenue(row)}>
                      {row.configured ? '停用' : '启用'}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Card variant="outlined">
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Box>
              <Typography variant="subtitle2">柜台账户</Typography>
              <Typography variant="caption" color="text.secondary">
                账户归属柜台，ORS 再绑定账户；密码/密钥不在这里明文展示
              </Typography>
            </Box>
            <Button size="small" variant="outlined" startIcon={<AddIcon />} onClick={openAccountCreate}>
              新增账户
            </Button>
          </Stack>
          <Divider sx={{ mb: 1 }} />
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>账户</TableCell>
                <TableCell>名称</TableCell>
                <TableCell>柜台</TableCell>
                <TableCell>BrokerID</TableCell>
                <TableCell>InvestorID</TableCell>
                <TableCell>类型</TableCell>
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
                  <TableCell>
                    <Chip size="small" color={row.active ? 'success' : 'default'} label={row.active ? '启用' : '停用'} />
                  </TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => openAccountEdit(row)}>编辑</Button>
                  </TableCell>
                </TableRow>
              ))}
              {accounts.length === 0 && (
                <TableRow><TableCell colSpan={8} align="center">暂无账户</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </CardContent>
      </Card>

      <Alert severity="info">
        停用的品种不会出现在指标和策略的下拉框中；已有引用不会被删除。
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

      <Dialog open={venueOpen} onClose={() => setVenueOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{venueEditing ? `编辑柜台 ${venueEditing}` : '新增交易所柜台'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="柜台代码" value={venueForm.id}
                disabled={Boolean(venueEditing)}
                onChange={(e) => setVenueForm({ ...venueForm, id: e.target.value })} />
              <TextField size="small" fullWidth label="显示名称" value={venueForm.name}
                onChange={(e) => setVenueForm({ ...venueForm, name: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="类型" value={venueForm.venueType}
                onChange={(e) => setVenueForm({ ...venueForm, venueType: e.target.value })}>
                <MenuItem value="SIM">SIM（进程内模拟）</MenuItem>
                <MenuItem value="CTP">CTP（真实柜台）</MenuItem>
              </TextField>
              <TextField size="small" fullWidth label="排序" value={venueForm.sortOrder}
                onChange={(e) => setVenueForm({ ...venueForm, sortOrder: e.target.value })} />
            </Stack>
            <TextField size="small" fullWidth label="交易前置" value={venueForm.frontAddress}
              placeholder="tcp://host:port"
              onChange={(e) => setVenueForm({ ...venueForm, frontAddress: e.target.value })} />
            <TextField size="small" fullWidth label="行情前置" value={venueForm.mdAddress}
              placeholder="tcp://host:port"
              onChange={(e) => setVenueForm({ ...venueForm, mdAddress: e.target.value })} />
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="BrokerID" value={venueForm.brokerId}
                onChange={(e) => setVenueForm({ ...venueForm, brokerId: e.target.value })} />
              <TextField size="small" fullWidth label="InvestorID" value={venueForm.investorId}
                onChange={(e) => setVenueForm({ ...venueForm, investorId: e.target.value })} />
            </Stack>
            <TextField size="small" select label="状态" value={venueForm.enabled ? 'true' : 'false'}
              onChange={(e) => setVenueForm({ ...venueForm, enabled: e.target.value === 'true' })}>
              <MenuItem value="true">启用</MenuItem>
              <MenuItem value="false">停用</MenuItem>
            </TextField>
            <Alert severity="info">
              这里只存柜台元数据，不存密码。CTP 柜台要真正可下单，还需要对应的 C++ Adapter 和前置在线。
            </Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setVenueOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void saveVenue()}>保存</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={accountOpen} onClose={() => setAccountOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{accountEditing ? `编辑账户 ${accountEditing}` : '新增柜台账户'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="账户 ID" value={accountForm.id}
                disabled={Boolean(accountEditing)}
                onChange={(e) => setAccountForm({ ...accountForm, id: e.target.value })} />
              <TextField size="small" fullWidth label="账户名称" value={accountForm.name}
                onChange={(e) => setAccountForm({ ...accountForm, name: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="柜台" value={accountForm.venueId}
                onChange={(e) => setAccountForm({ ...accountForm, venueId: e.target.value })}>
                <MenuItem value="">—</MenuItem>
                {venues.map((venue) => <MenuItem key={venue.id} value={venue.id}>{venue.id} · {venue.name}</MenuItem>)}
              </TextField>
              <TextField size="small" fullWidth label="Broker" value={accountForm.broker}
                onChange={(e) => setAccountForm({ ...accountForm, broker: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="BrokerID" value={accountForm.brokerId}
                onChange={(e) => setAccountForm({ ...accountForm, brokerId: e.target.value })} />
              <TextField size="small" fullWidth label="InvestorID" value={accountForm.investorId}
                onChange={(e) => setAccountForm({ ...accountForm, investorId: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" select fullWidth label="账户类型" value={accountForm.accountType}
                onChange={(e) => setAccountForm({ ...accountForm, accountType: e.target.value })}>
                <MenuItem value="TRADING">TRADING</MenuItem>
                <MenuItem value="FIXTURE">FIXTURE</MenuItem>
              </TextField>
              <TextField size="small" select fullWidth label="状态" value={accountForm.active ? 'true' : 'false'}
                onChange={(e) => setAccountForm({ ...accountForm, active: e.target.value === 'true' })}>
                <MenuItem value="true">启用</MenuItem>
                <MenuItem value="false">停用</MenuItem>
              </TextField>
            </Stack>
            <Stack direction="row" spacing={2}>
              <TextField size="small" fullWidth label="余额" value={accountForm.balance}
                onChange={(e) => setAccountForm({ ...accountForm, balance: e.target.value })} />
              <TextField size="small" fullWidth label="可用" value={accountForm.available}
                onChange={(e) => setAccountForm({ ...accountForm, available: e.target.value })} />
              <TextField size="small" fullWidth label="保证金" value={accountForm.margin}
                onChange={(e) => setAccountForm({ ...accountForm, margin: e.target.value })} />
            </Stack>
            <Alert severity="info">
              这里配置账户归属和柜台参数；CTP 密码/密钥仍由安全配置提供，页面不显示明文。
            </Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAccountOpen(false)}>取消</Button>
          <Button variant="contained" onClick={() => void saveAccount()}>保存</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}
