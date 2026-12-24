import { memo, useEffect, useState } from 'react'
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle,
  Menu, MenuItem, Select, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField,
  Tooltip, Typography,
} from '@mui/material'
import PlayArrowIcon from '@mui/icons-material/PlayArrow'
import PauseIcon from '@mui/icons-material/Pause'
import { deskPalette } from '../vol-desk/theme'
import { positionColor, signed } from './StressPanel'
import {
  LEG_BLOCK_LABELS, LEG_MODE_LABELS, receiptStage,
  type LegControlChange, type LegControlHistory, type LegControlRow, type LegMode, type LegStatus,
} from './legControls'

/** Seconds after which an unapplied control is shown as overdue; the control plane alerts at 15 s. */
export const RECEIPT_TIMEOUT_S = 15

export type LegView = {
  orders?: import('./legControls').DeskOrder[]
  instrumentId: string
  control: LegControlRow | null
  status: LegStatus | null
  /** stored revision is ahead of what the strategy applied */
  pending: boolean
  pendingSince: number | null
  /** the latest history row of this contract, for rejected / timed-out marks */
  last: LegControlHistory | null
}

const MODES: LegMode[] = ['ACTIVE', 'CLOSE_ONLY', 'HALT', 'FLATTEN']

export function changeOf(view: LegView, mode: LegMode): LegControlChange {
  return {
    instrumentId: view.instrumentId,
    mode,
    maxLots: view.control?.maxLots ?? null,
    lotQty: view.control?.lotQty ?? null,
    thetaMult: view.control?.thetaMult ?? 1,
  }
}

function modeOf(view: LegView): LegMode {
  return view.control?.mode ?? 'ACTIVE'
}

/**
 * Start/stop and mode of one option sub-strategy, as two table cells. While a change waits for the strategy's receipt the row is locked:
 * one command at a time per contract, never a burst that overwrites itself.
 */
export const LegCells = memo(function LegCells({ view, now, disabled, onChange, mirror }: {
  view: LegView
  now: number
  disabled: boolean
  onChange: (view: LegView, mode: LegMode) => void
  /** put side: mode first, so the buttons sit at the row's ends */
  mirror?: boolean
}) {
  const mode = modeOf(view)
  const stage = view.last && view.last.revision === view.control?.revision ? receiptStage(view.last) : null
  const waited = view.pendingSince == null ? 0 : Math.max(0, Math.floor((now - view.pendingSince) / 1000))
  const rejected = stage === 'REJECTED'
  const overdue = view.pending && (stage === 'TIMEOUT' || waited >= RECEIPT_TIMEOUT_S)
  const locked = disabled || (view.pending && !overdue && !rejected)
  const [anchor, setAnchor] = useState<HTMLButtonElement | null>(null)
  const running = mode === 'ACTIVE'

  const button = (
    <TableCell padding="none" align="center" sx={{ width: 34 }}>
      {view.pending && !overdue && !rejected ? (
        <Typography data-testid={`leg-pending-${view.instrumentId}`}
          sx={{ fontSize: 11, color: deskPalette.warn, whiteSpace: 'nowrap' }}>待生效 {waited}s</Typography>
      ) : (
        <button type="button" className="leg-toggle" disabled={locked}
          title={running ? '停止（不再开平，已有仓位继续对冲）' : '启动（开平）'}
          aria-label={running ? '停止' : '启动'} data-testid={`leg-toggle-${view.instrumentId}`}
          onClick={() => onChange(view, running ? 'HALT' : 'ACTIVE')}
          style={{ color: running ? deskPalette.sell : deskPalette.buy }}>
          {running ? <PauseIcon fontSize="inherit" /> : <PlayArrowIcon fontSize="inherit" />}
        </button>
      )}
    </TableCell>
  )
  const select = (
    <TableCell padding="none" sx={{ width: 74 }}>
      <button type="button" className="leg-mode" disabled={locked}
        aria-haspopup="menu" aria-expanded={!!anchor} data-testid={`leg-mode-${view.instrumentId}`}
        title={rejected ? `被拒：${view.last?.rejectedReason}` : overdue ? '策略未在 15 秒内确认，已告警'
        : view.status?.block ? (LEG_BLOCK_LABELS[view.status.block] ?? view.status.block) : ''}
        onClick={event => setAnchor(event.currentTarget)}
        style={{
          borderColor: rejected || overdue ? deskPalette.sell : view.pending ? deskPalette.ask : 'transparent',
          color: mode === 'ACTIVE' ? deskPalette.text : mode === 'CLOSE_ONLY' ? deskPalette.warn : deskPalette.sell,
        }}>
        {LEG_MODE_LABELS[mode]}　▾
      </button>
      {anchor && <Menu open anchorEl={anchor} onClose={() => setAnchor(null)}>
        {MODES.map(item => <MenuItem key={item} selected={item === mode} disabled={locked}
          onClick={() => {
            setAnchor(null)
            if (item !== mode) onChange(view, item)
          }} sx={{ fontSize: 13 }}>{LEG_MODE_LABELS[item]}</MenuItem>)}
      </Menu>}
    </TableCell>
  )
  return mirror ? <>{select}{button}</> : <>{button}{select}</>
})

/** The strategy's net position in one contract, right beside the strike; empty when flat. */
export function PositionCell({ view }: { view: LegView | undefined }) {
  const position = view?.status?.position ?? 0
  return (
    <TableCell align="center" data-testid={view ? `position-${view.instrumentId}` : undefined}
      sx={{ width: 44, px: 0.5, fontVariantNumeric: 'tabular-nums', fontWeight: 700, fontSize: 14,
        color: positionColor(position) }}>
      {position === 0 ? '' : signed(position)}
    </TableCell>
  )
}

/** Lots and band of both legs of one strike; mode too. Applies as one revision. */
export function LegDetailDialog({ strike, legs, open, onClose, onSubmit }: {
  strike: number
  legs: LegView[]
  open: boolean
  onClose: () => void
  onSubmit: (changes: LegControlChange[]) => Promise<void>
}) {
  const [drafts, setDrafts] = useState<LegControlChange[]>([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  useEffect(() => {
    if (open) {
      setDrafts(legs.map((leg) => changeOf(leg, modeOf(leg))))
      setError('')
    }
  }, [open, legs])

  const update = (index: number, patch: Partial<LegControlChange>) =>
    setDrafts((current) => current.map((row, i) => (i === index ? { ...row, ...patch } : row)))
  const number = (text: string) => (text.trim() === '' ? null : Number(text))

  const apply = async () => {
    for (const row of drafts) {
      if (row.maxLots != null && !(Number.isInteger(row.maxLots) && row.maxLots >= 0 && row.maxLots <= 1000)) {
        setError(`${row.instrumentId} 最多手数应为 0–1000 的整数`); return
      }
      if (row.lotQty != null && !(Number.isInteger(row.lotQty) && row.lotQty >= 1 && row.lotQty <= 1000)) {
        setError(`${row.instrumentId} 每次手数应为 1–1000 的整数`); return
      }
      if (!(row.thetaMult > 0 && row.thetaMult <= 10)) {
        setError(`${row.instrumentId} 带宽乘数应在 (0, 10] 之间`); return
      }
    }
    setBusy(true)
    try {
      await onSubmit(drafts)
      onClose()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '提交失败')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog open={open} onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>行权价 {strike} · 子策略设置</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          手数留空表示沿用策略版本的设置。带宽乘数只放大开仓门槛（大于 1 更难触发），平仓不受影响。
          设置跨日、重启都保留，直到人工改回。
        </Typography>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>合约</TableCell><TableCell>模式</TableCell><TableCell>最多手数</TableCell>
              <TableCell>每次手数</TableCell><TableCell>带宽乘数</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {drafts.map((row, index) => (
              <TableRow key={row.instrumentId}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{row.instrumentId}</TableCell>
                <TableCell>
                  <Select size="small" value={row.mode} onChange={(e) => update(index, { mode: e.target.value as LegMode })}>
                    {MODES.map((item) => <MenuItem key={item} value={item}>{LEG_MODE_LABELS[item]}</MenuItem>)}
                  </Select>
                </TableCell>
                <TableCell>
                  <TextField size="small" type="number" placeholder="版本默认" value={row.maxLots ?? ''}
                    onChange={(e) => update(index, { maxLots: number(e.target.value) })} sx={{ width: 110 }} />
                </TableCell>
                <TableCell>
                  <TextField size="small" type="number" placeholder="版本默认" value={row.lotQty ?? ''}
                    onChange={(e) => update(index, { lotQty: number(e.target.value) })} sx={{ width: 110 }} />
                </TableCell>
                <TableCell>
                  <TextField size="small" type="number" inputProps={{ step: 0.1 }} value={row.thetaMult}
                    onChange={(e) => update(index, { thetaMult: Number(e.target.value) })} sx={{ width: 100 }} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>取消</Button>
        <Button variant="contained" disabled={busy} onClick={apply}>确认应用</Button>
      </DialogActions>
    </Dialog>
  )
}

const STAGE_LABELS = {
  SUBMITTED: { text: '已提交', color: deskPalette.textSecondary },
  RECEIVED: { text: '策略收到', color: deskPalette.ask },
  APPLIED: { text: '已生效', color: deskPalette.buy },
  REJECTED: { text: '被拒', color: deskPalette.sell },
  TIMEOUT: { text: '超时', color: deskPalette.sell },
} as const

function hms(text: string | null) {
  if (!text) return '—'
  const date = new Date(text)
  return Number.isNaN(date.getTime()) ? text : date.toLocaleTimeString('zh-CN', { hour12: false })
}

function describe(value: Partial<LegControlRow> | null) {
  if (!value) return '默认'
  const parts = [LEG_MODE_LABELS[value.mode as LegMode] ?? String(value.mode)]
  if (value.maxLots != null) parts.push(`上限 ${value.maxLots}`)
  if (value.lotQty != null) parts.push(`每次 ${value.lotQty}`)
  if (value.thetaMult != null && value.thetaMult !== 1) parts.push(`带宽×${value.thetaMult}`)
  return parts.join(' · ')
}

/**
 * Every control command of the strategy and how far it got: stored, fetched by
 * the strategy, applied; or rejected / not confirmed in time. Kept in the
 * database, so this is also the history of who changed what and why.
 */
export const ReceiptCard = memo(function ReceiptCard({ history, filter, onFilter, applied, reportedAt }: {
  history: LegControlHistory[]
  filter: string
  onFilter: (value: string) => void
  applied: number
  reportedAt: string | null
}) {
  const rows = filter ? history.filter((row) => row.instrumentId.includes(filter) || row.operator.includes(filter))
    : history
  return (
    <Card variant="outlined" sx={{ borderColor: deskPalette.border, minWidth: 0 }} data-testid="leg-receipts">
      <CardContent>
        <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>指令回执</Typography>
          <Chip size="small" variant="outlined" label={`策略已生效 rev ${applied}`} />
          <Typography variant="caption" color="text.secondary">策略最近回报 {hms(reportedAt)}</Typography>
          <Box sx={{ flex: 1 }} />
          <TextField size="small" placeholder="按合约或操作人筛选" value={filter}
            onChange={(event) => onFilter(event.target.value)} sx={{ width: 220 }} />
        </Stack>
        <Box sx={{ maxHeight: 260, overflow: 'auto' }}>
          <Table size="small" stickyHeader>
            <TableHead>
              <TableRow>
                <TableCell>rev</TableCell><TableCell>合约</TableCell><TableCell>改前</TableCell>
                <TableCell>改后</TableCell><TableCell>原因</TableCell><TableCell>操作人</TableCell>
                <TableCell>提交</TableCell><TableCell>收到</TableCell><TableCell>生效</TableCell>
                <TableCell>状态</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.length === 0 && (
                <TableRow><TableCell colSpan={10} align="center" sx={{ color: deskPalette.textSecondary }}>
                  还没有指令</TableCell></TableRow>
              )}
              {rows.map((row) => {
                const stage = STAGE_LABELS[receiptStage(row)]
                return (
                  <TableRow key={row.id}>
                    <TableCell>{row.revision}</TableCell>
                    <TableCell sx={{ fontFamily: 'monospace' }}>{row.instrumentId}</TableCell>
                    <TableCell>{describe(row.before)}</TableCell>
                    <TableCell>{describe(row.after)}</TableCell>
                    <TableCell sx={{ maxWidth: 200, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                      <Tooltip title={row.reason}><span>{row.reason}</span></Tooltip>
                    </TableCell>
                    <TableCell>{row.operator}</TableCell>
                    <TableCell>{hms(row.submittedAt)}</TableCell>
                    <TableCell>{hms(row.receivedAt)}</TableCell>
                    <TableCell>{hms(row.appliedAt)}</TableCell>
                    <TableCell>
                      <Tooltip title={row.rejectedReason ?? ''}>
                        <span style={{ color: stage.color, fontWeight: 600 }}>{stage.text}</span>
                      </Tooltip>
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </Box>
      </CardContent>
    </Card>
  )
})
