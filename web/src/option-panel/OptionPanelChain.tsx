import { MonthMonitor } from './MonthMonitor'
import { createContext, memo, useCallback, useContext, useEffect, useMemo, useRef, useState, type Ref } from 'react'
import { Link as RouterLink, useOutletContext, useParams, useSearchParams } from 'react-router-dom'
import {
  Alert, Box, Card, CardContent, Chip, Divider, IconButton, Link, MenuItem, Select, Stack, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, Tab, Tabs, TextField, Tooltip, Typography,
} from '@mui/material'
import MoreHorizIcon from '@mui/icons-material/MoreHoriz'
import IvScatterChart, { PREVIEW_COLOR } from './IvScatterChart'
import { AdjustHistoryCard, CentreAdjustCard, ZERO_SLIDERS, type Sliders } from './CentreAdjustCard'
import {
  addOffsets, batchOffsets, frameOffsets, MAX_OFFSET, offsetCurve, offsetOf, previewCross, previewCurve, sameOffsets,
  strikeKey, useCentreAdjustments, type CentreAdjustmentVersion, type Offsets,
} from './centreAdjust'
import { useLegControls, type LegControlChange, type LegMode } from './legControls'
import { changeOf, LegCells, LegDetailDialog, PositionCell, ReceiptCard, type LegView } from './LegControlParts'
import { SessionTradesCard, useSessionTrades } from './SessionTradesCard'
import { signed, StressCard, StressChart, type HeldOption } from './StressPanel'
import { ZERO_STRESS, type StressParams } from './stress'
import { deskPalette } from '../vol-desk/theme'
import { useOptionPanelChain, useSecondClock } from './useOptionPanel'
import {
  PANEL_ALARM_LABELS, PANEL_LIVE_TTL_MS,
  type OptionQuoteRow, type PanelAlarm,
} from './types'

const digits = (value: number) => (value >= 1000 ? 1 : value >= 100 ? 2 : 3)

function price(value: number | null, scale: number) {
  return value == null ? '—' : value.toFixed(digits(scale))
}

function lots(value: number | null) {
  return value == null ? '—' : String(value)
}

/** Vol in percentage points; the wire format is a fraction. */
function vol(value: number | null) {
  return value == null ? '—' : `${(value * 100).toFixed(2)}%`
}

function age(ms: number) {
  if (!Number.isFinite(ms) || ms < 0) return '0ms'
  if (ms < 1_000) return `${Math.round(ms)}ms`
  if (ms < 60_000) return `${(ms / 1_000).toFixed(1)}s`
  return `${Math.floor(ms / 60_000)}m${Math.floor((ms % 60_000) / 1_000)}s`
}

/** How long ago an event was, from its own time and the browser clock, never negative. */
function elapsed(eventMs: number | null, now: number) {
  return eventMs == null ? 0 : Math.max(0, now - eventMs)
}

function clock(ms: number | null) {
  if (!ms) return '—'
  return new Date(ms).toLocaleTimeString('zh-CN', { hour12: false })
}

/** Age of a book from the exchange time it carries, against the browser clock. */
function bookAge(eventMs: number, now: number) {
  return age(elapsed(eventMs, now))
}

function alarmText(alarm: PanelAlarm) {
  const label = PANEL_ALARM_LABELS[alarm.code] ?? alarm.code
  const detail = alarm.detail ? `：${alarm.detail}` : ''
  const silent = alarm.silentMs != null ? `（已 ${age(alarm.silentMs)} 无行情）` : ''
  return `${label}${silent}${detail}`
}

function side(value: number | null, qty: number, scale: number, tone: string) {
  if (value == null) return <span style={{ color: deskPalette.textSecondary }}>—</span>
  return (
    <span style={{ color: tone, fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
      {price(value, scale)}
      <span style={{ color: deskPalette.textSecondary, fontWeight: 400, marginLeft: 4 }}>
        ×{qty}
      </span>
    </span>
  )
}

function volCell(value: number | null) {
  return (
    <span style={{ fontVariantNumeric: 'tabular-nums', color: value == null ? deskPalette.textSecondary : deskPalette.text }}>
      {vol(value)}
    </span>
  )
}

/**
 * Where the market crossed the strategy's entry band, as the strategy itself
 * measured it on its latest frame: bid IV above the upper edge (a sell signal)
 * in red, ask IV below the lower edge (a buy signal) in green.
 */
function crossSx(excess: number | null | undefined, tone: string, soft: string) {
  return excess != null && excess > 0
    ? { bgcolor: soft, boxShadow: `inset 0 0 0 1px ${tone}`, '& span': { color: `${tone} !important`, fontWeight: 700 } }
    : undefined
}

/** Rows grouped by strike so calls and puts of one strike sit side by side. */
type StrikeRow = { strike: number; call?: OptionQuoteRow; put?: OptionQuoteRow }

function byStrike(rows: OptionQuoteRow[]): StrikeRow[] {
  const map = new Map<number, StrikeRow>()
  for (const row of rows) {
    const entry = map.get(row.strike) ?? { strike: row.strike }
    if (row.call) entry.call = row
    else entry.put = row
    map.set(row.strike, entry)
  }
  return [...map.values()].sort((a, b) => b.strike - a.strike)
}

/** The strike closest to the forward, or null when there is no forward or no strike. */
function nearestStrike(strikes: StrikeRow[], forward: number | null) {
  if (forward == null || strikes.length === 0) return null
  let best = strikes[0].strike
  for (const row of strikes) {
    if (Math.abs(row.strike - forward) < Math.abs(best - forward)) best = row.strike
  }
  return best
}

/** A draft's verdict on a quote, in place of the strategy's while previewing. */
type Cross = { sell: boolean; buy: boolean }

const sameCross = (a: Cross | null, b: Cross | null) => a === b || (a != null && b != null && a.sell === b.sell && a.buy === b.buy)

const OptionSide = memo(function OptionSide({ row, scale, leg, preview }: {
  row: OptionQuoteRow | undefined
  scale: number
  leg?: LegView
  preview?: Cross | null
}) {
  if (!row) {
    return <><TableCell colSpan={4} align="center"
      sx={{ color: deskPalette.textSecondary }}>无报价</TableCell></>
  }
  const own = (buy: boolean) => leg?.orders?.filter(order => order.side.startsWith('B') === buy)
    .map(order => <div key={order.order_key} style={{ color: deskPalette.primary, fontWeight: 700 }}>
      {buy ? '我买' : '我卖'} {price(order.price, scale)} {order.status === 'CANCEL_REQUESTED' && '撤单中'}
    </div>)
  const status = leg?.status
  // while previewing, the draft centre decides; otherwise the strategy's own last frame
  const sell = preview ? (preview.sell ? 1 : 0) : status?.excessSell
  const buy = preview ? (preview.buy ? 1 : 0) : status?.excessBuy
  return (
    <>
      <TableCell align="right">{side(row.bid, row.bidQty, scale, deskPalette.buy)}{own(true)}</TableCell>
      <TableCell align="right" data-testid={`iv-bid-${row.instrumentId}`}
        data-cross={sell != null && sell > 0 ? 'sell' : undefined}
        sx={crossSx(sell, deskPalette.sell, deskPalette.sellSoft)}>{volCell(row.bidVol)}</TableCell>
      <TableCell align="right">{side(row.ask, row.askQty, scale, deskPalette.sell)}{own(false)}</TableCell>
      <TableCell align="right" data-testid={`iv-ask-${row.instrumentId}`}
        data-cross={buy != null && buy > 0 ? 'buy' : undefined}
        sx={crossSx(buy, deskPalette.buy, deskPalette.buySoft)}>{volCell(row.askVol)}</TableCell>
    </>
  )
}, (before, after) => before.row === after.row && before.scale === after.scale && before.leg === after.leg
  && sameCross(before.preview ?? null, after.preview ?? null))

/**
 * The centre at a strike and its offset: the published centre with the frame's offset, and an
 * input for the offset in vol points. A value that differs from the confirmed version is amber:
 * it is a preview, not in force.
 */
const CentreCell = memo(function CentreCell({ strike, centre, offset, draftOffset, previewing, onOffset }: {
  strike: number
  centre: number | null
  offset: number
  draftOffset: number
  previewing: boolean
  onOffset: (strike: number, volPoints: number) => void
}) {
  const [text, setText] = useState<string | null>(null)
  const changed = previewing && Math.abs(draftOffset - offset) >= 5e-7
  const shown = changed ? draftOffset : offset
  const value = text ?? (shown === 0 ? '' : (shown * 100).toFixed(2))
  const commit = () => {
    if (text == null) return
    const parsed = text.trim() === '' ? 0 : Number(text)
    setText(null)
    if (Number.isFinite(parsed)) onOffset(strike, Math.max(-MAX_OFFSET * 100, Math.min(MAX_OFFSET * 100, parsed)))
  }
  const centreShown = centre == null ? null : centre - offset + shown
  return (
    <TableCell align="center" sx={{ whiteSpace: 'nowrap', px: 0.5 }} data-testid={`centre-${strike}`}>
      <span style={{ fontVariantNumeric: 'tabular-nums', color: changed ? PREVIEW_COLOR : deskPalette.text,
        fontWeight: changed ? 700 : 400 }}>
        {centreShown == null ? '—' : (centreShown * 100).toFixed(1)}
        {shown !== 0 && <span style={{ fontSize: 11 }}>（{shown > 0 ? '+' : ''}{(shown * 100).toFixed(1)}）</span>}
      </span>
      <TextField size="small" variant="outlined" value={value} placeholder="0"
        onChange={(event) => setText(event.target.value)} onBlur={commit}
        onKeyDown={(event) => { if (event.key === 'Enter') (event.target as HTMLInputElement).blur() }}
        inputProps={{ 'data-testid': `offset-${strike}`, inputMode: 'decimal', style: { padding: '2px 4px', width: 44, fontSize: 12, textAlign: 'right' } }}
        sx={{ ml: 0.5, '& fieldset': { borderColor: changed ? PREVIEW_COLOR : undefined, borderWidth: changed ? 2 : 1 } }} />
    </TableCell>
  )
})

/** The page's one-second clock, read only by the cells that show an age. */
const ClockContext = createContext(0)

/** The newer side's book age; the two sides of a strike usually arrive together. */
function RowAge({ callMs, putMs }: { callMs: number | null | undefined; putMs: number | null | undefined }) {
  const now = useContext(ClockContext)
  const rowAge = Math.min(callMs === undefined ? Number.POSITIVE_INFINITY : elapsed(callMs, now),
    putMs === undefined ? Number.POSITIVE_INFINITY : elapsed(putMs, now))
  return (
    <Typography variant="caption" display="block"
      sx={{ color: rowAge > 60_000 ? deskPalette.warn : deskPalette.textSecondary, fontWeight: 400, fontSize: 11 }}>
      龄 {age(rowAge)}
    </Typography>
  )
}

/** A callback whose identity never changes and which always runs the latest version. */
function useStableCallback<A extends unknown[]>(callback: (...args: A) => void) {
  const latest = useRef(callback)
  latest.current = callback
  return useCallback((...args: A) => latest.current(...args), [])
}

/**
 * {@code items} with every unchanged entry replaced by the object of the previous render, so a
 * publish re-renders only the rows it changed. {@code content} is what counts as a change.
 */
function useUnchanged<T>(items: Map<string, T>, content: (item: T) => string) {
  const seen = useRef(new Map<string, { text: string; item: T }>())
  return useMemo(() => {
    const next = new Map<string, { text: string; item: T }>()
    const out = new Map<string, T>()
    for (const [key, item] of items) {
      const text = content(item)
      const before = seen.current.get(key)
      const entry = before?.text === text ? before : { text, item }
      next.set(key, entry)
      out.set(key, entry.item)
    }
    seen.current = next
    return out
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [items])
}

/** ageMs moves with every publish and the table does not show it. */
const quoteContent = (row: OptionQuoteRow) => JSON.stringify({ ...row, ageMs: 0 })
const legContent = (view: LegView) => JSON.stringify(view)

type StrikeTableRowProps = {
  strike: number
  call: OptionQuoteRow | undefined
  put: OptionQuoteRow | undefined
  callLeg: LegView | undefined
  putLeg: LegView | undefined
  callCross: Cross | null
  putCross: Cross | null
  offset: number
  draftOffset: number
  previewing: boolean
  controlled: boolean
  atTheMoney: boolean
  inSelection: boolean
  scale: number
  /** The clock while a control of this row waits for its receipt, otherwise 0. */
  pendingNow: number
  rowRef: Ref<HTMLTableRowElement> | undefined
  onMode: (view: LegView, mode: LegMode) => void
  onPick: (strike: number, extend: boolean) => void
  onDetail: (strike: number) => void
  onOffset: (strike: number, volPoints: number) => void
}

/**
 * One strike of the T table. Memoised: the table holds a hundred-odd controls, and rendering all
 * of them on every slider step or publish took seconds on the trading machine.
 */
const StrikeTableRow = memo(function StrikeTableRow({
  strike, call, put, callLeg, putLeg, callCross, putCross, offset, draftOffset, previewing, controlled,
  atTheMoney, inSelection, scale, pendingNow, rowRef, onMode, onPick, onDetail, onOffset,
}: StrikeTableRowProps) {
  const crossed = call?.crossed || put?.crossed
  const centreVol = call?.centerVol ?? put?.centerVol ?? null
  return (
    <TableRow hover ref={rowRef}
      data-selected={inSelection ? 'true' : undefined}
      sx={inSelection ? { bgcolor: 'rgba(224,138,30,0.10)' }
        : atTheMoney ? { bgcolor: deskPalette.primarySoft } : undefined}>
      {controlled && (callLeg
        ? <LegCells view={callLeg} now={pendingNow} disabled={false}
          onChange={onMode} />
        : <TableCell colSpan={2} />)}
      <OptionSide row={call} scale={scale} preview={callCross}
        leg={callLeg} />
      {controlled && <PositionCell view={callLeg} />}
      <TableCell align="center"
        sx={{ fontWeight: atTheMoney ? 700 : 600, fontVariantNumeric: 'tabular-nums',
          bgcolor: inSelection ? 'rgba(224,138,30,0.16)' : atTheMoney ? deskPalette.primarySoft : '#fbfcfe' }}>
        <span role="button" tabIndex={0} data-testid={`strike-${strike}`}
          title="点击选中，Shift 再点选区间"
          // shift-click selects a range of strikes, not the text between them
          onMouseDown={(event) => { if (event.shiftKey) event.preventDefault() }}
          onClick={(event) => onPick(strike, event.shiftKey)}
          style={{ cursor: 'pointer', userSelect: 'none',
            borderBottom: `1px dashed ${deskPalette.textSecondary}` }}>
          {strike}
        </span>
        {controlled && (
          <Tooltip title="手数、带宽乘数等更多设置">
            <IconButton size="small" data-testid={`leg-more-${strike}`}
              onClick={() => onDetail(strike)} sx={{ ml: 0.25, p: 0.25 }}>
              <MoreHorizIcon fontSize="inherit" />
            </IconButton>
          </Tooltip>
        )}
        {crossed && (
          <Chip size="small" label="交叉" data-testid="panel-crossed"
            sx={{ ml: 0.5, height: 18, bgcolor: deskPalette.warnSoft, color: deskPalette.warn }} />
        )}
        <RowAge callMs={call?.eventTimeMs} putMs={put?.eventTimeMs} />
      </TableCell>
      {controlled && <PositionCell view={putLeg} />}
      <CentreCell strike={strike} centre={centreVol}
        offset={offset} draftOffset={draftOffset}
        previewing={previewing} onOffset={onOffset} />
      <OptionSide row={put} scale={scale} preview={putCross}
        leg={putLeg} />
      {controlled && (putLeg
        ? <LegCells mirror view={putLeg} now={pendingNow} disabled={false}
          onChange={onMode} />
        : <TableCell colSpan={2} />)}
    </TableRow>
  )
}, (before, after) => (Object.keys(after) as (keyof StrikeTableRowProps)[]).every((key) =>
  key === 'callCross' || key === 'putCross' ? sameCross(before[key], after[key]) : Object.is(before[key], after[key])))

/**
 * One product month: the futures book, then every option's best bid and ask
 * with the vol each side implies. Quotes are shown exactly as they are; a
 * crossed or one-sided quote is marked, never dropped.
 */
export type DeskDraft = {
  edits: Offsets | null
  sliders: Sliders
  selection: [number, number] | null
  base: number
}

export default function OptionPanelChain() {
  const { chainId } = useParams<{ chainId: string }>()
  const { chain, receivedAt, error } = useOptionPanelChain(chainId)
  const [chartWidth, setChartWidth] = useState(32)
  const now = useSecondClock()
  // MUI's stickyHeader scrolls the TableContainer's own div, not the tbody
  const scrollBox = useRef<HTMLDivElement | null>(null)
  const atmRow = useRef<HTMLTableRowElement | null>(null)

  const quotes = useUnchanged(
    useMemo(() => new Map((chain?.options ?? []).map((row) => [row.instrumentId, row])), [chain]), quoteContent)
  const strikes = useMemo(() => byStrike([...quotes.values()]), [quotes])
  const [searchParams, setSearchParams] = useSearchParams()
  const drafts = useOutletContext<Map<string, DeskDraft>>()
  const draftKey = JSON.stringify([chainId, searchParams.get('strategy')])
  const [saved] = useState(() => drafts.get(draftKey))
  const legControls = useLegControls(chainId, searchParams.get('strategy'))
  const [reason, setReason] = useState('盘中人工调整')
  const [detailStrike, setDetailStrike] = useState<number | null>(null)
  const [receiptFilter, setReceiptFilter] = useState('')
  const [submitError, setSubmitError] = useState('')
  const controlled = legControls.state != null
  const adjust = useCentreAdjustments(chainId)
  const sessionTrades = useSessionTrades(chainId, legControls.strategyId)
  const [tab, setTab] = useState<'adjust' | 'trades' | 'stress'>(() => {
    const wanted = searchParams.get('tab')
    return wanted === 'adjust' || wanted === 'stress' ? wanted : 'trades'
  })
  // the trade notice links here with ?tab=adjust; switching without a remount must honour it
  useEffect(() => {
    const wanted = searchParams.get('tab')
    setTab(wanted === 'adjust' || wanted === 'stress' ? wanted : 'trades')
  }, [searchParams])
  const focus = quotes.get(searchParams.get('instrument') ?? '')?.strike
  useEffect(() => {
    if (focus != null && !saved) {
      setSelection([focus, focus])
      setAnchor(focus)
    }
  }, [focus, searchParams, saved])
  const [stress, setStress] = useState<StressParams>(ZERO_STRESS)
  const [selection, setSelection] = useState<[number, number] | null>(saved?.selection ?? null)
  const [anchor, setAnchor] = useState<number | null>(null)
  const [sliders, setSliders] = useState<Sliders>(saved?.sliders ?? ZERO_SLIDERS)
  /** Offsets edited strike by strike, reset or restored; null: start from the confirmed version. */
  const [edits, setEdits] = useState<Offsets | null>(saved?.edits ?? null)
  const legs = useUnchanged(useMemo(() => {
    const state = legControls.state
    const out = new Map<string, LegView>()
    if (!state) return out
    const controls = new Map(state.controls.map((row) => [row.instrumentId, row]))
    const statuses = new Map(state.legs.map((row) => [row.instrumentId, row]))
    const last = new Map<string, (typeof legControls.history)[number]>()
    for (const row of legControls.history) {
      const seen = last.get(row.instrumentId)
      if (!seen || row.revision > seen.revision) last.set(row.instrumentId, row)
    }
    const orders = new Map<string, typeof state.orders>()
    for (const order of state.orders ?? []) {
      if (!['OPEN', 'PARTIAL', 'CANCEL_REQUESTED'].includes(order.status)) continue
      const group = orders.get(order.instrument_id) ?? []
      group.push(order)
      orders.set(order.instrument_id, group)
    }
    for (const row of chain?.options ?? []) {
      const control = controls.get(row.instrumentId) ?? null
      const pending = control != null && control.revision > state.appliedRevision
      out.set(row.instrumentId, {
        instrumentId: row.instrumentId,
        control,
        orders: orders.get(row.instrumentId),
        status: statuses.get(row.instrumentId) ?? null,
        pending,
        pendingSince: pending && control ? Date.parse(control.updatedAt) : null,
        last: last.get(row.instrumentId) ?? null,
      })
    }
    return out
  }, [legControls.state, legControls.history, chain]), legContent)

  const held = useMemo<HeldOption[]>(() => (legControls.state?.legs ?? [])
    .filter((row) => row.underlying === chainId && row.position !== 0), [legControls.state, chainId])
  const pnl = legControls.state?.pnl.find((row) => row.chainId === chainId) ?? null

  const submit = async (changes: LegControlChange[]) => {
    setSubmitError('')
    if (!reason.trim()) throw new Error('请填写原因')
    await legControls.submit(changes, reason.trim())
  }
  const setMode = useStableCallback((view: LegView, mode: LegMode) => {
    submit([changeOf(view, mode)]).catch((ex) => setSubmitError(ex instanceof Error ? ex.message : '提交失败'))
  })
  const chainStrikes = useMemo(() => strikes.map((row) => row.strike).sort((a, b) => a - b), [strikes])
  const confirmed = useMemo<Offsets>(() => adjust.current?.offsets ?? {}, [adjust.current])
  const frame = useMemo(() => frameOffsets(chain?.center), [chain?.center])
  const forward = chain?.center?.forward
  const draft = useMemo<Offsets | null>(() => {
    const batching = selection != null && (sliders.atm !== 0 || sliders.skew !== 0 || sliders.curvature !== 0)
    if (edits == null && !batching) return null
    const layer = batching && forward
      ? batchOffsets(chainStrikes, { ...sliders, forward, from: selection[0], to: selection[1] }) : {}
    return addOffsets(edits ?? confirmed, layer)
  }, [edits, sliders, selection, chainStrikes, confirmed, forward])
  const previewing = draft != null
  // the version a draft started from: confirming sends it, so a version someone else confirmed
  // meanwhile is a conflict to resolve, never silently overwritten (33 §5.4)
  const [draftBase, setDraftBase] = useState<number | null>(saved?.base ?? null)
  useEffect(() => {
    if (!chain) return
    if (!previewing) drafts.delete(draftKey)
    else if (draftBase != null) drafts.set(draftKey, { edits, sliders, selection, base: draftBase })
  }, [chain, drafts, draftKey, previewing, draftBase, edits, sliders, selection])
  const latestRevision = adjust.current?.revision ?? 0
  useEffect(() => {
    if (previewing && draftBase == null) setDraftBase(latestRevision)
    if (!previewing && draftBase != null) setDraftBase(null)
  }, [previewing, draftBase, latestRevision])
  const conflict = previewing && draftBase != null && draftBase !== latestRevision
    ? { base: draftBase, latest: latestRevision, operator: adjust.current?.operator ?? '其他人' } : null
  const preview = useMemo(() => (draft && !sameOffsets(draft, frame) ? previewCurve(chain?.center, draft, chainStrikes) : null),
    [draft, frame, chain?.center, chainStrikes])
  const pickStrike = useStableCallback((strike: number, extend: boolean) => {
    if (extend && anchor != null) {
      setSelection([Math.min(anchor, strike), Math.max(anchor, strike)])
    } else {
      setAnchor(strike)
      setSelection([strike, strike])
    }
  })
  const setStrikeOffset = useStableCallback((strike: number, points: number) => {
    // the batch layer folds into the edits so a typed value is the value
    const base = draft ?? confirmed
    setEdits({ ...base, [strikeKey(strike)]: points / 100 })
    setSliders(ZERO_SLIDERS)
  })
  const restore = useStableCallback((version: CentreAdjustmentVersion) => {
    setEdits({ ...version.offsets })
    setSliders(ZERO_SLIDERS)
  })
  const resetRange = () => {
    if (!selection) return
    const base = { ...(draft ?? confirmed) }
    for (const strike of chainStrikes) if (strike >= selection[0] && strike <= selection[1]) base[strikeKey(strike)] = 0
    setEdits(base)
    setSliders(ZERO_SLIDERS)
  }
  const cancelPreview = () => { setEdits(null); setSliders(ZERO_SLIDERS) }
  const rebase = () => { setEdits(null); setDraftBase(latestRevision) }
  const frameOffset = useMemo(() => offsetCurve(frame, chainStrikes), [frame, chainStrikes])
  const draftOffset = useMemo(() => (draft ? offsetCurve(draft, chainStrikes) : null), [draft, chainStrikes])
  const crossOf = (row: OptionQuoteRow | undefined) =>
    (row && draftOffset ? previewCross(row, frameOffset(row.strike), draftOffset(row.strike)) : null)
  const detailLegs = useMemo(() => {
    const row = strikes.find((item) => item.strike === detailStrike)
    return [row?.call, row?.put].flatMap((item) => (item && legs.get(item.instrumentId) ? [legs.get(item.instrumentId)!] : []))
  }, [strikes, detailStrike, legs])
  const scale = chain?.futures?.mid ?? chain?.options.find((row) => row.strike > 0)?.strike ?? 1
  // the rows only need it to choose the decimals, not the mid that moves with every tick
  const rowScale = scale >= 1000 ? 1000 : scale >= 100 ? 100 : 1
  // The one-second clock can tick before an event that arrived in the same
  // second, so the age of a fresh event is clamped instead of going negative.
  const staleFor = receivedAt == null ? Number.POSITIVE_INFINITY : Math.max(0, now - receivedAt)
  const stale = receivedAt == null || staleFor > PANEL_LIVE_TTL_MS

  // The strikes near the money are what a trader looks at first, so the table
  // opens with the at-the-money row centred instead of at the highest strike.
  // Only the scroll position moves; no row is hidden or reordered.
  const atmStrike = useMemo(() => nearestStrike(strikes, chain?.futures?.mid ?? null), [strikes, chain])
  useEffect(() => {
    const box = scrollBox.current
    const row = atmRow.current
    if (!box || !row) return
    // centre the at-the-money row in the visible part of the scroll box
    const target = row.offsetTop - box.clientHeight / 2 + row.clientHeight / 2
    box.scrollTop = Math.max(0, target)
  }, [atmStrike, focus, chain?.chainId])

  if (!chain) {
    return (
      <Box data-testid="option-panel-chain">
        <Typography variant="caption" color="text.secondary">期权行情 / 品种月份</Typography>
        <Typography variant="h6" sx={{ mt: 0.5, mb: 2 }}>{chainId}</Typography>
        {error ? <Alert severity="error">{error}</Alert> : (
          <Alert severity="info">还没有这个品种月份的报价，等待运行侧发布。</Alert>
        )}
        <Box sx={{ mt: 2 }}>
          <Link component={RouterLink} to="/option-panel">返回品种月份列表</Link>
        </Box>
      </Box>
    )
  }

  const futures = chain.futures

  return (
    <Box data-testid="option-panel-chain">
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'center' }} spacing={2} sx={{ mb: 1 }}>
        <Box sx={{ display: 'flex', gap: 1.5, flexWrap: 'wrap', alignItems: 'center' }}>
          <Typography variant="caption" color="text.secondary">
            <Link component={RouterLink} to="/option-panel"
              sx={{ color: deskPalette.textSecondary, textDecoration: 'none' }}>品种月份</Link>
            {' / '}{chain.chainId}
          </Typography>
          <Typography variant="h6">
            {chain.chainId} 期权报价
          </Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
            到期 {chain.expiryDate} · 剩余 {chain.years.toFixed(4)} 年 · 无风险利率 {(chain.rate * 100).toFixed(2)}%
            · 交易日 {chain.tradingDay ?? '—'}
          </Typography>
        </Box>
        {/* The status row is a fixed height: a stale flag or an alarm must never
            push the chart and the table down while a trader is reading them. */}
        <Box sx={{ minHeight: 32, display: 'flex', alignItems: 'center', justifyContent: 'flex-end' }}>
          <Stack direction="row" spacing={1} alignItems="center"
            sx={{ flexWrap: 'wrap', justifyContent: 'flex-end', rowGap: 0.5 }}>
            <Chip size="small" label={stale ? `未更新 ${age(staleFor)}` : `实时 · ${age(staleFor)}`}
              sx={{
                bgcolor: stale ? deskPalette.warnSoft : deskPalette.buySoft,
                color: stale ? deskPalette.warn : deskPalette.buy, fontWeight: 600,
              }} />
            <Chip size="small" variant="outlined" label={`版本 ${chain.version}`} />
            <Chip size="small" variant="outlined"
              label={chain.expectedTicks ? '交易时段 · 应有行情' : '非交易时段'} />
            {stale && (
              <Tooltip title="运行侧已停止发布快照，下表显示的是最后一次数据，不是当前盘口">
                <Chip size="small" data-testid="panel-stale-chip" label="数据未更新"
                  sx={{ bgcolor: deskPalette.warnSoft, color: deskPalette.warn, fontWeight: 700 }} />
              </Tooltip>
            )}
            {chain.alarms.map((alarm, index) => (
              <Tooltip key={`${alarm.code}-${alarm.chainId ?? ''}-${index}`} title={alarmText(alarm)}>
                <Chip size="small" data-testid={`panel-alarm-${alarm.code}`}
                  label={PANEL_ALARM_LABELS[alarm.code] ?? alarm.code}
                  sx={{
                    bgcolor: alarm.code === 'FUTURES_FEED_LOST'
                      ? deskPalette.warnSoft : deskPalette.sellSoft,
                    color: alarm.code === 'FUTURES_FEED_LOST'
                      ? deskPalette.warn : deskPalette.sell,
                    fontWeight: 700,
                  }} />
              </Tooltip>
            ))}
          </Stack>
        </Box>
      </Stack>

      <Card variant="outlined" sx={{ borderColor: deskPalette.border, mb: 1 }}>
        <CardContent sx={{ py: 0.5, '&:last-child': { pb: 0.5 } }}>
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} alignItems="flex-start">
            <Box sx={{ minWidth: 220 }}>
              <Typography variant="caption" color="text.secondary">期货（标的）</Typography>
              <Typography variant="h6" sx={{ mt: 0.5 }}>{futures?.instrumentId ?? chain.chainId}</Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">买价 / 卖价</Typography>
              <Typography variant="h6" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                <span style={{ color: deskPalette.buy }}>{price(futures?.bid ?? null, scale)}</span>
                {' / '}
                <span style={{ color: deskPalette.sell }}>{price(futures?.ask ?? null, scale)}</span>
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">中间价（IV 基准）</Typography>
              <Typography variant="h6" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {price(futures?.mid ?? null, scale)}
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">最新 / 成交量 / 持仓</Typography>
              <Typography variant="body1" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {price(futures?.last ?? null, scale)} / {lots(futures?.volume ?? null)} / {lots(futures?.openInterest ?? null)}
              </Typography>
            </Box>
            <Box>
              <Typography variant="caption" color="text.secondary">盘口时间 / 龄</Typography>
              <Typography variant="body1" sx={{ mt: 0.5, fontVariantNumeric: 'tabular-nums' }}>
                {clock(futures?.eventTimeMs ?? null)} · {bookAge(futures?.eventTimeMs ?? 0, now)}
              </Typography>
            </Box>
          </Stack>
        </CardContent>
      </Card>

      <div className="desk-grid" style={{ '--chart-width': chartWidth + '%' } as React.CSSProperties}>
        <MonthMonitor selected={chain.chainId} strategy={legControls.strategyId} orders={legControls.state?.orders} initial={legControls.state} />
        <button className="desk-divider" aria-label="拖动调整曲线宽度"
          onPointerDown={e => e.currentTarget.setPointerCapture(e.pointerId)}
          onKeyDown={e => {
            if (e.key === 'ArrowLeft' || e.key === 'ArrowRight')
              setChartWidth(w => Math.min(45, Math.max(25, w + (e.key === 'ArrowLeft' ? 1 : -1))))
          }}
          onPointerMove={e => {
            if (!e.currentTarget.hasPointerCapture(e.pointerId)) return
            const rect = e.currentTarget.parentElement!.getBoundingClientRect()
            setChartWidth(Math.min(45, Math.max(25, 100 * (rect.right - e.clientX) / rect.width)))
          }} />
        <Card className="chart-pane" variant="outlined" sx={{ borderColor: deskPalette.border }}>
          <CardContent>
            {tab === 'stress'
              ? <StressChart fit={chain.fit ?? null} params={stress} held={held} strikes={chainStrikes} />
              : <IvScatterChart rows={chain.options} forward={chain.futures?.mid ?? null}
                fit={chain.fit ?? null} center={chain.center ?? null}
                preview={preview} selected={selection} onPick={pickStrike} />}
          </CardContent>
        </Card>
        <Box className={tab === 'trades' ? 'desk-tabs' : 'desk-tabs editing'}>
          <Tabs value={tab} onChange={(_, value) => setTab(value)} variant="fullWidth"
            sx={{ minHeight: 36, mb: 1, '& .MuiTab-root': { minHeight: 36, py: 0.5 } }}>
            <Tab value="trades" label={`成交 ${sessionTrades.trades?.items.length ?? ''}`} data-testid="tab-trades" />
            <Tab value="adjust" label={previewing ? '曲面修改 · 有未确认预览' : '曲面修改'} data-testid="tab-adjust" />
            <Tab value="stress" label="压力测试" data-testid="tab-stress" />
          </Tabs>
          {tab === 'trades' && <SessionTradesCard {...sessionTrades} />}
          {/* hidden, not unmounted: leaving the tab keeps the reason, the expiry, the sliders and the last result */}
          <Box hidden={tab !== 'stress'}>
            <StressCard key={chain.chainId} chainId={chain.chainId} strategyId={legControls.strategyId}
              params={stress} onParams={setStress} />
          </Box>
          <Stack spacing={2} sx={{ display: tab === 'adjust' ? undefined : 'none' }}>
          {adjust.error && <Alert severity="warning">{adjust.error}</Alert>}
          <CentreAdjustCard current={adjust.current} strategies={adjust.strategies} service={adjust.service}
            frameRevision={chain.center?.adjustRevision} conflict={conflict} onRebase={rebase}
            chainStrikes={chainStrikes} forward={chain.center?.forward ?? null} tradingDay={chain.tradingDay}
            selection={selection} sliders={sliders} onSliders={setSliders} draft={draft} previewing={previewing}
            onResetRange={resetRange}
            onResetAll={() => { setEdits({}); setSliders(ZERO_SLIDERS) }}
            onCancel={cancelPreview}
            onSubmit={async (change) => { await adjust.submit(change, draftBase ?? latestRevision); cancelPreview() }}
            now={now} />
          </Stack>
        </Box>
        <Card className="chain-book" variant="outlined" sx={{ borderColor: deskPalette.border }}>
        <CardContent sx={{ p: 0 }}>
          <Stack direction="row" spacing={2} alignItems="center" data-testid="leg-toolbar"
            sx={{ px: 2, py: 1, borderBottom: `1px solid ${deskPalette.border}`, minHeight: 48 }}>
            <Typography variant="subtitle2" sx={{ fontWeight: 700 }}>T 型表 · 子策略</Typography>
            {controlled ? (
              <>
                {legControls.strategies.length > 1 ? (
                  <Select size="small" value={legControls.strategyId ?? ''}
                    onChange={(event) => setSearchParams({ strategy: event.target.value, tab })}>
                    {legControls.strategies.map((id) => <MenuItem key={id} value={id}>{id}</MenuItem>)}
                  </Select>
                ) : <Chip size="small" variant="outlined" label={`策略 ${legControls.strategyId}`} />}
                <Chip size="small" variant="outlined"
                  label={`rev ${legControls.state?.revision ?? 0} · 已生效 ${legControls.state?.appliedRevision ?? 0}`} />
                {pnl && (
                  <Tooltip title={`期权按即时 C 曲线的 IV 算 BS 价，期货按中间价；已扣手续费。已实现 ${signed(pnl.realized)}，手续费 ${pnl.fees.toFixed(0)}。最大亏损告警用这个口径`}>
                    <Typography variant="body2" data-testid="chain-pnl" sx={{ fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
                      本期 PnL <b>{signed(pnl.pnl)}</b>
                      <span style={{ color: deskPalette.textSecondary }}>（中间价口径 {signed(pnl.pnlMid)}）</span>
                      {pnl.offCurve > 0 && <span style={{ color: deskPalette.warn }}> · {pnl.offCurve} 个合约没有即时 C，按中间价</span>}
                      {!pnl.marked && <span style={{ color: deskPalette.sell }}> · 有持仓没有价格，未计入</span>}
                    </Typography>
                  </Tooltip>
                )}
                <TextField size="small" label="原因（每次修改都记录）" value={reason}
                  onChange={(event) => setReason(event.target.value)} sx={{ width: 260 }} />
                <Typography variant="caption" color="text.secondary">
                  红/绿底：策略最近一帧测得买价 IV 高于中枢上沿（卖出信号）/ 卖价 IV 低于下沿（买入信号）
                </Typography>
              </>
            ) : (
              <Typography variant="caption" color="text.secondary">
                {legControls.error || '这个品种月份没有回报过状态的策略，只显示行情'}
              </Typography>
            )}
          </Stack>
          {submitError && <Alert severity="error" onClose={() => setSubmitError('')}>{submitError}</Alert>}
          <TableContainer ref={scrollBox}
            data-testid="panel-table-scroll"
            sx={{
              // the whole chain is present; the view starts at the money and
              // the trader scrolls for the rest
              maxHeight: { xs: 560, lg: 'calc(55vh - 90px)' },
              '& .MuiTableHead-root': { bgcolor: '#f8fafc' },
            }}>
            <ClockContext.Provider value={now}><Table size="small" stickyHeader>
              <TableHead>
                <TableRow>
                  <TableCell colSpan={controlled ? 7 : 4} align="center">看涨 Call</TableCell>
                  <TableCell align="center" sx={{ bgcolor: '#f8fafc', fontWeight: 700 }}>行权价</TableCell>
                  {controlled && <TableCell sx={{ bgcolor: '#f8fafc' }} />}
                  <TableCell align="center" sx={{ bgcolor: '#f8fafc', fontWeight: 700, whiteSpace: 'nowrap' }}>中枢 IV（偏移）</TableCell>
                  <TableCell colSpan={controlled ? 6 : 4} align="center">看跌 Put</TableCell>
                </TableRow>
                <TableRow sx={{ bgcolor: '#f8fafc' }}>
                  {controlled && <><TableCell align="center">启停</TableCell><TableCell>模式</TableCell>
</>}
                  <TableCell align="right">买价</TableCell>
                  <TableCell align="right">买 IV</TableCell>
                  <TableCell align="right">卖价</TableCell>
                  <TableCell align="right">卖 IV</TableCell>
                  {controlled && <TableCell align="center" sx={{ whiteSpace: 'nowrap', px: 0.5 }}>持仓</TableCell>}
                  <TableCell align="center" />
                  {controlled && <TableCell align="center" sx={{ whiteSpace: 'nowrap', px: 0.5 }}>持仓</TableCell>}
                  <TableCell align="center" sx={{ fontSize: 11, color: deskPalette.textSecondary }}>% · vol</TableCell>
                  <TableCell align="right">买价</TableCell>
                  <TableCell align="right">买 IV</TableCell>
                  <TableCell align="right">卖价</TableCell>
                  <TableCell align="right">卖 IV</TableCell>
                  {controlled && <><TableCell>模式</TableCell>
                    <TableCell align="center">启停</TableCell></>}
                </TableRow>
              </TableHead>
              <TableBody>
                {strikes.map((row) => {
                  const callLeg = row.call && legs.get(row.call.instrumentId)
                  const putLeg = row.put && legs.get(row.put.instrumentId)
                  const offset = frameOffset(row.strike)
                  return (
                    <StrikeTableRow key={row.strike} strike={row.strike} call={row.call} put={row.put}
                      callLeg={callLeg} putLeg={putLeg}
                      callCross={crossOf(row.call)} putCross={crossOf(row.put)}
                      offset={offset} draftOffset={draft ? offsetOf(draft, row.strike) : offset}
                      previewing={previewing} controlled={controlled} scale={rowScale}
                      atTheMoney={row.strike === atmStrike} rowRef={row.strike === (focus ?? atmStrike) ? atmRow : undefined}
                      inSelection={selection != null && row.strike >= selection[0] && row.strike <= selection[1]}
                      pendingNow={callLeg?.pending || putLeg?.pending ? now : 0}
                      onMode={setMode} onPick={pickStrike} onDetail={setDetailStrike} onOffset={setStrikeOffset} />
                  )
                })}
              </TableBody>
            </Table></ClockContext.Provider>
          </TableContainer>
        </CardContent>
      </Card>
      </div>

      <Box sx={{ display: 'grid', gap: 2, mt: 2, alignItems: 'start',
        gridTemplateColumns: { xs: 'minmax(0,1fr)', lg: controlled ? 'minmax(0,1fr) minmax(0,1fr)' : 'minmax(0,1fr)' } }}>
        <AdjustHistoryCard history={adjust.history} loadValues={adjust.values}
          onRestore={restore} />
        {controlled && (
          <ReceiptCard history={legControls.history} filter={receiptFilter} onFilter={setReceiptFilter}
            applied={legControls.state?.appliedRevision ?? 0} reportedAt={legControls.state?.reportedAt ?? null} />
        )}
      </Box>
      <LegDetailDialog strike={detailStrike ?? 0} legs={detailLegs} open={detailStrike != null}
        onClose={() => setDetailStrike(null)} onSubmit={submit} />

      <Divider sx={{ my: 2 }} />
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ mb: 1 }}>
        <Box>
          <Typography variant="caption" color="text.secondary">行情连接</Typography>
          <Typography variant="body2">
            {chain.feed.state} · 第 {chain.feed.sessions} 次会话
            {chain.feed.lastError ? ` · ${chain.feed.lastError}` : ''}
          </Typography>
        </Box>
        <Box>
          <Typography variant="caption" color="text.secondary">首屏快照</Typography>
          <Typography variant="body2">
            {chain.bootstrap.atMs == null ? '无' : `${new Date(chain.bootstrap.atMs).toLocaleTimeString('zh-CN', { hour12: false })} · ${chain.bootstrap.millis}ms`}
            {` · Redis ${chain.bootstrap.redisContracts} 张`}
            {chain.bootstrap.error ? ` · ${chain.bootstrap.error}` : ''}
          </Typography>
        </Box>
        <Box>
          <Typography variant="caption" color="text.secondary">首屏比对</Typography>
          <Typography variant="body2">
            以 Redis 为准 {chain.bootstrap.redisKept} · 推送更新 {chain.bootstrap.feedNewer}
            {' · '}一致 {chain.bootstrap.sameBook} · 仅推送 {chain.bootstrap.onlyFeed}
          </Typography>
        </Box>
      </Stack>
    </Box>
  )
}
