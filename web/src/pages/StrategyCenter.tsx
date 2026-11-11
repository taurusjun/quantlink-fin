import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { apiDelete, apiGet, apiPost, apiPut } from '../api/client'
import { cloneIndicatorsForStrategy } from '../utils/indicatorCopies'
import { scopedTickKey, useMarketData, type StrategyPnl } from '../hooks/useMarketData'
import { formatDateTime } from '../utils/format'
import PageSkeleton from '../components/PageSkeleton'
import { useConfirm } from '../components/ConfirmDialog'
import DangerousActionDialog, { type DangerousActionSpec } from '../components/DangerousActionDialog'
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
  Drawer,
  Menu,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  FormControlLabel,
  Switch,
  Typography,
} from '@mui/material'
import RefreshIcon from '@mui/icons-material/Refresh'
import WarningAmberIcon from '@mui/icons-material/WarningAmber'
import StarIcon from '@mui/icons-material/Star'
import StarBorderIcon from '@mui/icons-material/StarBorder'

type InstrumentOption = {
  id: string
  exchange: string
  instrument_type: string
  active: boolean
}

type IndicatorOption = {
  id: string
  name: string
  indicator_type: string
  strategy_id?: string | null
  unit?: string
  params_json?: string
  warning_threshold?: number | null
  critical_threshold?: number | null
  enabled: boolean
}

type Strategy = {
  id: string
  name: string
  strategyType: string
  target?: string | null
  configJson?: string | null
  status: string
  strategyStatus: string
  version: string
  currentVersion: string
  deploymentStatus: string
  deploymentState?: string | null
  environment?: string | null
  deploymentId?: number | null
  generation?: number | null
  actualState?: string | null
  accountId?: string | null
  accountName?: string | null
  counterpartyId?: string | null
  counterpartyName?: string | null
  agentId?: string | null
  orsId?: string | null
  targetAgentId?: string | null
  targetOrsId?: string | null
  parentStrategyId?: string | null
  forkedFromVersion?: string | null
  positionQty?: number
  openOrders?: number
  unassignedCount?: number
  exchanges: string[]
  pnl?: number
  realizedPnl?: number
  fees?: number
}

type Account = {
  id: string
  name: string
  counterpartyId?: string
  counterpartyName?: string
  balance?: number
  equity?: number
  available?: number
  margin?: number
  snapshotSource?: string
  snapshotAsOf?: string
  preCloseEquity?: number
  stale?: boolean
  active?: boolean
  status?: string
  positionRows?: number
  unassignedCount?: number
}

type Unassigned = {
  unassigned_id: number
  trade_id: string
  client_order_id?: number
  account_id: string
  counterparty_id: string
  exchange: string
  instrument_id: string
  side: string
  price: number
  qty: number
  source: string
  status: string
  created_at: string
}

type Book = {
  book_id: string
  book_type: string
  account_id?: string
  display_name: string
  account_name?: string
}

type Overview = {
  generatedAt: string
  strategies: Strategy[]
  accounts: Account[]
  unassigned: Unassigned[]
  unassignedQty: number
  books: Book[]
  summary: {
    strategyCount: number
    accountCount: number
    unassignedCount: number
    unassignedQty: number
  }
}

type Position = Record<string, unknown> & {
  instrument_id: string
  exchange?: string
  long_qty?: number
  short_qty?: number
  today_long?: number
  today_short?: number
  yesterday_long?: number
  yesterday_short?: number
  avg_price?: number
  multiplier?: number
  position_epoch?: number
  source?: string
  as_of?: string
}

type Order = Record<string, unknown> & {
  client_order_id: number
  instrument_id: string
  side: string
  offset_flag?: string
  price: number
  qty: number
  filled_qty: number
  status: string
  exchange?: string
  book_id?: string
  created_at?: string
}

type Trade = Record<string, unknown> & {
  trade_id: string
  client_order_id: number
  instrument_id: string
  side: string
  price: number
  qty: number
  exchange?: string
  book_id?: string
  created_at?: string
}

type Indicator = {
  id: string
  name: string
  indicator_type: string
  symbol?: string
  unit?: string
  color?: string
  value?: number | null
  status?: string | null
  message?: string | null
  value_ts?: string | null
  warning_threshold?: number | null
  critical_threshold?: number | null
}

type AccountPnl = {
  as_of?: string
  equity?: number
  cash?: number
  deposit?: number
  withdraw?: number
  realized?: number
  unrealized?: number
  fees?: number
  source?: string
  stale?: boolean
}

type PairConfig = {
  leg1: string
  leg2: string
  price_ratio?: number
  tick_size?: number
  entry_spread?: number
  exit_spread?: number
  max_pair_position?: number
}

type Pnl = {
  cashFlow: number
  marketValue: number
  realized?: number
  unrealized?: number
  fees: number
  pnl: number
  source: string
  asOf: string
  markSource?: string
  stale?: boolean
  positions: Array<Record<string, unknown>>
}

type PnlHistoryRow = {
  as_of: string
  cash_flow: number
  market_value: number
  fees: number
  pnl: number
  source: string
}

type ReconIssue = {
  type?: string
  instrumentId?: string
  detail?: string
  severity?: string
}

type StrategyAlertRow = {
  alert_id: number
  strategy_id: string
  instrument_id: string
  side: string
  price: number
  qty: number
  reason: string
  status: string
  created_at: string
  acked_at: string | null
  acked_by: string
}

type AuditRow = {
  actor: string
  action: string
  target?: string
  payload_json?: string
  request_id?: string
  created_at: string
}

type ManualPreview = {
  allowed: boolean
  reasons: string[]
  warnings: string[]
  requiresConfirmation: boolean
  notional: number
  margin: number
  available: number
  instrumentType?: string
  tickSize?: number
  lotSize?: number
  resolvedOffset?: string
  exchange?: string
}

type ScopedQuote = {
  instrumentId: string
  exchange: string
  counterpartyId: string
  lastPrice: number
  bidPrice: number
  askPrice: number
  bidQty: number
  askQty: number
  changePct: number
  timestampMs: number
  source: string
}

type StrategyDetail = {
  strategy: Strategy
  quotes?: Record<string, ScopedQuote>
  positions: Position[]
  indicators: Indicator[]
  pairConfig?: PairConfig | null
  pnl: Pnl
  orders: Order[]
  orderPage: number
  orderSize: number
  orderCount: number
  trades: Trade[]
  tradePage: number
  tradeSize: number
  tradeCount: number
  versions: Array<Record<string, unknown>>
  deployments: Array<Record<string, unknown>>
  accountContext?: Account
  accountPnl?: AccountPnl | null
  accountStrategies?: Array<Record<string, unknown>>
  reconciliation?: Record<string, unknown>
}

type AccountDetail = {
  account: Account
  positions: Array<Record<string, unknown>>
  strategies: Array<Record<string, unknown>>
  books: Book[]
  unassigned: Unassigned[]
  pnlAttribution?: {
    strategyUnrealized: number
    strategyRealized: number
    strategyFees: number
    accountUnrealized: number
    difference: number
    coveredStrategies: number
    totalStrategies: number
    note?: string
  }
  summary: {
    accountNet: number
    strategyNet: number
    manualNet: number
    unassignedNet: number
    difference: number
  }
}

const statusColor = (status?: string | null): 'success' | 'warning' | 'error' | 'default' => {
  const value = (status ?? '').toUpperCase()
  if (['ACTIVE', 'RUNNING', 'VALIDATED', 'BOUND'].includes(value)) return 'success'
  if (['FAILED', 'ERROR', 'MISMATCH', 'FENCED'].includes(value)) return 'error'
  if (['PENDING', 'DEPLOYING', 'PARTIAL', 'NEW', 'OPEN', 'DRAFT'].includes(value)) return 'warning'
  return 'default'
}

function money(value: unknown) {
  const number = typeof value === 'number' ? value : Number(value ?? 0)
  return Number.isFinite(number) ? number.toFixed(2) : '0.00'
}

function price(value: unknown) {
  const number = typeof value === 'number' ? value : Number(value)
  return Number.isFinite(number)
    ? number.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 4 })
    : '-'
}

function pnlColor(value: unknown) {
  const number = typeof value === 'number' ? value : Number(value ?? 0)
  return number > 0 ? 'success.main' : number < 0 ? 'error.main' : 'text.secondary'
}

function contextWarning(strategy: Strategy) {
  return Boolean(strategy.deploymentId && strategy.targetAgentId
    && strategy.agentId && strategy.targetAgentId !== strategy.agentId)
    || Boolean(strategy.deploymentId && strategy.targetOrsId
      && strategy.orsId && strategy.targetOrsId !== strategy.orsId)
}

const favoriteKey = 'qf_strategy_favorites'
const recentKey = 'qf_strategy_recent'
const columnsKey = 'qf_strategy_columns'

type VisibleColumns = { target: boolean; exchanges: boolean; version: boolean }
const defaultColumns: VisibleColumns = { target: true, exchanges: true, version: true }

function readColumns(): VisibleColumns {
  try {
    const value = JSON.parse(localStorage.getItem(columnsKey) ?? 'null')
    return value && typeof value === 'object'
      ? { ...defaultColumns, ...value } : defaultColumns
  } catch {
    return defaultColumns
  }
}

function readIds(key: string): string[] {
  try {
    const value = JSON.parse(localStorage.getItem(key) ?? '[]')
    return Array.isArray(value) ? value.filter((item) => typeof item === 'string') : []
  } catch {
    return []
  }
}

export default function StrategyCenter() {
  const navigate = useNavigate()
  const confirm = useConfirm()
  const [searchParams, setSearchParams] = useSearchParams()
  const { strategyPnl } = useMarketData()
  const [overview, setOverview] = useState<Overview | null>(null)
  const [query, setQuery] = useState(searchParams.get('q') ?? '')
  const [favoriteOnly, setFavoriteOnly] = useState(searchParams.get('favorite') === '1')
  const [recentOnly, setRecentOnly] = useState(false)
  const [favorites, setFavorites] = useState<string[]>(() => readIds(favoriteKey))
  const [recent, setRecent] = useState<string[]>(() => readIds(recentKey))
  const [columns, setColumns] = useState<VisibleColumns>(() => readColumns())
  const [columnAnchor, setColumnAnchor] = useState<HTMLElement | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [tab, setTab] = useState(() => searchParams.get('tab') === 'unassigned' ? 2 : 0)
  const [detailInitialTab, setDetailInitialTab] = useState(0)
  const deepLinkOpened = useRef('')
  const [detail, setDetail] = useState<StrategyDetail | null>(null)
  const [detailLoading, setDetailLoading] = useState(false)
  const [accountDetail, setAccountDetail] = useState<AccountDetail | null>(null)
  const [accountLoading, setAccountLoading] = useState(false)
  const [claim, setClaim] = useState<Unassigned | null>(null)
  const [instrumentOptions, setInstrumentOptions] = useState<InstrumentOption[]>([])
  const [indicatorOptions, setIndicatorOptions] = useState<IndicatorOption[]>([])
  const [editSource, setEditSource] = useState<Strategy | null>(null)
  const [editName, setEditName] = useState('')
  const [editTarget, setEditTarget] = useState('')
  const [editIndicators, setEditIndicators] = useState<string[]>([])
  const [editMaxPosition, setEditMaxPosition] = useState('20')
  const [editMaxLoss, setEditMaxLoss] = useState('0')
  const [editLeg1, setEditLeg1] = useState('')
  const [editLeg2, setEditLeg2] = useState('')
  const [editPair] = useState<PairConfig | null>(null)
  const [editBusy, setEditBusy] = useState(false)
  const [copySource, setCopySource] = useState<Strategy | null>(null)
  const [copyName, setCopyName] = useState('')
  const [copyBusy, setCopyBusy] = useState(false)
  const [rowActionBusy, setRowActionBusy] = useState('')
  const [manualOpen, setManualOpen] = useState(false)
  const [manualAccount, setManualAccount] = useState('')
  const [manualInstrument, setManualInstrument] = useState('ag2612')
  const [manualSide, setManualSide] = useState('B')
  const [manualOffset, setManualOffset] = useState('OPEN')
  const [manualPrice, setManualPrice] = useState('0')
  const [manualQty, setManualQty] = useState('1')
  const [manualTif, setManualTif] = useState('DAY')
  const [manualPreview, setManualPreview] = useState<ManualPreview | null>(null)
  const [manualConfirm, setManualConfirm] = useState(false)
  const [manualBusy, setManualBusy] = useState(false)
  const [claimBook, setClaimBook] = useState('')
  const [claimReason, setClaimReason] = useState('manual claim')
  const [busy, setBusy] = useState(false)

  const openEdit = (strategy: Strategy) => {
    navigate(`/strategy-center/new?edit=${encodeURIComponent(strategy.id)}`)
  }

  const saveEdit = async () => {
    if (!editSource) return
    setEditBusy(true)
    try {
      let config: Record<string, unknown> = {}
      try {
        config = JSON.parse(editSource.configJson || '{}')
      } catch {
        config = {}
      }
      const pair = editSource.strategyType === 'futures_pair'
      const ownedIndicators = await cloneIndicatorsForStrategy({
        strategyId: editSource.id,
        sourceIds: editIndicators,
        indicators: indicatorOptions,
        namePrefix: editName.trim() || editSource.name,
        symbol: pair ? `${editLeg1.trim()}/${editLeg2.trim()}` : editTarget.trim(),
        idSuffix: String(Date.now()),
      })
      const next = {
        ...config,
        displayName: editName.trim(),
        underlying: pair ? editLeg1.trim() : editTarget.trim(),
        ...(pair ? { leg1: editLeg1.trim(), leg2: editLeg2.trim() } : {}),
        quoting: {
          ...((config.quoting ?? {}) as Record<string, unknown>),
          maxPosition: Number(editMaxPosition) || 0,
          maxLoss: Number(editMaxLoss) || 0,
        },
        indicators: ownedIndicators,
      }
      await apiPut(`/api/v1/strategies/${encodeURIComponent(editSource.id)}`, {
        name: editName.trim() || editSource.name,
        strategyType: editSource.strategyType,
        configJson: JSON.stringify(next),
      })
      if (pair) {
        await apiPut(`/api/v1/strategies/${encodeURIComponent(editSource.id)}/pair-config`, {
          leg1: editLeg1.trim(),
          leg2: editLeg2.trim(),
          priceRatio: editPair?.price_ratio ?? 1,
          tickSize: editPair?.tick_size ?? 1,
          entrySpread: editPair?.entry_spread ?? 0.2,
          exitSpread: editPair?.exit_spread ?? 0.1,
          maxPairPosition: Number(editMaxPosition) || 1,
        })
      }
      const selected = new Set(ownedIndicators)
      const privateIndicators = indicatorOptions.filter((item) => item.strategy_id === editSource.id)
      for (const item of privateIndicators) {
        if (!selected.has(item.id)) {
          await apiPut(`/api/v1/indicators/${encodeURIComponent(item.id)}`, {
            strategyId: null,
            enabled: false,
          }).catch(() => undefined)
        }
      }
      setEditSource(null)
      setError(`策略 ${editSource.id} 已更新；绑定柜台/账户不变`)
      load()
      if (detail?.strategy.id === editSource.id) openStrategy(editSource.id)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '编辑策略失败')
    } finally {
      setEditBusy(false)
    }
  }

  const openCopy = (strategy: Strategy) => {
    navigate(`/strategy-center/new?copyFrom=${encodeURIComponent(strategy.id)}`)
  }

  const submitCopy = async () => {
    if (!copySource || !copyName.trim()) return
    setCopyBusy(true)
    try {
      const result = await apiPost<{ strategyId: string }>(
        `/api/v1/strategy-center/strategies/${encodeURIComponent(copySource.id)}/fork`,
        { name: copyName.trim() })
      setCopySource(null)
      setDetail(null)
      load()
      setError(`已复制为 ${result.strategyId}；配置已复制，持仓/订单/成交/PnL 从 0 开始，且未绑定`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '复制策略失败')
    } finally {
      setCopyBusy(false)
    }
  }

  const openManual = () => {
    const accounts = (overview?.accounts ?? [])
      .filter((item) => item.counterpartyId !== 'SIMLOCAL')
    const first = accounts.find((item) => item.counterpartyId === 'SIMVENUE')
      ?? accounts[0]
    setManualAccount(first?.id ?? '')
    setManualPrice('0')
    setManualQty('1')
    setManualSide('B')
    setManualOffset('OPEN')
    setManualOpen(true)
  }

  const manualPayload = () => {
    const account = overview?.accounts.find((item) => item.id === manualAccount)
    if (!account?.counterpartyId) throw new Error('账户缺少柜台')
    return {
      accountId: account.id,
      instrumentId: manualInstrument,
      side: manualSide,
      price: Number(manualPrice),
      qty: Number(manualQty),
      exchange: account.counterpartyId,
      offset: manualOffset,
      timeInForce: manualTif,
      orderType: 'LIMIT',
      reduceOnly: false,
    }
  }

  const previewManual = async () => {
    setManualBusy(true)
    try {
      const preview = await apiPost<ManualPreview>('/api/v1/manual/orders/preview', manualPayload())
      setManualPreview(preview)
      setManualConfirm(false)
      if (!preview.allowed) {
        setError(`预览未通过：${preview.reasons.join('；')}`)
      } else {
        setError('')
      }
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '手工单预览失败')
    } finally {
      setManualBusy(false)
    }
  }

  const submitManual = async () => {
    setManualBusy(true)
    try {
      // Never trust a stale preview: revalidate the exact payload immediately
      // before publishing. The server remains the authority for risk checks.
      const payload = manualPayload()
      const preview = await apiPost<ManualPreview>('/api/v1/manual/orders/preview', payload)
      setManualPreview(preview)
      if (!preview.allowed) {
        setError(`禁止提交：${preview.reasons.join('；')}`)
        return
      }
      if (preview.requiresConfirmation && !manualConfirm) {
        setError(`名义金额 ${money(preview.notional)} 超过阈值，请勾选二次确认后再提交`)
        return
      }
      const result = await apiPost<{ clientOrderId: number; status: string }>('/api/v1/manual/orders', {
        ...payload,
        confirm: true,
      })
      setManualOpen(false)
      setManualPreview(null)
      setManualConfirm(false)
      setError(`手工单 ${result.clientOrderId} 已提交：${result.status}`)
      load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '手工单提交失败')
    } finally {
      setManualBusy(false)
    }
  }

  useEffect(() => {
    setManualPreview(null)
    setManualConfirm(false)
  }, [manualAccount, manualInstrument, manualSide, manualOffset, manualPrice, manualQty, manualTif])

  const load = useCallback(() => {
    setLoading(true)
    setError('')
    apiGet<Overview>('/api/v1/strategy-center/overview')
      .then(setOverview)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '加载失败'))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => { load() }, [load])

  useEffect(() => {
    apiGet<InstrumentOption[]>('/api/v1/instruments')
      .then((rows) => setInstrumentOptions(rows.filter((row) => row.active !== false)))
      .catch(() => setInstrumentOptions([]))
    apiGet<IndicatorOption[]>('/api/v1/indicators')
      .then((rows) => setIndicatorOptions(rows.filter((row) => row.enabled !== false)))
      .catch(() => setIndicatorOptions([]))
  }, [])

  useEffect(() => {
    const next = new URLSearchParams()
    if (query.trim()) next.set('q', query.trim())
    if (favoriteOnly) next.set('favorite', '1')
    setSearchParams(next, { replace: true })
  }, [query, favoriteOnly, setSearchParams])

  const toggleColumn = (key: keyof VisibleColumns) => {
    setColumns((current) => {
      const next = { ...current, [key]: !current[key] }
      localStorage.setItem(columnsKey, JSON.stringify(next))
      return next
    })
  }

  const toggleFavorite = (id: string) => {
    setFavorites((current) => {
      const next = current.includes(id) ? current.filter((item) => item !== id) : [...current, id]
      localStorage.setItem(favoriteKey, JSON.stringify(next))
      return next
    })
  }

  const filteredStrategies = useMemo(() => {
    const term = query.trim().toLowerCase()
    return (overview?.strategies ?? []).filter((strategy) => {
      if (favoriteOnly && !favorites.includes(strategy.id)) return false
      if (recentOnly && !recent.includes(strategy.id)) return false
      if (!term) return true
      return [strategy.id, strategy.name, strategy.target ?? '', strategy.accountId ?? '']
        .some((value) => value.toLowerCase().includes(term))
    })
  }, [overview, query, favoriteOnly, recentOnly, favorites, recent])

  const exportStrategies = () => {
    const headers = ['id', 'name', 'target', 'account', 'counterparty', 'positionQty',
      'pnl', 'deployment', 'strategyStatus', 'version']
    const lines = [headers.join(','), ...filteredStrategies.map((strategy) => [
      strategy.id, strategy.name, strategy.target ?? '', strategy.accountId ?? '',
      strategy.counterpartyId ?? '', strategy.positionQty ?? 0, strategy.pnl ?? 0,
      strategy.deploymentState ?? strategy.deploymentStatus, strategy.strategyStatus,
      strategy.currentVersion ?? strategy.version,
    ].map((value) => `"${String(value).replaceAll('"', '""')}"`).join(','))]
    const blob = new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `strategies-${new Date().toISOString().slice(0, 10)}.csv`
    anchor.click()
    URL.revokeObjectURL(url)
  }

  const totalPnl = useMemo(
    () => (overview?.strategies ?? []).reduce((sum, item) => sum + Number(item.pnl ?? 0), 0),
    [overview],
  )

  const openStrategy = (id: string, initialTab = 0) => {
    setDetailInitialTab(initialTab)
    setRecent((current) => {
      const next = [id, ...current.filter((item) => item !== id)].slice(0, 10)
      localStorage.setItem(recentKey, JSON.stringify(next))
      return next
    })
    setDetailLoading(true)
    apiGet<StrategyDetail>(`/api/v1/strategy-center/strategies/${encodeURIComponent(id)}`)
      .then(setDetail)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '策略详情加载失败'))
      .finally(() => setDetailLoading(false))
  }

  useEffect(() => {
    const strategyId = searchParams.get('strategyId')
    if (!strategyId) {
      deepLinkOpened.current = ''
      return
    }
    if (deepLinkOpened.current === strategyId) return
    deepLinkOpened.current = strategyId
    openStrategy(strategyId, searchParams.get('tab') === 'messages' ? 8 : 0)
    setSearchParams((current) => {
      const next = new URLSearchParams(current)
      next.delete('strategyId')
      next.delete('tab')
      return next
    }, { replace: true })
  }, [searchParams, setSearchParams])

  const openAccount = (id: string) => {
    setAccountLoading(true)
    apiGet<AccountDetail>(`/api/v1/strategy-center/accounts/${encodeURIComponent(id)}`)
      .then(setAccountDetail)
      .catch((ex) => setError(ex instanceof Error ? ex.message : '账户详情加载失败'))
      .finally(() => setAccountLoading(false))
  }

  const submitClaim = async () => {
    if (!claim || !claimBook) return
    setBusy(true)
    try {
      await apiPost(`/api/v1/strategy-center/unassigned/${encodeURIComponent(claim.trade_id)}/claim`, {
        bookId: claimBook,
        reason: claimReason,
      })
      setClaim(null)
      load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '认领失败')
    } finally {
      setBusy(false)
    }
  }

  const stopStrategy = async (id: string) => {
    setBusy(true)
    try {
      await apiPost('/api/v1/emergency/stop', { scope: 'STRATEGY', strategyId: id })
      openStrategy(id)
      load()
      setError(`策略 ${id} 已执行停止/撤单/平仓`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '策略应急失败')
    } finally {
      setBusy(false)
    }
  }



  const manualBookFor = (accountId: string) => overview?.books.find(
    (book) => book.account_id === accountId && book.book_type === 'MANUAL')?.book_id ?? ''
  const visibleAccounts = (overview?.accounts ?? [])
    .filter((account) => account.counterpartyId !== 'SIMLOCAL')
  const visibleBooks = (overview?.books ?? [])
    .filter((book) => book.account_id !== 'SIMLOCAL-001')

  if (loading && !overview) return <PageSkeleton />

  return (
    <Box>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 2 }}>
        <Box>
          <Typography variant="h5">策略中心</Typography>
          <Typography variant="body2" color="text.secondary">
            策略是持仓、PnL、订单和应急的主对象；账户持仓来自柜台快照权威数据。
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small" label={`快照 ${formatDateTime(overview?.generatedAt)}`} />
          <Button size="small" variant="outlined"
            onClick={() => navigate('/strategy-center/new')}>新建策略</Button>
          <Button size="small" variant="outlined" onClick={openManual}>手工下单</Button>
          <Button size="small" startIcon={<RefreshIcon />} onClick={load}>刷新</Button>
        </Stack>
      </Stack>

      {error && <Alert severity="info" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {loading && <Typography variant="caption" color="text.secondary">刷新中…</Typography>}

      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' }, gap: 1.5, mb: 2 }}>
        <Summary label="策略" value={overview?.summary.strategyCount ?? 0} />
        <Summary label="账户" value={visibleAccounts.length} />
        <Summary label="未分配" value={`${overview?.summary.unassignedCount ?? 0} / ${overview?.summary.unassignedQty ?? 0} 手`}
          tone={(overview?.summary.unassignedCount ?? 0) > 0 ? 'warning.main' : undefined} />
        <Summary label="策略 PnL" value={money(totalPnl)} tone={pnlColor(totalPnl)} />
      </Box>

      <Card variant="outlined">
      <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap alignItems="center" sx={{ mb: 1.5 }}>
        <TextField size="small" label="搜索策略 / 标的 / 账户" value={query}
          onChange={(event) => setQuery(event.target.value)} sx={{ minWidth: 240 }} />
        <Button size="small" variant={favoriteOnly ? 'contained' : 'outlined'}
          startIcon={<StarIcon fontSize="small" />}
          onClick={() => setFavoriteOnly((value) => !value)}>收藏</Button>
        <Button size="small" variant={recentOnly ? 'contained' : 'outlined'}
          onClick={() => setRecentOnly((value) => !value)} disabled={!recent.length}>最近</Button>
        <Button size="small" variant="outlined" onClick={exportStrategies}>导出 CSV</Button>
        <Button size="small" variant="outlined" onClick={(event) => setColumnAnchor(event.currentTarget)}>
          列配置
        </Button>
        <Button size="small" variant="outlined" onClick={() => window.print()}>打印 / PDF</Button>
        <Chip size="small" label={`${filteredStrategies.length} / ${overview?.strategies.length ?? 0}`} />
      </Stack>
      <Menu open={Boolean(columnAnchor)} anchorEl={columnAnchor}
        onClose={() => setColumnAnchor(null)}>
        {([['target', '标的'], ['exchanges', '交易所'], ['version', '版本']] as const).map(([key, label]) => (
          <MenuItem key={key} onClick={() => toggleColumn(key)}>
            {columns[key] ? '✓ ' : '　'}{label}
          </MenuItem>
        ))}
      </Menu>

      <Tabs value={tab} onChange={(_, value) => setTab(value)} variant="scrollable">
          <Tab label="策略" />
          <Tab label={`账户${visibleAccounts.length ? ` (${visibleAccounts.length})` : ''}`} />
          <Tab label={`未分配${overview?.summary.unassignedCount ? ` (${overview.summary.unassignedCount})` : ''}`} />
          <Tab label="交易簿" />
        </Tabs>
        <Divider />

        {tab === 0 && (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>策略</TableCell>
                {columns.target && <TableCell>标的</TableCell>}
                <TableCell>柜台 / 账户</TableCell>
                {columns.exchanges && <TableCell>交易所</TableCell>}
                <TableCell align="right">持仓</TableCell>
                <TableCell align="right">PnL</TableCell>
                <TableCell>部署 / 策略状态</TableCell>
                {columns.version && <TableCell>版本</TableCell>}
                <TableCell align="right">操作</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {filteredStrategies.map((strategy) => (
                <TableRow hover key={strategy.id} onClick={() => openStrategy(strategy.id)}
                  sx={{ cursor: 'pointer' }}>
                  <TableCell>
                    <Stack direction="row" spacing={1} alignItems="center">
                      <Box>
                        <Typography variant="body2" fontWeight={600}>{strategy.name}</Typography>
                        <Typography variant="caption" color="text.secondary">{strategy.id}</Typography>
                      </Box>
                      <Chip size="small"
                        label={strategy.environment ?? 'SHADOW'}
                        color={(strategy.environment ?? 'SHADOW').toUpperCase() === 'LIVE' ? 'error' : 'default'} />
                      {contextWarning(strategy) && <WarningAmberIcon color="warning" fontSize="small" />}
                    </Stack>
                  </TableCell>
                  {columns.target && <TableCell>{strategy.target ?? '-'}</TableCell>}
                  <TableCell>
                    <Typography variant="body2">{strategy.counterpartyName ?? strategy.counterpartyId ?? '-'}</Typography>
                    <Typography variant="caption" color="text.secondary">
                      {strategy.accountName ?? strategy.accountId ?? '未绑定账户'}
                    </Typography>
                  </TableCell>
                  {columns.exchanges && <TableCell>
                    <Stack direction="row" spacing={0.5} flexWrap="wrap">
                      {(strategy.exchanges.length ? strategy.exchanges : ['-']).map((exchange) => (
                        <Chip key={exchange} size="small" label={exchange} variant="outlined" />
                      ))}
                    </Stack>
                  </TableCell>}
                  <TableCell align="right">{strategy.positionQty ?? 0}</TableCell>
                  <TableCell align="right">
                    <Typography variant="body2" color={pnlColor(strategyPnl[strategy.id]?.pnl ?? strategy.pnl)}>
                      {money(strategyPnl[strategy.id]?.pnl ?? strategy.pnl)}
                    </Typography>
                  </TableCell>
                  <TableCell>
                    <Stack spacing={0.5} alignItems="flex-start">
                      <Chip size="small" label={`部署 ${strategy.deploymentState ?? strategy.deploymentStatus}`}
                        title={`deployment_status=${strategy.deploymentState ?? strategy.deploymentStatus}`}
                        color={statusColor(strategy.deploymentState ?? strategy.deploymentStatus)} />
                      <Chip size="small" label={`策略 ${strategy.strategyStatus ?? strategy.status}`}
                        title={`strategy_status=${strategy.strategyStatus ?? strategy.status}`}
                        color={statusColor(strategy.strategyStatus ?? strategy.status)} />
                      {strategy.openOrders ? <Chip size="small" label={`挂单 ${strategy.openOrders}`} /> : null}
                    </Stack>
                  </TableCell>
                  {columns.version && <TableCell>{strategy.currentVersion ?? strategy.version}</TableCell>}
                  <TableCell align="right" onClick={(event) => event.stopPropagation()}>
                    <Button size="small" title="收藏"
                      onClick={() => toggleFavorite(strategy.id)}>
                      {favorites.includes(strategy.id)
                        ? <StarIcon fontSize="small" color="warning" />
                        : <StarBorderIcon fontSize="small" />}
                    </Button>
                    <Button size="small" onClick={() => openEdit(strategy)}>编辑</Button>
                    <Button size="small" onClick={() => openCopy(strategy)}>复制</Button>
                    {strategy.deploymentId ? (
                      <Button size="small" color="success"
                        disabled={rowActionBusy === strategy.id
                          || String(strategy.deploymentState ?? strategy.deploymentStatus).toUpperCase() === 'ACTIVE'}
                        onClick={async () => {
                          if (!(await confirm({
                            title: '激活策略',
                            message: `激活策略 ${strategy.id}？`,
                            confirmLabel: '激活',
                          }))) return
                          setRowActionBusy(strategy.id)
                          try {
                            await apiPost(`/api/v1/strategy-deployments/${strategy.deploymentId}/activate`, {})
                            setError(`策略 ${strategy.id} 已激活`)
                            load()
                          } catch (ex) {
                            setError(ex instanceof Error ? ex.message : '激活失败')
                          } finally {
                            setRowActionBusy('')
                          }
                        }}>激活</Button>
                    ) : null}
                    {strategy.deploymentId
                      && String(strategy.deploymentState ?? strategy.deploymentStatus).toUpperCase() === 'ACTIVE' ? (
                        <Button size="small" color="warning"
                          disabled={rowActionBusy === strategy.id}
                          onClick={async () => {
                            if (!(await confirm({
                              title: '停用策略',
                              message: `停用策略 ${strategy.id}？`,
                              confirmLabel: '停用',
                              danger: true,
                            }))) return
                            setRowActionBusy(strategy.id)
                            try {
                              await apiPost(`/api/v1/strategy-deployments/${strategy.deploymentId}/deactivate`, {})
                              setError(`策略 ${strategy.id} 已停用`)
                              load()
                            } catch (ex) {
                              setError(ex instanceof Error ? ex.message : '停用失败')
                            } finally {
                              setRowActionBusy('')
                            }
                          }}>停用</Button>
                      ) : null}
                  </TableCell>
                </TableRow>
              ))}
              {!filteredStrategies.length && (
                <TableRow><TableCell colSpan={6 + Number(columns.target) + Number(columns.exchanges) + Number(columns.version)}>
                  <Typography variant="body2" color="text.secondary" sx={{ py: 4, textAlign: 'center' }}>
                    没有可见策略。请检查账户权限或部署绑定。
                  </Typography>
                </TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}

        {tab === 1 && (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>账户</TableCell>
                <TableCell>柜台</TableCell>
                <TableCell align="right">权益</TableCell>
                <TableCell align="right">可用</TableCell>
                <TableCell align="right">保证金</TableCell>
                <TableCell align="right">持仓行</TableCell>
                <TableCell align="right">未分配</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visibleAccounts.map((account) => (
                <TableRow hover key={account.id} onClick={() => openAccount(account.id)} sx={{ cursor: 'pointer' }}>
                  <TableCell>
                    <Typography variant="body2" fontWeight={600}>{account.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{account.id}</Typography>
                  </TableCell>
                  <TableCell>{account.counterpartyName ?? account.counterpartyId ?? '-'}</TableCell>
                  <TableCell align="right">{account.equity == null ? 'N/A' : money(account.equity)}</TableCell>
                  <TableCell align="right">{account.available == null ? 'N/A' : money(account.available)}</TableCell>
                  <TableCell align="right">{account.margin == null ? 'N/A' : money(account.margin)}</TableCell>
                  <TableCell align="right">{account.positionRows ?? 0}</TableCell>
                  <TableCell align="right">
                    <Chip size="small" label={account.unassignedCount ?? 0}
                      color={(account.unassignedCount ?? 0) > 0 ? 'warning' : 'default'} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}

        {tab === 2 && (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>成交</TableCell>
                <TableCell>账户 / 柜台</TableCell>
                <TableCell>合约</TableCell>
                <TableCell>方向</TableCell>
                <TableCell align="right">数量</TableCell>
                <TableCell align="right">价格</TableCell>
                <TableCell>来源</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {(overview?.unassigned ?? []).map((item) => (
                <TableRow key={item.unassigned_id}>
                  <TableCell>
                    <Typography variant="body2">{item.trade_id}</Typography>
                    <Typography variant="caption" color="text.secondary">{item.created_at}</Typography>
                  </TableCell>
                  <TableCell>{item.account_id}<br /><Typography variant="caption">{item.counterparty_id}</Typography></TableCell>
                  <TableCell>{item.instrument_id} · {item.exchange}</TableCell>
                  <TableCell><Chip size="small" label={item.side === 'B' ? '买' : '卖'} /></TableCell>
                  <TableCell align="right">{item.qty}</TableCell>
                  <TableCell align="right">{money(item.price)}</TableCell>
                  <TableCell>{item.source}</TableCell>
                  <TableCell align="right">
                    <Button size="small" onClick={() => {
                      setClaim(item)
                      setClaimBook(manualBookFor(item.account_id))
                    }}>认领</Button>
                  </TableCell>
                </TableRow>
              ))}
              {!overview?.unassigned.length && (
                <TableRow><TableCell colSpan={8}>
                  <Typography variant="body2" color="text.secondary" sx={{ py: 4, textAlign: 'center' }}>
                    未分配为 0。账户持仓与策略/手工归属一致。
                  </Typography>
                </TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}

        {tab === 3 && (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>交易簿</TableCell>
                <TableCell>类型</TableCell>
                <TableCell>账户</TableCell>
                <TableCell>Book ID</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {visibleBooks.map((book) => (
                <TableRow key={book.book_id}>
                  <TableCell>{book.display_name}</TableCell>
                  <TableCell><Chip size="small" label={book.book_type}
                    color={book.book_type === 'MANUAL' ? 'warning' : book.book_type === 'UNASSIGNED' ? 'error' : 'success'} /></TableCell>
                  <TableCell>{book.account_name ?? book.account_id ?? '-'}</TableCell>
                  <TableCell><Typography variant="caption">{book.book_id}</Typography></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Card>

      <Drawer anchor="right" open={Boolean(detail) || detailLoading}
        onClose={() => setDetail(null)}
        PaperProps={{ sx: { width: { xs: '100%', md: 760 }, p: 0, top: 48, height: 'calc(100% - 48px)' } }}>
        <Box sx={{ p: 2.5 }}>
          {detailLoading && !detail && <PageSkeleton />}
          {detail && <StrategyDetailPanel key={detail.strategy.id} detail={detail}
            initialTab={detailInitialTab}
            onEdit={() => openEdit(detail.strategy)}
            onCopy={() => openCopy(detail.strategy)}
            onEmergency={() => stopStrategy(detail.strategy.id)}
            onRefresh={() => openStrategy(detail.strategy.id)}
            onDeleted={() => {
              setDetail(null)
              load()
            }}
            busy={busy} />}
        </Box>
      </Drawer>

      <Drawer anchor="right" open={Boolean(accountDetail) || accountLoading}
        onClose={() => setAccountDetail(null)}
        PaperProps={{ sx: { width: { xs: '100%', md: 700 }, p: 0, top: 48, height: 'calc(100% - 48px)' } }}>
        <Box sx={{ p: 2.5 }}>
          {accountLoading && !accountDetail && <PageSkeleton />}
          {accountDetail && <AccountDetailPanel detail={accountDetail} />}
        </Box>
      </Drawer>

      <Dialog open={Boolean(editSource)} onClose={() => setEditSource(null)} fullWidth maxWidth="sm">
        <DialogTitle>编辑策略</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Typography variant="caption" color="text.secondary">{editSource?.id}</Typography>
            <TextField label="策略名称" value={editName}
              onChange={(event) => setEditName(event.target.value)} />
            {editSource?.strategyType === 'futures_pair' ? (
              <Stack direction="row" spacing={1}>
                <TextField select label="第一腿合约" value={editLeg1} fullWidth
                  onChange={(event) => setEditLeg1(event.target.value)}>
                  {instrumentOptions.map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>
                      {instrument.id} · {instrument.exchange}
                    </MenuItem>
                  ))}
                </TextField>
                <TextField select label="第二腿合约" value={editLeg2} fullWidth
                  onChange={(event) => setEditLeg2(event.target.value)}>
                  {instrumentOptions.map((instrument) => (
                    <MenuItem key={instrument.id} value={instrument.id}>
                      {instrument.id} · {instrument.exchange}
                    </MenuItem>
                  ))}
                </TextField>
              </Stack>
            ) : (
              <TextField select label="标的 / 合约" value={editTarget}
                onChange={(event) => setEditTarget(event.target.value)}>
                {instrumentOptions.map((instrument) => (
                  <MenuItem key={instrument.id} value={instrument.id}>
                    {instrument.id} · {instrument.exchange}
                  </MenuItem>
                ))}
              </TextField>
            )}
            <Stack direction="row" spacing={1}>
              <TextField label="最大持仓" value={editMaxPosition}
                onChange={(event) => setEditMaxPosition(event.target.value)} fullWidth />
              <TextField label="最大亏损" value={editMaxLoss}
                onChange={(event) => setEditMaxLoss(event.target.value)} fullWidth />
            </Stack>
            <Box>
              <Typography variant="subtitle2" sx={{ mb: 1 }}>引用指标</Typography>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1 }}>
                {indicatorOptions.map((indicator) => {
                  const selected = editIndicators.includes(indicator.id)
                  return (
                    <Chip key={indicator.id} size="small" clickable
                      color={selected ? 'primary' : 'default'}
                      variant={selected ? 'filled' : 'outlined'}
                      label={`${indicator.name} · ${indicator.indicator_type}`}
                      onClick={() => setEditIndicators((current) => selected
                        ? current.filter((id) => id !== indicator.id)
                        : [...current, indicator.id])} />
                  )
                })}
              </Box>
            </Box>
            <Alert severity="info">
              标的/合约和策略名称可编辑；绑定的柜台/账户不可迁移。需要换柜台或账户请使用“复制策略”。
            </Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setEditSource(null)}>取消</Button>
          <Button variant="contained" disabled={editBusy || !editName.trim()} onClick={saveEdit}>保存</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={Boolean(copySource)} onClose={() => setCopySource(null)} fullWidth maxWidth="sm">
        <DialogTitle>复制策略</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Typography variant="body2">
              来源：{copySource?.name} · {copySource?.id} · 版本 {copySource?.currentVersion ?? copySource?.version}
            </Typography>
            <Alert severity="info">
              复制配置和版本，不复制持仓、订单、成交、PnL、运行状态；新策略未绑定，需要重新部署。
            </Alert>
            <TextField label="新策略名称" value={copyName}
              onChange={(event) => setCopyName(event.target.value)}
              helperText="新策略 ID 由系统生成；绑定柜台/账户留空，部署时再选择" />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setCopySource(null)}>取消</Button>
          <Button variant="contained" disabled={copyBusy || !copyName.trim()} onClick={submitCopy}>复制</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={manualOpen} onClose={() => setManualOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>V2 手工下单</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Alert severity="info">手工单进入 MANUAL book，不进入策略排名或策略自动收盘。</Alert>
            <TextField select label="账户" value={manualAccount}
              onChange={(event) => { setManualAccount(event.target.value); setManualPreview(null) }}>
              {(overview?.accounts ?? [])
                .filter((account) => account.counterpartyId !== 'SIMLOCAL')
                .map((account) => (
                  <MenuItem key={account.id} value={account.id}>
                    {account.name} · {account.counterpartyName ?? account.counterpartyId}
                  </MenuItem>
                ))}
            </TextField>
            <Stack direction="row" spacing={1}>
              <TextField label="合约" value={manualInstrument} onChange={(event) => setManualInstrument(event.target.value)} fullWidth />
              <TextField select label="方向" value={manualSide} onChange={(event) => setManualSide(event.target.value)} sx={{ width: 120 }}>
                <MenuItem value="B">买</MenuItem><MenuItem value="S">卖</MenuItem>
              </TextField>
              <TextField select label="开平" value={manualOffset} onChange={(event) => setManualOffset(event.target.value)} sx={{ width: 140 }}>
                <MenuItem value="OPEN">开仓</MenuItem><MenuItem value="CLOSE">平仓</MenuItem>
                <MenuItem value="CLOSE_TODAY">平今</MenuItem><MenuItem value="CLOSE_YESTERDAY">平昨</MenuItem>
              </TextField>
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField label="价格" value={manualPrice} onChange={(event) => setManualPrice(event.target.value)} fullWidth />
              <TextField label="数量" value={manualQty} onChange={(event) => setManualQty(event.target.value)} sx={{ width: 140 }} />
              <TextField select label="TIF" value={manualTif} onChange={(event) => setManualTif(event.target.value)} sx={{ width: 120 }}>
                <MenuItem value="DAY">DAY</MenuItem><MenuItem value="FAK">FAK</MenuItem>
                <MenuItem value="FOK">FOK</MenuItem><MenuItem value="IOC">IOC</MenuItem>
              </TextField>
            </Stack>
            <Typography variant="caption" color="text.secondary">
              柜台：{overview?.accounts.find((item) => item.id === manualAccount)?.counterpartyId ?? '-'}
              {' · '}订单类型：LIMIT
              {' · '}环境：SHADOW
              {' · '}交易簿：MANUAL
            </Typography>
            {manualPreview && (
              <Alert severity={!manualPreview.allowed ? 'error'
                : manualPreview.requiresConfirmation ? 'warning' : 'success'}>
                <Typography variant="body2">
                  名义 {money(manualPreview.notional)} · 保证金 {money(manualPreview.margin)}
                  {' · '}可用 {money(manualPreview.available)}
                </Typography>
                <Typography variant="caption" display="block">
                  合约 {manualPreview.instrumentType ?? '-'} · 交易所 {manualPreview.exchange ?? '-'}
                  {' · '}解析开平 {manualPreview.resolvedOffset ?? manualOffset}
                  {' · '}最小变动 {manualPreview.tickSize ?? '-'} / 手数 {manualPreview.lotSize ?? '-'}
                </Typography>
                {manualPreview.warnings.map((warning) => (
                  <Typography key={warning} variant="caption" display="block">{warning}</Typography>
                ))}
                {manualPreview.reasons.map((reason) => (
                  <Typography key={reason} variant="caption" display="block">{reason}</Typography>
                ))}
              </Alert>
            )}
            {manualPreview?.requiresConfirmation && (
              <FormControlLabel control={<Switch checked={manualConfirm}
                onChange={(event) => setManualConfirm(event.target.checked)} />}
                label="我已确认名义金额与方向，允许提交" />
            )}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setManualOpen(false)}>取消</Button>
          <Button onClick={previewManual} disabled={manualBusy || !manualAccount}>预览</Button>
          <Button variant="contained" disabled={manualBusy || !manualAccount || !manualPreview?.allowed}
            onClick={submitManual}>提交</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={Boolean(claim)} onClose={() => setClaim(null)} fullWidth maxWidth="sm">
        <DialogTitle>认领未分配成交</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Typography variant="body2">
              {claim?.trade_id} · {claim?.instrument_id} · {claim?.side} {claim?.qty} 手
            </Typography>
            <TextField select label="目标交易簿" value={claimBook}
              onChange={(event) => setClaimBook(event.target.value)}>
              {(overview?.books ?? [])
                .filter((book) => book.account_id === claim?.account_id)
                .map((book) => <MenuItem key={book.book_id} value={book.book_id}>{book.display_name} ({book.book_type})</MenuItem>)}
            </TextField>
            <TextField label="原因" value={claimReason} onChange={(event) => setClaimReason(event.target.value)} />
            <Alert severity="warning">认领只改变归属，不修改柜台账户持仓；差异仍会显示。</Alert>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setClaim(null)}>取消</Button>
          <Button variant="contained" disabled={!claimBook || busy} onClick={submitClaim}>确认认领</Button>
        </DialogActions>
      </Dialog>
    </Box>
  )
}

function Summary({ label, value, tone }: { label: string; value: string | number; tone?: string }) {
  return (
    <Card variant="outlined">
      <CardContent sx={{ py: 1.2, '&:last-child': { pb: 1.2 } }}>
        <Typography variant="caption" color="text.secondary">{label}</Typography>
        <Typography variant="h6" color={tone}>{value}</Typography>
      </CardContent>
    </Card>
  )
}

function StrategyDetailPanel({ detail, onEdit, onCopy, onEmergency, onRefresh, onDeleted, busy, initialTab = 0 }: {
  detail: StrategyDetail
  onEdit: () => void
  onCopy: () => void
  onEmergency: () => Promise<void> | void
  onRefresh: () => void
  onDeleted: () => void
  busy: boolean
  initialTab?: number
}) {
  const confirm = useConfirm()
  const [tab, setTab] = useState(initialTab)
  const appliedInitialTab = useRef(initialTab)
  useEffect(() => {
    if (initialTab === undefined || initialTab === appliedInitialTab.current) return
    appliedInitialTab.current = initialTab
    setTab(initialTab)
  }, [initialTab])
  const [versionOpen, setVersionOpen] = useState(false)
  const [newVersion, setNewVersion] = useState('v0.1.1')
  const [versionConfig, setVersionConfig] = useState('{}')
  const [versionCarry, setVersionCarry] = useState(false)
  const [versionConfirmText, setVersionConfirmText] = useState('')
  const [versionBusy, setVersionBusy] = useState(false)
  const [versionMessage, setVersionMessage] = useState('')
  const [actionMessage, setActionMessage] = useState('')
  const [actionBusy, setActionBusy] = useState(false)
  const [ackBusy, setAckBusy] = useState(false)
  const [pnlHistory, setPnlHistory] = useState<PnlHistoryRow[]>([])
  const [auditRows, setAuditRows] = useState<AuditRow[]>([])
  const [alertRows, setAlertRows] = useState<StrategyAlertRow[]>([])
  const [alertsLoaded, setAlertsLoaded] = useState(false)
  const [tabLoading, setTabLoading] = useState(false)
  const [tabError, setTabError] = useState('')
  const navigate = useNavigate()
  const strategy = detail.strategy
  const deploymentActive = ['ACTIVE'].includes(
    String(strategy.deploymentState ?? strategy.actualState ?? strategy.deploymentStatus ?? '').toUpperCase())
  const strategyRunning = ['ACTIVE', 'RUNNING', 'STARTING', 'DEPLOYING', 'UNKNOWN'].includes(
    String(strategy.actualState ?? '').toUpperCase())
    || ['ACTIVE', 'DEPLOYING'].includes(
      String(strategy.deploymentState ?? strategy.deploymentStatus ?? '').toUpperCase())
    || ['ACTIVE', 'RUNNING'].includes(String(strategy.strategyStatus ?? '').toUpperCase())
  const { strategyPnl, indicators: liveIndicators, connected, ticks } = useMarketData()
  const bumpVersion = (current?: string | null) => {
    const value = (current ?? '').trim()
    const match = value.match(/^(.*?)(\d+)$/)
    if (!match) return 'v0.1.1'
    return `${match[1]}${Number(match[2]) + 1}`
  }
  const openVersion = () => {
    const running = ['ACTIVE', 'RUNNING', 'STARTING', 'DEPLOYING', 'UNKNOWN'].includes(
      String(strategy.actualState ?? '').toUpperCase())
      || ['ACTIVE', 'DEPLOYING'].includes(
        String(strategy.deploymentState ?? strategy.deploymentStatus ?? '').toUpperCase())
    if (!running && !strategy.deploymentId) {
      onEdit()
      return
    }
    setVersionConfig(strategy.configJson ?? '{}')
    setNewVersion(bumpVersion(strategy.currentVersion ?? strategy.version))
    setVersionCarry(false)
    setVersionOpen(true)
  }
  const [danger, setDanger] = useState<null | (DangerousActionSpec & {
    run: () => Promise<void>
  })>(null)
  const [actionMenu, setActionMenu] = useState<null | HTMLElement>(null)
  const positionQty = (detail.positions ?? []).reduce((sum, row) => {
    const raw = Number((row as { qty?: number }).qty
      ?? (Number(row.long_qty) - Number(row.short_qty)))
    return sum + (Number.isFinite(raw) ? Math.abs(raw) : 0)
  }, 0)
  const actualState = String(strategy.actualState ?? '').toUpperCase()
  const stopped = actualState === 'STOPPED'
    || (!strategy.deploymentId && actualState === '')
  const deletable = stopped && positionQty === 0
  const execute = async (message: string, call: () => Promise<unknown>) => {
    setActionBusy(true)
    setActionMessage('')
    try {
      await call()
      setActionMessage(message)
      onRefresh()
    } catch (ex) {
      setActionMessage(ex instanceof Error ? ex.message : '操作失败')
    } finally {
      setActionBusy(false)
    }
  }
  const askDanger = (config: Omit<DangerousActionSpec, 'object' | 'environment' | 'account'> & {
    run: () => Promise<void>
  }) => {
    setActionMenu(null)
    setDanger({
      ...config,
      object: `${strategy.name}（${strategy.id}）`,
      environment: String(strategy.environment ?? 'SHADOW').toUpperCase(),
      account: strategy.accountName ?? strategy.accountId ?? '未绑定',
    })
  }
  const positionLine = `当前持仓 ${detail.positions.length} 个 / ${positionQty} 手`
  const versionHasPosition = positionQty > 0
  const versionJsonValid = (() => {
    try { JSON.parse(versionConfig); return true } catch { return false }
  })()
  const configDiff = (() => {
    try {
      const before = JSON.stringify(JSON.parse(strategy.configJson ?? '{}'), null, 2).split('\n')
      const after = JSON.stringify(JSON.parse(versionConfig), null, 2).split('\n')
      const beforeSet = new Set(before)
      const afterSet = new Set(after)
      return [
        ...before.filter((line) => !afterSet.has(line)).map((line) => `- ${line}`),
        ...after.filter((line) => !beforeSet.has(line)).map((line) => `+ ${line}`),
      ]
    } catch {
      return null
    }
  })()
  const versionReady = Boolean(newVersion.trim()) && versionJsonValid
    && (!versionHasPosition || versionCarry)
    && (!versionCarry || versionConfirmText.trim() === strategy.id)
  const livePnl = strategyPnl[strategy.id]
  const displayedPnl = livePnl?.pnl ?? detail.pnl.pnl
  const pnlAsOf = livePnl?.asOf ?? detail.pnl.asOf
  const warning = contextWarning(strategy)
  const refreshRef = useRef(onRefresh)
  useEffect(() => { refreshRef.current = onRefresh }, [onRefresh])
  useEffect(() => {
    // WS is the primary path. This snapshot refresh is a fallback for a
    // disconnected/slow feed and also makes stale data visible faster.
    const timer = window.setInterval(() => {
      if (!document.hidden) refreshRef.current()
    }, 10_000)
    return () => window.clearInterval(timer)
  }, [])
  const live = String(strategy.environment ?? 'SHADOW').toUpperCase() === 'LIVE'
  const liveAck = (action: () => void, label: string) => {
    if (!live) {
      action()
      return
    }
    void confirm({
      title: 'LIVE 实盘策略',
      message: `${label}\n该操作会直接影响实盘，确认继续？`,
      confirmLabel: '确认执行',
      danger: true,
    }).then((ok) => { if (ok) action() })
  }
  const indicatorTimestamp = (indicator: Indicator) => {
    const liveValue = liveIndicators[indicator.id]
    if (liveValue?.timestampMs) return liveValue.timestampMs
    if (!indicator.value_ts) return 0
    const parsed = new Date(indicator.value_ts.replace(' ', 'T')).getTime()
    return Number.isFinite(parsed) ? parsed : 0
  }
  const staleIndicators = (detail.indicators ?? []).filter((indicator) => {
    const ts = indicatorTimestamp(indicator)
    return ts > 0 && Date.now() - ts > 60_000
  })
  const staleSeconds = staleIndicators.reduce((oldest, indicator) => {
    const ts = indicatorTimestamp(indicator)
    return Math.max(oldest, ts > 0 ? Math.floor((Date.now() - ts) / 1000) : 0)
  }, 0)
  const targetInstrument = String(strategy.target ?? '').split('/')[0].trim()
  const liveScoped = (instrument?: string | null) => {
    if (!instrument) return undefined
    const base = detail.quotes?.[instrument]
    if (!base) return undefined
    return ticks[scopedTickKey(base.counterpartyId, base.exchange, instrument)] ?? base
  }
  const targetTick = liveScoped(targetInstrument)
  const leg1Tick = liveScoped(detail.pairConfig?.leg1)
  const leg2Tick = liveScoped(detail.pairConfig?.leg2)
  const quoteHint = !strategy.counterpartyId ? '未绑定柜台/账户' : '等待柜台行情'

  useEffect(() => {
    if (tab !== 3 || pnlHistory.length) return
    setTabLoading(true)
    setTabError('')
    apiGet<PnlHistoryRow[]>(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategy.id)}/pnl/history?limit=300`)
      .then(setPnlHistory)
      .catch((ex) => setTabError(ex instanceof Error ? ex.message : 'PnL 历史加载失败'))
      .finally(() => setTabLoading(false))
  }, [tab, strategy.id, pnlHistory.length])

  useEffect(() => {
    if (tab !== 7 || auditRows.length) return
    setTabLoading(true)
    setTabError('')
    apiGet<AuditRow[]>(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategy.id)}/audit?limit=100`)
      .then(setAuditRows)
      .catch((ex) => setTabError(ex instanceof Error ? ex.message : '审计日志加载失败'))
      .finally(() => setTabLoading(false))
  }, [tab, strategy.id, auditRows.length])

  useEffect(() => {
    if (tab !== 8 || alertsLoaded) return
    setTabLoading(true)
    setTabError('')
    apiGet<StrategyAlertRow[]>('/api/v1/strategy/alerts?status=ALL&today=false&limit=200')
      .then((rows) => {
        setAlertRows(rows.filter((row) => row.strategy_id === strategy.id))
        setAlertsLoaded(true)
      })
      .catch((ex) => setTabError(ex instanceof Error ? ex.message : '策略消息加载失败'))
      .finally(() => setTabLoading(false))
  }, [tab, strategy.id, alertsLoaded])

  return (
    <Stack spacing={2}>
      <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
        <Box>
          <Typography variant="h6">{strategy.name}</Typography>
          <Typography variant="caption" color="text.secondary">
            {strategy.id} · {strategy.strategyType} · 标的 {strategy.target ?? '-'}
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} flexWrap="wrap" justifyContent="flex-end">
          <Button size="small" onClick={onRefresh} disabled={busy}>刷新</Button>
          <Button size="small" onClick={() => navigate(`/orders?strategyId=${encodeURIComponent(strategy.id)}`)}>
            订单 / 成交
          </Button>
          <Button size="small" variant="contained" onClick={() => liveAck(openVersion, '编辑策略')}
            disabled={busy}>编辑策略</Button>
          <Button size="small" variant="outlined" disabled={busy || actionBusy}
            onClick={(event) => setActionMenu(event.currentTarget)}>更多</Button>
          <Menu anchorEl={actionMenu} open={Boolean(actionMenu)} onClose={() => setActionMenu(null)}>
            <MenuItem disabled={!strategy.deploymentId || deploymentActive}
              onClick={() => askDanger({
                title: '激活策略', action: '激活（desired → ACTIVE）', confirmLabel: '激活',
                impact: ['策略开始评估信号并按配置发单', '不修改版本、账户或持仓'],
                run: async () => execute('策略已激活', () => apiPost(
                  `/api/v1/strategy-deployments/${strategy.deploymentId}/activate`, {})),
              })}>激活策略</MenuItem>
            <MenuItem disabled={!strategy.deploymentId || (!deploymentActive && !strategyRunning)}
              onClick={() => askDanger({
                title: '停用策略', action: '停用（ACTIVE → INACTIVE）', confirmLabel: '停用',
                impact: ['停止评估新信号，不再产生新的委托', '已有挂单/持仓不会自动处理', positionLine],
                run: async () => execute('策略已停用', () => apiPost(
                  `/api/v1/strategy-deployments/${strategy.deploymentId}/deactivate`, {})),
              })}>停用策略</MenuItem>
            <MenuItem disabled={!strategy.deploymentId || (!deploymentActive && !strategyRunning)}
              onClick={() => askDanger({
                title: '停止策略', action: '停止（actualState → STOPPED）', confirmLabel: '停止',
                impact: ['运行进程退出，之后才能删除策略', '不会自动撤单或平仓', positionLine],
                run: async () => execute('策略已停止（STOPPED）', () => apiPost(
                  `/api/v1/strategy-deployments/${strategy.deploymentId}/stop`, {})),
              })}>停止策略</MenuItem>
            <MenuItem onClick={() => {
              setActionMenu(null)
              liveAck(() => { setVersionConfig(strategy.configJson ?? '{}'); setVersionOpen(true) }, '更新版本')
            }}>更新版本</MenuItem>
            <MenuItem onClick={() => { setActionMenu(null); onCopy() }}>复制策略</MenuItem>
            <Divider />
            <MenuItem onClick={() => askDanger({
              title: '停止并平仓', action: '应急停止：撤单 + 停止 + 平仓', confirmLabel: '停止并平仓',
              impact: ['撤销该策略全部挂单', '向柜台发送平仓委托并停止策略', positionLine,
                '平仓成交价由市场决定，可能产生滑点'],
              run: async () => onEmergency(),
            })}>停止并平仓</MenuItem>
            <MenuItem disabled={!deletable} onClick={() => askDanger({
              title: '删除策略', action: '删除策略定义与部署', confirmLabel: '删除策略',
              requireText: strategy.id,
              impact: ['仅 STOPPED 且无持仓、无订单/成交历史时允许', positionLine,
                '删除后不可恢复；审计与成交历史保留'],
              run: async () => {
                setActionBusy(true)
                setActionMessage('')
                try {
                  await apiDelete(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategy.id)}`)
                  setActionMessage('策略已删除')
                  onDeleted()
                } catch (ex) {
                  setActionMessage(ex instanceof Error ? ex.message : '删除失败')
                } finally {
                  setActionBusy(false)
                }
              },
            })}>删除策略</MenuItem>
          </Menu>
        </Stack>
      </Stack>
      <Stack direction="row" spacing={1} flexWrap="wrap">
        <Chip size="small" label={strategy.environment ?? 'SHADOW'} color={live ? 'error' : 'default'} />
        <Chip size="small" label={`策略 ${strategy.strategyStatus ?? strategy.status}`}
          color={statusColor(strategy.strategyStatus ?? strategy.status)} />
        <Chip size="small" label={`部署 ${strategy.deploymentState ?? strategy.deploymentStatus}`}
          color={statusColor(strategy.deploymentState ?? strategy.deploymentStatus)} />
        <Chip size="small" label={`版本 ${strategy.currentVersion ?? strategy.version}`} />
        <Chip size="small" label={`代 ${strategy.generation ?? '-'}`} />
        {strategy.parentStrategyId && <Chip size="small" label={`Fork: ${strategy.parentStrategyId}`} color="info" />}
      </Stack>

      {actionMessage && <Alert severity={actionMessage.includes('失败') ? 'error' : 'success'}
        onClose={() => setActionMessage('')}>{actionMessage}</Alert>}

      {live && <Alert severity="error">
        LIVE 实盘策略：编辑、版本更新、停止平仓均需二次确认；订单/成交环境以柜台回报为准。
      </Alert>}

      {warning && <Alert severity="warning">
        最新部署目标与绑定柜台/账户不一致。已部署策略不可迁移，请使用“复制策略”。
      </Alert>}

      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: 'repeat(3, 1fr)' }, gap: 1.5 }}>
        <Card variant="outlined"><CardContent>
          <Typography variant="caption" color="text.secondary">标的 / 合约</Typography>
          <Typography variant="h6" sx={{ mt: 0.5 }}>{strategy.target || '未配置'}</Typography>
          {strategy.strategyType === 'futures_pair' ? (
            <Stack spacing={0.3} sx={{ mt: 0.5 }}>
              <Typography variant="body2">
                第一腿：{detail.pairConfig?.leg1 ?? '-'} · {leg1Tick ? price(leg1Tick.lastPrice) : quoteHint}
              </Typography>
              <Typography variant="body2">
                第二腿：{detail.pairConfig?.leg2 ?? '-'} · {leg2Tick ? price(leg2Tick.lastPrice) : quoteHint}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                价差比例 {detail.pairConfig?.price_ratio ?? '-'} · 最小变动 {detail.pairConfig?.tick_size ?? '-'}
              </Typography>
            </Stack>
          ) : (
            <>
              <Stack direction="row" spacing={1} alignItems="baseline" sx={{ mt: 0.3 }}>
                <Typography variant="h6">{targetTick ? price(targetTick.lastPrice) : '—'}</Typography>
                {targetTick && (
                  <Typography variant="caption" color={targetTick.changePct >= 0 ? 'success.main' : 'error.main'}>
                    {targetTick.changePct >= 0 ? '+' : ''}{targetTick.changePct.toFixed(2)}%
                  </Typography>
                )}
              </Stack>
              <Typography variant="caption" color="text.secondary" display="block">
                {targetTick
                  ? `买一 ${price(targetTick.bidPrice)} / 卖一 ${price(targetTick.askPrice)} · ${targetTick.counterpartyId} · ${new Date(targetTick.timestampMs).toLocaleTimeString('zh-CN')}`
                  : quoteHint}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {strategy.strategyType === 'option_quoting' ? '期权做市' : strategy.strategyType}
              </Typography>
            </>
          )}
        </CardContent></Card>
        <Card variant="outlined"><CardContent>
          <Typography variant="caption" color="text.secondary">柜台 / 账户</Typography>
          <Stack spacing={0.4} sx={{ mt: 0.8 }}>
            <Typography variant="body2">柜台：{strategy.counterpartyName ?? strategy.counterpartyId ?? '未绑定'}</Typography>
            <Typography variant="body2">账户：{strategy.accountName ?? strategy.accountId ?? '未绑定'}</Typography>
            <Typography variant="caption" color="text.secondary">
              绑定后不可迁移；更换柜台/账户请复制策略
            </Typography>
          </Stack>
        </CardContent></Card>
        <Card variant="outlined"><CardContent>
          <Typography variant="caption" color="text.secondary">策略 PnL（运行体上报，非账户口径）</Typography>
          <Typography variant="h5" color={pnlColor(displayedPnl)}>{money(displayedPnl)}</Typography>
          <Typography variant="caption" color="text.secondary">
            现金流 {money(livePnl?.cashFlow ?? detail.pnl.cashFlow)} · 费用 {money(livePnl?.fees ?? detail.pnl.fees)}
          </Typography>
          <Typography variant="caption" color="text.secondary" display="block">
            {livePnl?.source === 'AGENT' ? 'Agent 实时' : livePnl ? '控制面估算' : '快照'}
            {' · '}{pnlAsOf ? new Date(pnlAsOf).toLocaleTimeString('zh-CN') : '-'}
          </Typography>
        </CardContent></Card>
      </Box>

      <Card variant="outlined"><CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="subtitle2">策略指标</Typography>
          <Stack direction="row" spacing={1} alignItems="center">
            <Chip size="small" label={connected ? 'WS 已连接' : 'WS 未连接'}
              color={connected ? 'success' : 'default'} />
            <Chip size="small" label={`${detail.indicators?.length ?? 0} 个`} />
          </Stack>
        </Stack>
        {staleIndicators.length > 0 && (
          <Alert severity="warning" sx={{ mb: 1 }}>
            有 {staleIndicators.length} 个指标超过 60 秒没有更新
            {staleSeconds > 0 ? `（最久 ${staleSeconds} 秒）` : ''}，行情源可能中断。
            WS 连接正常时请检查 CTP MD 行情推送。
          </Alert>
        )}
        {detail.indicators?.length ? (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>指标</TableCell>
                <TableCell>合约</TableCell>
                <TableCell align="right">最新值</TableCell>
                <TableCell>状态</TableCell>
                <TableCell>更新时间</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {detail.indicators.map((indicator) => {
                const live = liveIndicators[indicator.id]
                const value = live?.value ?? indicator.value
                const status = live?.status ?? indicator.status
                const valueTs = live
                  ? (live.timestampMs > 0 ? new Date(live.timestampMs).toLocaleString('zh-CN') : '-')
                  : indicator.value_ts
                return (
                  <TableRow key={indicator.id}>
                    <TableCell>
                      <Typography variant="body2">{indicator.name}</Typography>
                      <Typography variant="caption" color="text.secondary">{indicator.indicator_type}</Typography>
                    </TableCell>
                    <TableCell>{indicator.symbol ?? '-'}</TableCell>
                    <TableCell align="right">
                      {value == null ? '未采集' : `${value}${indicator.unit ?? ''}`}
                    </TableCell>
                    <TableCell>
                      <Chip size="small" label={status ?? 'NO_DATA'}
                        color={statusColor(status)} />
                    </TableCell>
                    <TableCell>{valueTs ?? '-'}</TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        ) : (
          <Alert severity="warning">该策略还没有指标。请编辑策略或到指标中心创建。</Alert>
        )}
      </CardContent></Card>

      {detail.accountContext && (
        <Card variant="outlined"><CardContent>
          <Stack direction="row" justifyContent="space-between">
            <Typography variant="caption" color="text.secondary">账户上下文（柜台权威快照）</Typography>
            <Typography variant="caption">{detail.accountContext.counterpartyName ?? detail.accountContext.counterpartyId}</Typography>
          </Stack>
          <Stack direction="row" spacing={3} sx={{ mt: 0.5 }} flexWrap="wrap">
            <Typography variant="body2">权益 {money(detail.accountContext.equity)}</Typography>
            <Typography variant="body2">可用 {money(detail.accountContext.available)}</Typography>
            <Typography variant="body2">保证金 {money(detail.accountContext.margin)}</Typography>
            <Typography variant="body2">共享策略 {detail.accountStrategies?.length ?? 0}</Typography>
          </Stack>
          {detail.accountPnl && (
            <Stack direction="row" spacing={3} sx={{ mt: 0.8 }} flexWrap="wrap">
              <Typography variant="caption" color="text.secondary">
                账户权威 PnL {money(detail.accountPnl.unrealized)} · 已实现 {money(detail.accountPnl.realized)}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                入金 {money(detail.accountPnl.deposit)} · 出金 {money(detail.accountPnl.withdraw)}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {detail.accountPnl.source ?? '-'} · {detail.accountPnl.as_of ? new Date(detail.accountPnl.as_of).toLocaleString('zh-CN') : '无快照'}
              </Typography>
            </Stack>
          )}
        </CardContent></Card>
      )}

      <DangerousActionDialog spec={danger}
        onClose={() => setDanger(null)}
        onConfirm={async () => {
          if (!danger) return
          const run = danger.run
          await run()
          setDanger(null)
        }} />

      <Dialog open={versionOpen} onClose={() => setVersionOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>更新版本</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            {versionMessage && <Alert severity="info">{versionMessage}</Alert>}
            <TextField label="版本" value={newVersion}
              onChange={(event) => setNewVersion(event.target.value)} />
            <TextField label="配置 JSON" value={versionConfig} multiline minRows={5}
              error={!versionJsonValid}
              helperText={versionJsonValid ? '保存前会展示与当前版本的差异' : '配置不是合法 JSON，不能保存'}
              onChange={(event) => setVersionConfig(event.target.value)} />
            <Box>
              <Typography variant="subtitle2" gutterBottom>与当前版本对比</Typography>
              {configDiff === null ? (
                <Typography variant="caption" color="error">无法解析配置</Typography>
              ) : configDiff.length === 0 ? (
                <Typography variant="caption" color="text.secondary">配置无变化</Typography>
              ) : (
                <Box component="pre" sx={{
                  m: 0, p: 1, maxHeight: 180, overflow: 'auto', fontSize: 12,
                  bgcolor: 'action.hover', borderRadius: 1,
                }}>
                  {configDiff.slice(0, 80).join('\n')}
                </Box>
              )}
            </Box>
            <FormControlLabel control={<Switch checked={versionCarry}
              onChange={(event) => setVersionCarry(event.target.checked)} />}
              label="带仓升级（carry）：保留持仓，需输入策略 ID 确认" />
            {versionHasPosition && !versionCarry && (
              <Alert severity="warning">
                该策略当前有持仓。直接发布会阻断，不会自动平仓；请先手动平仓，
                或勾选带仓升级并输入策略 ID。
              </Alert>
            )}
            {versionCarry && (
              <>
                <Alert severity="warning">
                  带仓升级只允许同一柜台/账户，且不会自动撤销旧版本挂单。
                </Alert>
                <TextField size="small" label={`输入 ${strategy.id} 确认带仓升级`}
                  value={versionConfirmText}
                  onChange={(event) => setVersionConfirmText(event.target.value)}
                  error={versionConfirmText.length > 0
                    && versionConfirmText.trim() !== strategy.id} />
              </>
            )}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setVersionOpen(false)}>取消</Button>
          <Button variant="contained" disabled={versionBusy || !versionReady} onClick={async () => {
            setVersionBusy(true); setVersionMessage('')
            try {
              await apiPut(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategy.id)}/versions`, {
                version: newVersion, config: versionConfig,
                changeNote: versionCarry ? 'carry upgrade' : 'version deploy',
              })
              if (!strategy.orsId) throw new Error('策略尚未绑定账户与柜台')
              await apiPost('/api/v1/strategy-deployments', {
                strategyId: strategy.id, version: newVersion, mode: 'SHADOW',
                orsId: strategy.orsId, carry: versionCarry,
              })
              setVersionMessage(`版本 ${newVersion} 已创建并提交部署（INACTIVE）`)
              setVersionOpen(false)
              onRefresh()
            } catch (ex) {
              setVersionMessage(ex instanceof Error ? ex.message : '版本部署失败')
            } finally {
              setVersionBusy(false)
            }
          }}>保存并部署</Button>
        </DialogActions>
      </Dialog>

      <Tabs value={tab} onChange={(_, value) => setTab(value)} variant="scrollable">
        <Tab label={`持仓 (${detail.positions.length})`} />
        <Tab label={`订单 (${detail.orderCount})`} />
        <Tab label={`成交 (${detail.tradeCount})`} />
        <Tab label="PnL" />
        <Tab label="风险" />
        <Tab label={`对账${detail.reconciliation?.passed === false ? ' !' : ''}`} />
        <Tab label="版本 / 部署" />
        <Tab label="日志" />
        <Tab label={`消息${alertRows.length ? ` (${alertRows.length})` : ''}`} />
      </Tabs>

      {tabError && <Alert severity="error" onClose={() => setTabError('')}>{tabError}</Alert>}

      {tab === 0 && <PositionsTable positions={detail.positions} />}
      {tab === 1 && <OrdersTable orders={detail.orders} />}
      {tab === 2 && <TradesTable trades={detail.trades} />}
      {tab === 3 && <PnlPanel detail={detail} livePnl={livePnl} history={pnlHistory}
        loading={tabLoading} />}
      {tab === 4 && <RiskPanel detail={detail} livePnl={livePnl} />}
      {tab === 5 && <ReconciliationPanel row={detail.reconciliation} />}
      {tab === 6 && (
        <Stack spacing={2}>
          <Box>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>版本</Typography>
            <Table size="small">
              <TableHead><TableRow><TableCell>版本</TableCell><TableCell>父版本</TableCell><TableCell>说明</TableCell><TableCell>创建</TableCell></TableRow></TableHead>
              <TableBody>
                {detail.versions.map((version) => (
                  <TableRow key={String(version.version)}>
                    <TableCell>{String(version.version)}</TableCell>
                    <TableCell>{String(version.parent_version ?? '-')}</TableCell>
                    <TableCell>{String(version.change_note ?? '')}</TableCell>
                    <TableCell>{String(version.created_at ?? '')}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
          <Box>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>部署</Typography>
            <Table size="small">
              <TableHead><TableRow><TableCell>ID</TableCell><TableCell>版本</TableCell><TableCell>账户</TableCell><TableCell>状态</TableCell><TableCell>错误</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {detail.deployments.map((deployment) => (
                  <TableRow key={String(deployment.deployment_id)}>
                    <TableCell>{String(deployment.deployment_id)}</TableCell>
                    <TableCell>{String(deployment.strategy_version ?? '-')}</TableCell>
                    <TableCell>{String(deployment.account_id)}</TableCell>
                    <TableCell><Chip size="small" label={String(deployment.actual_state ?? deployment.status)}
                      color={statusColor(String(deployment.actual_state ?? deployment.status))} /></TableCell>
                    <TableCell>{String(deployment.error ?? '')}</TableCell>
                    <TableCell align="right">
                      <Button size="small" onClick={async () => {
                        if (!(await confirm({
                          title: '回滚部署',
                          message: `回滚部署 ${deployment.deployment_id}？`,
                          confirmLabel: '回滚',
                          danger: true,
                        }))) return
                        try {
                          await apiPost(`/api/v1/strategy-deployments/${deployment.deployment_id}/rollback`, {})
                          onRefresh()
                        } catch (ex) {
                          setActionMessage(ex instanceof Error ? ex.message : '回滚失败')
                        }
                      }}>回滚</Button>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        </Stack>
      )}
      {tab === 7 && <AuditPanel rows={auditRows} loading={tabLoading} />}
      {tab === 8 && (
        <Stack direction="row" spacing={1} sx={{ mb: 1 }} flexWrap="wrap">
          <Button size="small" variant="contained"
            disabled={ackBusy || !alertRows.some((row) => row.status === 'NEW')}
            onClick={async () => {
              setAckBusy(true)
              setActionMessage('')
              try {
                await Promise.all(alertRows.filter((row) => row.status === 'NEW')
                  .map((row) => apiPost(`/api/v1/strategy/alerts/${row.alert_id}/ack`, {})))
                setActionMessage('已确认全部消息')
                setAlertsLoaded(false)
              } catch (ex) {
                setActionMessage(ex instanceof Error ? ex.message : '确认失败')
              } finally { setAckBusy(false) }
            }}>全部确认</Button>
          <Button size="small" variant="outlined" color="success"
            disabled={ackBusy || actionBusy || deploymentActive || !strategy.deploymentId}
            onClick={async () => {
              if (!strategy.deploymentId) return
              setActionBusy(true); setActionMessage('')
              try {
                await apiPost(`/api/v1/strategy-deployments/${strategy.deploymentId}/activate`, {})
                setActionMessage('策略已激活')
                onRefresh()
              } catch (ex) {
                setActionMessage(ex instanceof Error ? ex.message : '激活失败')
              } finally { setActionBusy(false) }
            }}>激活策略</Button>
          {actionMessage && <Alert severity="info" sx={{ py: 0 }}>{actionMessage}</Alert>}
        </Stack>
      )}
      {tab === 8 && (
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>时间</TableCell>
              <TableCell>合约</TableCell>
              <TableCell>方向</TableCell>
              <TableCell align="right">价格</TableCell>
              <TableCell align="right">数量</TableCell>
              <TableCell>原因</TableCell>
              <TableCell>状态</TableCell>
              <TableCell>确认</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {alertRows.map((alert) => (
              <TableRow key={alert.alert_id}>
                <TableCell>{String(alert.created_at ?? '').replace('T', ' ').slice(0, 19)}</TableCell>
                <TableCell>{alert.instrument_id}</TableCell>
                <TableCell>{alert.side}</TableCell>
                <TableCell align="right">{Number(alert.price ?? 0).toFixed(2)}</TableCell>
                <TableCell align="right">{alert.qty}</TableCell>
                <TableCell>{alert.reason}</TableCell>
                <TableCell><Chip size="small" color={alert.status === 'NEW' ? 'warning' : 'success'}
                  label={alert.status} /></TableCell>
                <TableCell>
                {alert.status === 'NEW' ? (
                  <Button size="small" disabled={ackBusy}
                    onClick={async () => {
                      setAckBusy(true)
                      setActionMessage('')
                      try {
                        await apiPost(`/api/v1/strategy/alerts/${alert.alert_id}/ack`, {})
                        setActionMessage('消息已确认')
                        setAlertsLoaded(false)
                      } catch (ex) {
                        setActionMessage(ex instanceof Error ? ex.message : '确认失败')
                      } finally { setAckBusy(false) }
                    }}>确认</Button>
                ) : (alert.acked_by || '—')}
              </TableCell>
              </TableRow>
            ))}
            {!alertRows.length && (
              <TableRow><TableCell colSpan={8} align="center">
                {tabLoading ? '加载中…' : '该策略暂无消息'}
              </TableCell></TableRow>
            )}
          </TableBody>
        </Table>
      )}
    </Stack>
  )
}

function PnlPanel({ detail, livePnl, history, loading }: {
  detail: StrategyDetail
  livePnl?: StrategyPnl
  history: PnlHistoryRow[]
  loading: boolean
}) {
  const pnl = livePnl ?? detail.pnl
  const realized = Number(livePnl?.realized ?? detail.pnl.realized ?? 0)
  const unrealized = Number(livePnl?.unrealized ?? detail.pnl.unrealized ?? 0)
  return (
    <Stack spacing={2}>
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: 'repeat(4, 1fr)' }, gap: 1.5 }}>
        <Summary label="总 PnL" value={money(pnl.pnl)} tone={pnlColor(pnl.pnl)} />
        <Summary label="已实现" value={money(realized)} tone={pnlColor(realized)} />
        <Summary label="浮动盈亏" value={money(unrealized)} tone={pnlColor(unrealized)} />
        <Summary label="费用" value={money(pnl.fees)} />
      </Box>
      <Stack direction="row" spacing={2} flexWrap="wrap">
        <Typography variant="caption" color="text.secondary">
          来源 {pnl.source ?? '-'} · 估值 {livePnl?.markSource ?? detail.pnl.markSource ?? '-'} · 时间 {pnl.asOf ? new Date(pnl.asOf).toLocaleString('zh-CN') : '-'}
        </Typography>
        <Typography variant="caption" color={livePnl?.stale ? 'error.main' : 'text.secondary'}>
          {livePnl?.stale ? '数据已过期' : '实时'}
        </Typography>
      </Stack>
      <Card variant="outlined"><CardContent>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>PnL 曲线（Agent 快照）</Typography>
        {loading ? <PageSkeleton /> : <PnlSparkline rows={history} />}
      </CardContent></Card>
      <Table size="small">
        <TableHead><TableRow>
          <TableCell>时间</TableCell><TableCell align="right">PnL</TableCell>
          <TableCell align="right">现金流</TableCell><TableCell align="right">市值</TableCell>
          <TableCell align="right">费用</TableCell><TableCell>来源</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {history.slice(-20).reverse().map((row) => (
            <TableRow key={row.as_of}>
              <TableCell>{new Date(row.as_of).toLocaleString('zh-CN')}</TableCell>
              <TableCell align="right" sx={{ color: pnlColor(row.pnl) }}>{money(row.pnl)}</TableCell>
              <TableCell align="right">{money(row.cash_flow)}</TableCell>
              <TableCell align="right">{money(row.market_value)}</TableCell>
              <TableCell align="right">{money(row.fees)}</TableCell>
              <TableCell>{row.source}</TableCell>
            </TableRow>
          ))}
          {!history.length && <TableRow><TableCell colSpan={6}>暂无 PnL 快照；Agent 发布后开始采集。</TableCell></TableRow>}
        </TableBody>
      </Table>
    </Stack>
  )
}

function PnlSparkline({ rows }: { rows: PnlHistoryRow[] }) {
  const values = rows.map((row) => Number(row.pnl)).filter(Number.isFinite)
  if (values.length < 2) {
    return <Alert severity="info">快照不足 2 条，暂不能绘制曲线。</Alert>
  }
  const min = Math.min(...values)
  const max = Math.max(...values)
  const span = max - min || 1
  const points = values.map((value, index) =>
    `${(index / (values.length - 1)) * 100},${100 - ((value - min) / span) * 100}`).join(' ')
  return (
    <Box>
      <svg viewBox="0 0 100 100" preserveAspectRatio="none" style={{ width: '100%', height: 180 }}>
        <polyline fill="none" stroke={values[values.length - 1] >= values[0] ? '#2e7d32' : '#c62828'}
          strokeWidth="1.5" vectorEffect="non-scaling-stroke" points={points} />
      </svg>
      <Stack direction="row" justifyContent="space-between">
        <Typography variant="caption" color="text.secondary">最低 {money(min)}</Typography>
        <Typography variant="caption" color="text.secondary">最高 {money(max)}</Typography>
        <Typography variant="caption" color="text.secondary">最新 {money(values[values.length - 1])}</Typography>
      </Stack>
    </Box>
  )
}

function RiskPanel({ detail, livePnl }: { detail: StrategyDetail; livePnl?: StrategyPnl }) {
  const rows = detail.positions.map((position) => {
    const net = Number(position.long_qty ?? 0) - Number(position.short_qty ?? 0)
    const multiplier = Number(position.multiplier ?? 1)
    const notional = Math.abs(net) * Number(position.avg_price ?? 0) * multiplier
    return { position, net, notional }
  })
  const gross = rows.reduce((sum, row) => sum + row.notional, 0)
  const netQty = rows.reduce((sum, row) => sum + row.net, 0)
  const equity = Number(detail.accountContext?.equity ?? 0)
  const margin = Number(detail.accountContext?.margin ?? 0)
  const top = rows.reduce((max, row) => Math.max(max, row.notional), 0)
  return (
    <Stack spacing={2}>
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: 'repeat(4, 1fr)' }, gap: 1.5 }}>
        <Summary label="账户权益" value={money(equity)} />
        <Summary label="保证金" value={money(margin)} />
        <Summary label="保证金占用" value={equity > 0 ? `${(margin / equity * 100).toFixed(1)}%` : 'N/A'} />
        <Summary label="策略净数量" value={String(netQty)} />
        <Summary label="名义敞口（均价）" value={money(gross)} />
        <Summary label="最大单合约敞口" value={money(top)} />
        <Summary label="策略 PnL" value={money(livePnl?.pnl ?? detail.pnl.pnl)}
          tone={pnlColor(livePnl?.pnl ?? detail.pnl.pnl)} />
        <Summary label="数据龄" value={livePnl?.asOf ? new Date(livePnl.asOf).toLocaleTimeString('zh-CN') : '无实时快照'} />
      </Box>
      <Table size="small">
        <TableHead><TableRow>
          <TableCell>合约</TableCell><TableCell align="right">净数量</TableCell>
          <TableCell align="right">均价</TableCell><TableCell align="right">名义敞口</TableCell>
          <TableCell>来源</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {rows.map(({ position, net, notional }) => (
            <TableRow key={`${position.exchange}-${position.instrument_id}-${position.position_epoch}`}>
              <TableCell>{position.instrument_id}</TableCell>
              <TableCell align="right">{net}</TableCell>
              <TableCell align="right">{money(position.avg_price)}</TableCell>
              <TableCell align="right">{money(notional)}</TableCell>
              <TableCell>{position.source ?? '-'}</TableCell>
            </TableRow>
          ))}
          {!rows.length && <TableRow><TableCell colSpan={5}>无持仓，风险敞口为 0。</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Alert severity="info">
        风险页只展示 Agent/账户快照与策略持仓，不在控制面重新计算 Greeks 或保证金。
      </Alert>
    </Stack>
  )
}

function ReconciliationPanel({ row }: { row?: Record<string, unknown> }) {
  if (!row) {
    return <Alert severity="info">该策略尚无对账记录。</Alert>
  }
  let issues: ReconIssue[] = []
  try {
    issues = JSON.parse(String(row.issues_json ?? '[]')) as ReconIssue[]
  } catch {
    issues = []
  }
  const passed = row.passed === true
  return (
    <Stack spacing={2}>
      <Stack direction="row" spacing={1} flexWrap="wrap">
        <Chip size="small" label={passed ? '对账通过' : '对账失败'} color={passed ? 'success' : 'error'} />
        <Chip size="small" label={`问题 ${row.issue_count ?? issues.length}`} />
        <Chip size="small" label={`连续失败 ${row.consecutive_failures ?? 0}`} />
        <Typography variant="caption" color="text.secondary" sx={{ alignSelf: 'center' }}>
          最近成功 {row.last_success_at ? new Date(String(row.last_success_at)).toLocaleString('zh-CN') : '-'}
          {' · '}更新 {row.updated_at ? new Date(String(row.updated_at)).toLocaleString('zh-CN') : '-'}
        </Typography>
      </Stack>
      <Table size="small">
        <TableHead><TableRow>
          <TableCell>类型</TableCell><TableCell>合约</TableCell>
          <TableCell>级别</TableCell><TableCell>详情</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {issues.map((issue, index) => (
            <TableRow key={`${issue.type}-${issue.instrumentId}-${index}`}>
              <TableCell>{issue.type ?? '-'}</TableCell>
              <TableCell>{issue.instrumentId ?? '-'}</TableCell>
              <TableCell><Chip size="small" label={issue.severity ?? 'P1'} color="error" /></TableCell>
              <TableCell>{issue.detail ?? '-'}</TableCell>
            </TableRow>
          ))}
          {!issues.length && <TableRow><TableCell colSpan={4}>无差异。</TableCell></TableRow>}
        </TableBody>
      </Table>
    </Stack>
  )
}

function AuditPanel({ rows, loading }: { rows: AuditRow[]; loading: boolean }) {
  if (loading) return <PageSkeleton />
  return (
    <Table size="small">
      <TableHead><TableRow>
        <TableCell>时间</TableCell><TableCell>操作者</TableCell><TableCell>动作</TableCell>
        <TableCell>目标</TableCell><TableCell>详情</TableCell>
      </TableRow></TableHead>
      <TableBody>
        {rows.map((row, index) => (
          <TableRow key={`${row.created_at}-${index}`}>
            <TableCell>{row.created_at}</TableCell>
            <TableCell>{row.actor}</TableCell>
            <TableCell>{row.action}</TableCell>
            <TableCell>{row.target ?? '-'}</TableCell>
            <TableCell><Typography variant="caption" sx={{ wordBreak: 'break-all' }}>{row.payload_json ?? ''}</Typography></TableCell>
          </TableRow>
        ))}
        {!rows.length && <TableRow><TableCell colSpan={5}>该策略暂无审计记录。</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function PositionsTable({ positions }: { positions: Position[] }) {
  return (
    <Table size="small">
      <TableHead><TableRow>
        <TableCell>合约</TableCell><TableCell>交易所</TableCell><TableCell align="right">多</TableCell>
        <TableCell align="right">空</TableCell><TableCell align="right">均价</TableCell>
        <TableCell>epoch</TableCell><TableCell>来源 / 时间</TableCell>
      </TableRow></TableHead>
      <TableBody>
        {positions.map((position) => (
          <TableRow key={`${position.exchange}-${position.instrument_id}-${position.position_epoch}`}>
            <TableCell>{position.instrument_id}</TableCell>
            <TableCell>{position.exchange}</TableCell>
            <TableCell align="right">{position.long_qty ?? 0}<Typography variant="caption" display="block">今 {position.today_long ?? 0}</Typography></TableCell>
            <TableCell align="right">{position.short_qty ?? 0}<Typography variant="caption" display="block">今 {position.today_short ?? 0}</Typography></TableCell>
            <TableCell align="right">{money(position.avg_price)}</TableCell>
            <TableCell>{position.position_epoch ?? 0}</TableCell>
            <TableCell><Typography variant="caption">{position.source} · {position.as_of}</Typography></TableCell>
          </TableRow>
        ))}
        {!positions.length && <TableRow><TableCell colSpan={7}>无策略持仓</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function OrdersTable({ orders }: { orders: Order[] }) {
  return (
    <Table size="small">
      <TableHead><TableRow>
        <TableCell>订单</TableCell><TableCell>合约</TableCell><TableCell>方向</TableCell>
        <TableCell align="right">价格</TableCell><TableCell align="right">数量/成交</TableCell>
        <TableCell>状态</TableCell><TableCell>Book</TableCell><TableCell>时间</TableCell>
      </TableRow></TableHead>
      <TableBody>
        {orders.map((order) => (
          <TableRow key={order.client_order_id}>
            <TableCell>{order.client_order_id}</TableCell>
            <TableCell>{order.instrument_id}</TableCell>
            <TableCell>{order.side} {order.offset_flag}</TableCell>
            <TableCell align="right">{money(order.price)}</TableCell>
            <TableCell align="right">{order.qty} / {order.filled_qty}</TableCell>
            <TableCell><Chip size="small" label={order.status} color={statusColor(order.status)} /></TableCell>
            <TableCell><Typography variant="caption">{order.book_id}</Typography></TableCell>
            <TableCell>{order.created_at}</TableCell>
          </TableRow>
        ))}
        {!orders.length && <TableRow><TableCell colSpan={8}>无订单</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function TradesTable({ trades }: { trades: Trade[] }) {
  return (
    <Table size="small">
      <TableHead><TableRow>
        <TableCell>成交</TableCell><TableCell>订单</TableCell><TableCell>合约</TableCell>
        <TableCell>方向</TableCell><TableCell align="right">价格</TableCell>
        <TableCell align="right">数量</TableCell><TableCell>时间</TableCell>
      </TableRow></TableHead>
      <TableBody>
        {trades.map((trade) => (
          <TableRow key={trade.trade_id}>
            <TableCell><Typography variant="caption">{trade.trade_id}</Typography></TableCell>
            <TableCell>{trade.client_order_id}</TableCell>
            <TableCell>{trade.instrument_id}</TableCell>
            <TableCell>{trade.side}</TableCell>
            <TableCell align="right">{money(trade.price)}</TableCell>
            <TableCell align="right">{trade.qty}</TableCell>
            <TableCell>{trade.created_at}</TableCell>
          </TableRow>
        ))}
        {!trades.length && <TableRow><TableCell colSpan={7}>无成交</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function AccountDetailPanel({ detail }: { detail: AccountDetail }) {
  const navigate = useNavigate()
  const confirm = useConfirm()
  const difference = detail.summary.difference
  const [emergencyBusy, setEmergencyBusy] = useState(false)
  const [emergencyMessage, setEmergencyMessage] = useState('')
  const stopAccount = async () => {
    if (!(await confirm({
      title: '账户应急：停止并平仓',
      message: `确认暂停账户 ${detail.account.id} 的全部策略、撤单并平仓？`,
      confirmLabel: '停止并平仓',
      danger: true,
    }))) return
    setEmergencyBusy(true)
    try {
      await apiPost('/api/v1/emergency/stop', { scope: 'ACCOUNT', accountId: detail.account.id })
      setEmergencyMessage('账户应急已提交：策略暂停、撤单、逐策略平仓')
    } catch (ex) {
      setEmergencyMessage(ex instanceof Error ? ex.message : '账户应急失败')
    } finally {
      setEmergencyBusy(false)
    }
  }
  return (
    <Stack spacing={2}>
      <Box>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
          <Box>
            <Typography variant="h6">{detail.account.name}</Typography>
            <Typography variant="caption" color="text.secondary">
              {detail.account.id} · {detail.account.counterpartyName ?? detail.account.counterpartyId}
            </Typography>
          </Box>
          <Stack direction="row" spacing={1}>
            <Button size="small" variant="outlined"
              onClick={() => navigate(`/orders?accountId=${encodeURIComponent(detail.account.id)}`)}>
              订单 / 成交
            </Button>
            <Button size="small" color="error" variant="outlined" onClick={stopAccount}
              disabled={emergencyBusy}>账户应急：停止并平仓</Button>
          </Stack>
        </Stack>
      </Box>
      {emergencyMessage && <Alert severity="info">{emergencyMessage}</Alert>}
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' }, gap: 1 }}>
        <Summary label="权益" value={detail.account.equity == null ? 'N/A' : money(detail.account.equity)} />
        <Summary label="可用" value={detail.account.available == null ? 'N/A' : money(detail.account.available)} />
        <Summary label="保证金" value={detail.account.margin == null ? 'N/A' : money(detail.account.margin)} />
        <Summary label="账户净持仓" value={detail.summary.accountNet} />
      </Box>
      <Typography variant="caption" color="text.secondary">
        快照 {detail.account.snapshotSource ?? 'NO_SNAPSHOT'}
        {detail.account.snapshotAsOf ? ` · ${new Date(detail.account.snapshotAsOf).toLocaleString('zh-CN')}` : ''}
        {detail.account.stale ? ' · STALE' : ''}
        {detail.account.preCloseEquity != null && detail.account.equity != null
          ? ` · 上日权益 ${money(detail.account.preCloseEquity)} · 日变动 ${money(detail.account.equity - detail.account.preCloseEquity)}`
          : ' · 上日权益 N/A'}
      </Typography>
      <Alert severity={difference === 0 ? 'success' : 'warning'}>
        账户 {detail.summary.accountNet} = 策略 {detail.summary.strategyNet} + 手工 {detail.summary.manualNet}
        {detail.summary.unassignedNet ? ` + 未分配 ${detail.summary.unassignedNet}` : ''}
        ；差异 {difference}。账户快照是权威，差异不自动配平。
      </Alert>
      {detail.pnlAttribution && (
        <Alert severity={Math.abs(detail.pnlAttribution.difference) < 1 ? 'success' : 'info'}>
          策略浮动 {money(detail.pnlAttribution.strategyUnrealized)}
          {' · '}账户快照浮动 {money(detail.pnlAttribution.accountUnrealized)}
          {' · '}差额 {money(detail.pnlAttribution.difference)}
          {' · '}Agent 覆盖 {detail.pnlAttribution.coveredStrategies}/{detail.pnlAttribution.totalStrategies}
          <Typography variant="caption" display="block">{detail.pnlAttribution.note}</Typography>
        </Alert>
      )}
      <Typography variant="subtitle2">账户持仓</Typography>
      <Table size="small">
        <TableHead><TableRow>
          <TableCell>合约</TableCell><TableCell>交易所</TableCell><TableCell align="right">账户净</TableCell>
          <TableCell align="right">策略</TableCell><TableCell align="right">手工</TableCell><TableCell align="right">未分配</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {detail.positions.map((position) => (
            <TableRow key={`${position.account_id}-${position.instrument_id}`}>
              <TableCell>{String(position.instrument_id)}</TableCell>
              <TableCell>{String(position.exchange)}</TableCell>
              <TableCell align="right">{String(position.account_net)}</TableCell>
              <TableCell align="right">{String(position.strategy_net)}</TableCell>
              <TableCell align="right">{String(position.manual_net)}</TableCell>
              <TableCell align="right">{String(position.unassigned_net)}</TableCell>
            </TableRow>
          ))}
          {!detail.positions.length && <TableRow><TableCell colSpan={6}>无账户持仓</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">账户未分配成交</Typography>
      <Table size="small">
        <TableHead><TableRow>
          <TableCell>成交</TableCell><TableCell>合约</TableCell><TableCell>方向</TableCell>
          <TableCell align="right">数量</TableCell><TableCell align="right">价格</TableCell>
          <TableCell>来源</TableCell><TableCell>时间</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {detail.unassigned.map((item) => (
            <TableRow key={item.unassigned_id}>
              <TableCell><Typography variant="caption">{item.trade_id}</Typography></TableCell>
              <TableCell>{item.instrument_id} · {item.exchange}</TableCell>
              <TableCell>{item.side === 'B' ? '买' : '卖'}</TableCell>
              <TableCell align="right">{item.qty}</TableCell>
              <TableCell align="right">{money(item.price)}</TableCell>
              <TableCell>{item.source}</TableCell>
              <TableCell>{item.created_at}</TableCell>
            </TableRow>
          ))}
          {!detail.unassigned.length && <TableRow><TableCell colSpan={7}>无未分配成交</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">共享账户策略</Typography>
      <Table size="small">
        <TableHead><TableRow><TableCell>策略</TableCell><TableCell>状态</TableCell><TableCell align="right">持仓</TableCell><TableCell>部署</TableCell></TableRow></TableHead>
        <TableBody>
          {detail.strategies.map((strategy) => (
            <TableRow key={String(strategy.id)}>
              <TableCell>{String(strategy.name)}<Typography variant="caption" display="block">{String(strategy.id)}</Typography></TableCell>
              <TableCell>{String(strategy.strategy_status ?? strategy.status)}</TableCell>
              <TableCell align="right">{String(strategy.position_qty ?? 0)}</TableCell>
              <TableCell>{String(strategy.actual_state ?? strategy.deployment_status ?? '-')}</TableCell>
            </TableRow>
          ))}
          {!detail.strategies.length && <TableRow><TableCell colSpan={4}>无策略</TableCell></TableRow>}
        </TableBody>
      </Table>
    </Stack>
  )
}
