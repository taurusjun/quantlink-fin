import { useEffect, useRef, useState } from 'react'
import { useOnline } from '../hooks/useOnline'
import MarketTicker from './MarketTicker'
import DeployEnvBadge, { deployEnvCopy, useDeployEnv } from './DeployEnvBadge'
import { useConfirm } from './ConfirmDialog'
import { useRole } from '../hooks/useRole'
import { useStrategyAlerts } from '../hooks/useStrategyAlerts'
import { useAppUpdate } from '../hooks/useAppUpdate'
import { apiGet, apiPost } from '../api/client'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import {
  Alert,
  AppBar,
  Badge,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  Drawer,
  List,
  Menu,
  MenuItem,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  ListSubheader,
  Snackbar,
  Stack,
  TextField,
  Toolbar,
  Typography,
} from '@mui/material'
import DashboardIcon from '@mui/icons-material/Dashboard'
import CandlestickChartIcon from '@mui/icons-material/CandlestickChart'
import ReceiptLongIcon from '@mui/icons-material/ReceiptLong'
import TuneIcon from '@mui/icons-material/Tune'
import MonitorHeartIcon from '@mui/icons-material/MonitorHeart'
import HistoryIcon from '@mui/icons-material/History'
import InsightsIcon from '@mui/icons-material/Insights'
import SettingsIcon from '@mui/icons-material/Settings'
import RefreshIcon from '@mui/icons-material/Refresh'
import NotificationsIcon from '@mui/icons-material/Notifications'
import WarningAmberIcon from '@mui/icons-material/WarningAmber'
import CalendarMonthIcon from '@mui/icons-material/CalendarMonth'

const DRAWER_WIDTH = 220

const NAV_GROUPS = [
  {
    label: '交易',
    items: [
      { to: '/', label: '交易驾驶舱', icon: <DashboardIcon fontSize="small" /> },
      { to: '/vol-desk', label: '波动率交易台', icon: <CandlestickChartIcon fontSize="small" /> },
      { to: '/strategy-center', label: '策略中心', icon: <TuneIcon fontSize="small" /> },
      { to: '/orders', label: '订单与成交', icon: <ReceiptLongIcon fontSize="small" /> },
      { to: '/manual-book', label: '手工簿', icon: <ReceiptLongIcon fontSize="small" /> },
      { to: '/alerts', label: '消息中心', icon: <NotificationsIcon fontSize="small" /> },
    ],
  },
  {
    label: '行情与指标',
    items: [
      { to: '/indicators', label: '指标中心', icon: <InsightsIcon fontSize="small" /> },
      { to: '/options', label: '期权链', icon: <CandlestickChartIcon fontSize="small" /> },
      { to: '/option-panel', label: '期权行情面板', icon: <InsightsIcon fontSize="small" /> },
    ],
  },
  {
    label: '风控与账务',
    items: [
      { to: '/accounting', label: '账务与结算', icon: <ReceiptLongIcon fontSize="small" /> },
      { to: '/execution', label: '执行拓扑', icon: <MonitorHeartIcon fontSize="small" /> },
      { to: '/system-alerts', label: '系统告警', icon: <WarningAmberIcon fontSize="small" /> },
    ],
  },
  {
    label: '数据与接入',
    items: [
      { to: '/common-config', label: '通用配置', icon: <TuneIcon fontSize="small" /> },
      { to: '/meta', label: '合约配置', icon: <SettingsIcon fontSize="small" /> },
      { to: '/venues', label: '柜台与账户', icon: <SettingsIcon fontSize="small" /> },
      { to: '/fees', label: '费率配置', icon: <SettingsIcon fontSize="small" /> },
      { to: '/calendar', label: '交易日历', icon: <CalendarMonthIcon fontSize="small" /> },
    ],
  },
  {
    label: '系统',
    items: [
      { to: '/audit', label: '审计日志', icon: <HistoryIcon fontSize="small" /> },
    ],
  },
]

/** Shown only while the control plane runs a broker acceptance test. */
const BROKER_TEST_GROUP = {
  label: '接入测试',
  items: [{ to: '/broker-test', label: 'Broker 测试监控', icon: <WarningAmberIcon fontSize="small" /> }],
}

function formatMarketAge(ms?: number) {
  if (ms == null) return '—'
  if (ms < 1_000) return `${ms}ms`
  if (ms < 60_000) return `${(ms / 1_000).toFixed(1)}s`
  const minutes = Math.floor(ms / 60_000)
  const seconds = Math.floor((ms % 60_000) / 1_000)
  return `${minutes}m${seconds}s`
}

export default function AppShell() {
  const confirm = useConfirm()
  const deployEnv = useDeployEnv()
  const envCopy = deployEnvCopy(deployEnv)
  const online = useOnline()
  const { canTrade } = useRole()
  const { alerts, count } = useStrategyAlerts(5000)
  const update = useAppUpdate(60_000)
  const previousAlertId = useRef(0)
  const [brokerTest, setBrokerTest] = useState(false)
  useEffect(() => {
    apiGet<{ enabled: boolean }>('/api/v1/broker-test')
      .then((status) => setBrokerTest(status.enabled === true))
      .catch(() => setBrokerTest(false))
  }, [])
  const navGroups = brokerTest ? [...NAV_GROUPS, BROKER_TEST_GROUP] : NAV_GROUPS
  const [calendar, setCalendar] = useState<null | {
    todayTradingDay: boolean
    nextTradingDay: string
    nextGapDays: number | null
  }>(null)
  const [sessionClock, setSessionClock] = useState<null | {
    closed: boolean
    trading: boolean
    message: string
    activeSession: string | null
    activeLabel?: string | null
    minutesToClose: number | null
    nextOpen?: string | null
    nextOpenLabel?: string | null
    sessions: Array<{ type: string; label: string; start: string; end: string;
      active: boolean; tradable?: boolean }>
  }>(null)
  const [connected, setConnected] = useState(false)
  type SystemStatus = {
    environment?: string
    controlPlane?: string
    agentOnline?: boolean
    orsRunning?: boolean
    marketFresh?: boolean
    marketAgeMs?: number
    ors?: Array<{
      ors_id: string
      venue_id?: string
      venue_name?: string
      status?: string
      login_status?: string
      agent_id?: string
      account_id?: string
      last_heartbeat?: string
      lastHeartbeatAgeMs?: number
    }>
  }
  const [system, setSystem] = useState<SystemStatus | null>(null)
  const [venueAnchor, setVenueAnchor] = useState<null | HTMLElement>(null)
  const navigate = useNavigate()
  const [reduceOnly, setReduceOnly] = useState(false)
  const [emergency, setEmergency] = useState<null | 'cancel' | 'stop' | 'reduce'>(null)
  const [emergencyAnchor, setEmergencyAnchor] = useState<null | HTMLElement>(null)
  const [clockOpen, setClockOpen] = useState(false)
  const [postClose, setPostClose] = useState<null | {
    asOf: string
    positionCount: number
    positions: Array<{
      account_id: string
      instrument_id: string
      long_qty: number
      short_qty: number
      avg_price: number
      updated_at?: string
    }>
    accounts: Array<{ id: string; name: string; balance: number; available: number; margin: number }>
    sessions: Array<{ type: string; label: string; start: string; end: string; active: boolean }>
  }>(null)
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [search, setSearch] = useState('')

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const tag = (event.target as HTMLElement | null)?.tagName
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
      if (event.altKey && event.code === 'KeyC') {
        event.preventDefault()
        setEmergency('cancel')
      } else if (event.altKey && event.code === 'KeyS') {
        event.preventDefault()
        setEmergency('stop')
      } else if (event.key === '/' && !event.metaKey && !event.ctrlKey) {
        event.preventDefault()
        setSearchOpen(true)
      } else if (event.key === 'F2') {
        event.preventDefault()
        navigate('/orders')
      } else if (event.key === 'F3') {
        event.preventDefault()
        navigate('/manual-book')
      } else if (event.key === 'F8') {
        event.preventDefault()
        setEmergency('cancel')
      } else if (event.key === 'F12') {
        event.preventDefault()
        setEmergency('stop')
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  useEffect(() => {
    const loadCalendar = () => {
      apiGet<{ todayTradingDay: boolean; nextTradingDay: string; nextGapDays: number | null }>(
        '/api/v1/calendar/status')
        .then(setCalendar)
        .catch(() => setCalendar(null))
    }
    loadCalendar()
    const timer = window.setInterval(loadCalendar, 3_600_000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    const loadClock = () => {
      apiGet<{
        closed: boolean
        trading: boolean
        message: string
        activeSession: string | null
        activeLabel?: string | null
        minutesToClose: number | null
        nextOpen?: string | null
        nextOpenLabel?: string | null
        sessions: Array<{ type: string; label: string; start: string; end: string;
          active: boolean; tradable?: boolean }>
      }>('/api/v1/calendar/session-clock?instrumentId=au2612')
        .then(setSessionClock)
        .catch(() => setSessionClock(null))
    }
    loadClock()
    const timer = window.setInterval(loadClock, 30_000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    const latest = alerts[0]?.alert_id ?? 0
    if (latest > 0 && latest !== previousAlertId.current) {
      setMessage(`策略触发提醒：${alerts[0]?.strategy_name ?? alerts[0]?.strategy_id} · ${alerts[0]?.instrument_id}`)
    }
    previousAlertId.current = latest
  }, [alerts])

  useEffect(() => {
    let cancelled = false
    const ping = () => {
      apiGet<SystemStatus>('/api/v1/system/status')
        .then((status) => {
          if (cancelled) return
          setSystem(status)
          setConnected(status.controlPlane === 'UP' && Boolean(status.agentOnline) && Boolean(status.orsRunning))
        })
        .catch(() => { if (!cancelled) { setSystem(null); setConnected(false) } })
    }
    void ping()
    const timer = window.setInterval(ping, 10000)
    return () => { cancelled = true; window.clearInterval(timer) }
  }, [])

  useEffect(() => {
    apiGet<Record<string, string>>('/api/v1/emergency/state')
      .then((state) => setReduceOnly(state.reduce_only === 'true'))
      .catch(() => setReduceOnly(false))
  }, [])

  const runEmergency = async () => {
    if (!emergency) return
    setBusy(true)
    try {
      if (emergency === 'cancel') {
        const result = await apiPost<{ total: number; published: number; failed: number }>(
          '/api/v1/emergency/cancel-all', { scope: 'ALL' })
        setMessage(`全撤：${result.total} 笔，已发 ${result.published}，失败 ${result.failed}`)
      } else if (emergency === 'stop') {
        await apiPost('/api/v1/emergency/stop-all', {})
        setMessage('已暂停全部策略、撤单并逐策略平仓；等待 runtime-agent 确认')
      } else {
        const next = !reduceOnly
        await apiPost('/api/v1/emergency/reduce-only', { enabled: next })
        setReduceOnly(next)
        setMessage(next ? '已切换为只减仓' : '已恢复双边交易')
      }
      setEmergency(null)
    } catch (ex) {
      setMessage(ex instanceof Error ? ex.message : '应急操作失败')
    } finally {
      setBusy(false)
    }
  }
  const exportDailyReport = () => {
    if (!postClose) return
    const lines = ['type,account,instrument,long,short,avg_price,equity,available,margin']
    for (const position of postClose.positions) {
      lines.push(['POSITION', position.account_id, position.instrument_id,
        position.long_qty, position.short_qty, position.avg_price, '', '', ''].join(','))
    }
    for (const account of postClose.accounts) {
      lines.push(['ACCOUNT', account.id, '', '', '', '',
        account.balance, account.available, account.margin].join(','))
    }
    const blob = new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `close-report-${new Date().toISOString().slice(0, 10)}.csv`
    anchor.click()
    URL.revokeObjectURL(url)
  }
  const openPostClose = () => {
    setClockOpen(true)
    setPostClose(null)
    apiGet<NonNullable<typeof postClose>>('/api/v1/calendar/post-close')
      .then(setPostClose)
      .catch(() => setPostClose(null))
  }

  const location = useLocation()
  const kiosk = new URLSearchParams(location.search).get('kiosk') === '1'

  useEffect(() => {
    setMessage('')
    const label = navGroups.flatMap((group) => group.items)
      .find((item) => item.to === location.pathname)?.label
    document.title = label ? `${envCopy.titlePrefix} ${label} · quantlink-fin` : `${envCopy.titlePrefix} quantlink-fin`
  }, [location.pathname, location.search, navGroups, envCopy.titlePrefix])

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        setSearchOpen((open) => !open)
      }
      if (event.key === 'Escape') setSearchOpen(false)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }} data-testid="app-shell">
      <Box component="a" href="#main-content"
        sx={{ position: 'fixed', left: 8, top: -40, zIndex: 2000, bgcolor: 'background.paper',
          px: 2, py: 1, borderRadius: 1, '&:focus': { top: 8 } }}>
        跳到主内容
      </Box>
      {!kiosk && <AppBar
        position="fixed"
        color="inherit"
        elevation={0}
        sx={{ zIndex: (theme) => theme.zIndex.drawer + 1, borderBottom: 1, borderColor: 'divider' }}
      >
        <Toolbar variant="dense" sx={{ gap: { xs: 1, md: 2 }, flexWrap: 'nowrap', overflow: 'hidden' }}>
          <Typography
            variant="h6"
            noWrap
            sx={{ letterSpacing: 0.5, whiteSpace: 'nowrap', flexShrink: 0 }}
          >
            quantlink-fin
          </Typography>
          <Typography
            variant="caption"
            color="text.secondary"
            noWrap
            sx={{ display: { xs: 'none', sm: 'block' }, whiteSpace: 'nowrap', flexShrink: 0 }}
          >
            期权/期货交易平台
          </Typography>
          <Box sx={{ flex: 1 }} />
          <Box sx={{ display: { xs: 'none', xl: 'flex' }, flexShrink: 0 }}>
            <MarketTicker />
          </Box>
          <DeployEnvBadge env={deployEnv} compact testId="app-deploy-env" sx={{ display: { xs: 'none', sm: 'inline-flex' } }} />
          <Chip
            size="small"
            color={system?.environment === 'LIVE' ? 'error' : 'warning'}
            variant="outlined"
            label={`交易 ${system?.environment ?? 'UNKNOWN'}`}
            data-testid="trading-env-chip"
            sx={{ display: { xs: 'none', sm: 'inline-flex' }, flexShrink: 0 }}
          />
          {(() => {
            const ors = system?.ors ?? []
            const orsOnline = ors.filter((row) => String(row.status).toUpperCase() === 'RUNNING').length
            const orsHalted = ors.some((row) => String(row.status).toUpperCase() === 'HALTED')
            const venueColor = !online ? 'warning' : orsHalted ? 'error'
              : ors.length > 0 && orsOnline < ors.length ? 'warning'
              : !connected ? 'error'
              : system && !system.marketFresh ? 'warning' : 'success'
            const venueLabel = !online ? '离线'
              : ors.length > 0
                ? `柜台 ${orsOnline}/${ors.length}${orsHalted ? ' · HALTED' : ''}`
                  + (system && !system.marketFresh ? ` · 行情延迟 ${formatMarketAge(system.marketAgeMs)}` : '')
                : !connected ? '通道断开'
                : system && !system.marketFresh ? `行情延迟 ${formatMarketAge(system.marketAgeMs)}`
                : '通道正常'
            return (
              <Chip size="small" color={venueColor} label={venueLabel}
                onClick={ors.length > 0 ? (event) => setVenueAnchor(event.currentTarget) : undefined}
                sx={{ display: { xs: 'none', sm: 'inline-flex' }, flexShrink: 0 }} />
            )
          })()}
          <Menu anchorEl={venueAnchor} open={Boolean(venueAnchor)} onClose={() => setVenueAnchor(null)}>
            <MenuItem disabled sx={{ opacity: 1 }}>
              <Typography variant="caption" color="text.secondary">
                逐柜台健康 · 行情龄为全局最新 tick
              </Typography>
            </MenuItem>
            {(system?.ors ?? []).map((row) => (
              <MenuItem key={row.ors_id} disabled sx={{ opacity: 1, display: 'block' }}>
                <Typography variant="body2">
                  {row.venue_name ?? row.venue_id ?? row.ors_id} · {row.ors_id}
                </Typography>
                <Typography variant="caption" color="text.secondary">
                  {row.status ?? 'UNKNOWN'} · 登录 {row.login_status ?? '—'}
                  {' · '}Agent {row.agent_id ?? '—'}
                  {system?.marketAgeMs != null ? ` · 行情 ${formatMarketAge(system.marketAgeMs)}` : ''}
                </Typography>
              </MenuItem>
            ))}
          </Menu>
          {calendar && (
            <Chip
              size="small"
              variant="outlined"
              color={calendar.todayTradingDay ? 'success' : 'warning'}
              label={calendar.todayTradingDay
                ? `下一交易日 ${calendar.nextTradingDay}`
                : `休市 · 下一交易日 ${calendar.nextTradingDay} (${calendar.nextGapDays ?? '—'}天)`}
              onClick={() => navigate('/calendar')}
              sx={{ display: { xs: 'none', xl: 'inline-flex' }, flexShrink: 0 }}
            />
          )}
          {sessionClock && (
            <Chip
              size="small"
              variant={!sessionClock.trading ? 'outlined' : 'filled'}
              color={!sessionClock.trading ? 'default'
                : (sessionClock.minutesToClose ?? 99) <= 15 ? 'warning' : 'success'}
              label={sessionClock.message}
              onClick={openPostClose}
              sx={{ display: { xs: 'none', md: 'inline-flex' }, flexShrink: 0 }}
            />
          )}
          <Box sx={{ display: { xs: 'none', md: canTrade ? 'block' : 'none' }, flexShrink: 0 }}>
            <Button size="small" variant="outlined" color="error"
              onClick={(event) => setEmergencyAnchor(event.currentTarget)}>
              应急
            </Button>
            <Menu anchorEl={emergencyAnchor} open={Boolean(emergencyAnchor)}
              onClose={() => setEmergencyAnchor(null)}>
              <MenuItem onClick={() => { setEmergencyAnchor(null); setEmergency('cancel') }}
                data-testid="kill-cancel-all">全撤</MenuItem>
              <MenuItem onClick={() => { setEmergencyAnchor(null); setEmergency('stop') }}
                data-testid="kill-stop-all">停全部并平仓</MenuItem>
              <MenuItem onClick={() => { setEmergencyAnchor(null); setEmergency('reduce') }}
                data-testid="kill-reduce-only">
                {reduceOnly ? '恢复双边交易' : '切换只减仓'}
              </MenuItem>
            </Menu>
          </Box>
        </Toolbar>
      </AppBar>}

      {!kiosk && <Drawer
        variant="permanent"
        sx={{
          width: DRAWER_WIDTH,
          flexShrink: 0,
          '& .MuiDrawer-paper': {
            width: DRAWER_WIDTH,
            boxSizing: 'border-box',
            overflowY: 'auto',
            borderRight: 1,
            borderColor: 'divider',
          },
        }}
      >
        <Toolbar variant="dense" />
        <List dense sx={{ px: 1 }}>
          {navGroups.map((group) => (
            <Box key={group.label}>
              <ListSubheader
                disableSticky
                sx={{
                  bgcolor: 'transparent',
                  px: 1.5,
                  pt: 1,
                  pb: 0.5,
                  lineHeight: '20px',
                  fontSize: 10,
                  letterSpacing: 1,
                  color: 'text.secondary',
                  textTransform: 'uppercase',
                }}
              >
                {group.label}
              </ListSubheader>
              {group.items.map((item) => (
                <ListItemButton
                  key={item.to}
                  component={NavLink}
                  to={item.to}
                  end={item.to === '/'}
                                    sx={{
                    borderRadius: 1,
                    mb: 0.5,
                    '&.active': { bgcolor: 'action.selected' },
                  }}
                >
                  <ListItemIcon sx={{ minWidth: 32 }}>
                    {item.to === '/alerts' && count > 0 ? (
                      <Badge color="warning" badgeContent={count} max={99}>
                        {item.icon}
                      </Badge>
                    ) : item.icon}
                  </ListItemIcon>
                  <ListItemText primary={item.label} primaryTypographyProps={{ fontSize: 13 }} />
                </ListItemButton>
              ))}
            </Box>
          ))}
        </List>
        <Divider sx={{ my: 1 }} />
        <Box sx={{ px: 2, py: 1 }}>
          <Typography variant="caption" color="text.secondary">
            策略中心 V2
          </Typography>
          <Typography variant="caption" color="text.secondary">
            版本 0.1.0 · M0
          </Typography>
          <Button
            size="small"
            sx={{ mt: 1 }}
            onClick={() => {
              localStorage.removeItem('qf_basic_auth')
              localStorage.removeItem('qf_offline')
              navigate('/login')
            }}
          >
            退出登录
          </Button>
        </Box>
      </Drawer>}

      <Box component="main" id="main-content"
        sx={{ flex: 1, minWidth: 0, width: '100%', maxWidth: 'none', mx: 'auto', p: { xs: 1.5, md: 2.5 }, mt: kiosk ? 0 : 6 }}>
        {sessionClock && !sessionClock.trading && (
          <Alert severity="warning" sx={{ mb: 2 }} data-testid="non-trading-banner">
            当前非交易时间：{sessionClock.message}
            {sessionClock.nextOpen ? `（下一开盘 ${sessionClock.nextOpen} ${sessionClock.nextOpenLabel ?? ''}）` : ''}
          </Alert>
        )}
        {sessionClock?.trading && sessionClock.minutesToClose != null
          && sessionClock.minutesToClose <= 15 && (
          <Alert severity="warning" data-testid="close-checklist-banner" sx={{ mb: 2 }}
            action={<Button color="inherit" size="small" onClick={openPostClose}>收盘清单</Button>}>
            距收盘 {Math.max(0, sessionClock.minutesToClose)} 分钟：核对持仓、未完成订单与账户权益，并导出日报。
          </Alert>
        )}
        {reduceOnly && (
          <Alert severity="warning" data-testid="reduce-only-banner" sx={{ mb: 2 }}
            action={<Button color="inherit" size="small" onClick={async () => {
              try {
                await apiPost('/api/v1/emergency/reduce-only', { enabled: false })
                setReduceOnly(false)
                setMessage('已恢复双边交易')
              } catch (ex) {
                setMessage(ex instanceof Error ? ex.message : '恢复失败')
              }
            }}>恢复双边</Button>}>
            只减仓模式已开启：禁止开仓，仅允许平仓与撤单。
          </Alert>
        )}
        <Outlet />
      </Box>

      <Dialog open={searchOpen} onClose={() => setSearchOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>跳转</DialogTitle>
        <DialogContent>
          <TextField autoFocus fullWidth size="small" placeholder="搜索页面 ⌘K"
            value={search} onChange={(event) => setSearch(event.target.value)} />
          <List dense sx={{ mt: 1 }}>
            {navGroups.flatMap((group) => group.items)
              .filter((item) => item.label.includes(search) || item.to.includes(search))
              .map((item) => (
                <ListItemButton key={item.to} onClick={() => {
                  navigate(item.to)
                  setSearchOpen(false)
                  setSearch('')
                }}>
                  <ListItemIcon>{item.icon}</ListItemIcon>
                  <ListItemText primary={item.label} secondary={item.to} />
                </ListItemButton>
              ))}
          </List>
        </DialogContent>
      </Dialog>

      <Dialog open={clockOpen} onClose={() => setClockOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>盘后查询</DialogTitle>
        <DialogContent>
          {!postClose ? <Typography variant="body2">加载中…</Typography> : (
            <Stack spacing={1.5}>
              <Typography variant="body2" color="text.secondary">
                {postClose.asOf} · 持仓 {postClose.positionCount} 行 · 来自存储快照
              </Typography>
              {postClose.sessions?.map((session) => (
                <Chip key={session.type} size="small"
                  color={session.active ? 'success' : 'default'}
                  label={`${session.label} ${session.start}-${session.end}${session.active ? ' · 交易中' : ''}`} />
              ))}
              {postClose.accounts.map((account) => (
                <Box key={account.id} sx={{ borderTop: 1, borderColor: 'divider', pt: 1 }}>
                  <Typography variant="subtitle2">{account.name} · {account.id}</Typography>
                  <Typography variant="caption" color="text.secondary">
                    权益 {account.balance?.toFixed(2)} · 可用 {account.available?.toFixed(2)} · 保证金 {account.margin?.toFixed(2)}
                  </Typography>
                </Box>
              ))}
              {postClose.positions.length ? postClose.positions.map((position) => (
                <Typography key={`${position.account_id}-${position.instrument_id}`} variant="body2">
                  {position.account_id} · {position.instrument_id} · 多 {position.long_qty} / 空 {position.short_qty}
                  {' '}· 均价 {Number(position.avg_price ?? 0).toFixed(3)}
                </Typography>
              )) : <Alert severity="info">当前没有持仓记录。</Alert>}
            </Stack>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={exportDailyReport} disabled={!postClose}>导出日报</Button>
          <Button onClick={() => setClockOpen(false)}>关闭</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={emergency !== null} onClose={() => !busy && setEmergency(null)} fullWidth maxWidth="xs">
        <DialogTitle>
          {emergency === 'cancel' ? '全撤确认' : emergency === 'stop' ? '停止全部并平仓' : reduceOnly ? '恢复双边交易' : '切换只减仓'}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2">
            {emergency === 'cancel' && '将向所有未完成订单发送撤单请求，并显示逐单回执。不会假装已撤。'}
            {emergency === 'stop' && '将暂停所有 ACTIVE 策略、撤单、逐策略平仓，再请求 runtime-agent 停止实例。此操作会进入审计；需要保留仓位请改用单个策略“停止报价”。'}
            {emergency === 'reduce' && (reduceOnly ? '恢复后允许买入开仓。' : '只减仓模式禁止一切开仓（买/卖），只允许平仓；开启时自动撤开仓挂单。')}
          </Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setEmergency(null)} disabled={busy}>取消</Button>
          <Button variant="contained" color="error" onClick={() => void runEmergency()} disabled={busy}>
            确认执行
          </Button>
        </DialogActions>
      </Dialog>

      {update.available && (
        <Box
          sx={{
            position: 'fixed',
            right: 24,
            bottom: 24,
            zIndex: (theme) => theme.zIndex.snackbar + 1,
            display: 'flex',
            alignItems: 'center',
            gap: 1.5,
            pl: 2.5,
            pr: 0.75,
            py: 0.75,
            borderRadius: 999,
            bgcolor: '#ffffff',
            color: '#1f1f1f',
            boxShadow: '0 8px 32px rgba(0,0,0,0.24)',
          }}
        >
          <Typography sx={{ fontSize: 15, whiteSpace: 'nowrap' }}>页面有新版本</Typography>
          <Button
            variant="contained"
            size="small"
            startIcon={<RefreshIcon />}
            onClick={() => {
              void confirm({
                title: '刷新页面',
                message: '刷新会丢失未提交的表单或确认框，确认刷新？',
                confirmLabel: '刷新',
                danger: true,
              }).then((ok) => { if (ok) update.reload() })
            }}
            sx={{
              borderRadius: 999,
              bgcolor: '#5b4cff',
              color: '#ffffff',
              '&:hover': { bgcolor: '#4a3ce8' },
            }}
          >
            立即刷新
          </Button>
        </Box>
      )}

      <Snackbar
        open={Boolean(message)}
        autoHideDuration={6000}
        onClose={() => setMessage('')}
        message={message}
        action={count > 0 ? (
          <Button color="inherit" size="small" onClick={() => {
            setMessage('')
            const strategyId = alerts[0]?.strategy_id
            navigate(strategyId
              ? `/strategy-center?strategyId=${encodeURIComponent(strategyId)}&tab=messages`
              : '/strategy-center')
          }}>
            查看策略
          </Button>
        ) : undefined}
      />
    </Box>
  )
}
