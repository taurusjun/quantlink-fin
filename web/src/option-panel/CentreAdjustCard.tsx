import { useMemo, useState } from 'react'
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle,
  FormControlLabel, MenuItem, Select, Slider, Stack, Table, TableBody, TableCell, TableContainer, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material'
import { deskPalette } from '../vol-desk/theme'
import {
  ADJUST_STAGE_LABELS, ADJUST_TIMEOUT_S, adjustStage, compact, CONFIRM_TWICE_OFFSET, MAX_OFFSET, offsetOf,
  type AdjustSubmit, type BatchParams, type CentreAdjustmentVersion, type ExpiryKind, type Offsets,
} from './centreAdjust'

export type Sliders = { atm: number; skew: number; curvature: number }
export const ZERO_SLIDERS: Sliders = { atm: 0, skew: 0, curvature: 0 }

type ExpiryChoice = 'TODAY' | 'DAY' | 'PERIOD'

const volPoints = (offset: number) => `${offset >= 0 ? '+' : ''}${(offset * 100).toFixed(2)}`

function dayOf(tradingDay: number | null) {
  if (tradingDay == null) return ''
  const text = String(tradingDay)
  return `${text.slice(0, 4)}-${text.slice(4, 6)}-${text.slice(6, 8)}`
}

/** The chain's adjustment status as one chip: how many strikes, which revision, whether in force. */
export function AdjustStatusChip({ current, frameRevision, now }: {
  current: CentreAdjustmentVersion | null
  frameRevision: number | undefined
  now: number
}) {
  if (!current) return <Chip size="small" variant="outlined" data-testid="adjust-status" label="无微调" />
  const strikes = Object.keys(compact(current.offsets)).length
  const stage = adjustStage(current)
  const waited = current.submittedAt ? Math.max(0, Math.floor((now - Date.parse(current.submittedAt)) / 1000)) : 0
  const stageText = stage === 'SUBMITTED' ? `待生效 ${waited}s` : ADJUST_STAGE_LABELS[stage]
  const tone = stage === 'TIMEOUT' ? deskPalette.sell : stage === 'SUBMITTED' ? deskPalette.warn
    : stage === 'EXPIRED' ? deskPalette.textSecondary : deskPalette.buy
  const inFrame = frameRevision === current.revision
  return (
    <Chip size="small" variant="outlined" data-testid="adjust-status"
      title={inFrame ? '中枢帧已带上这个版本' : '中枢帧尚未带上这个版本'}
      label={`${strikes === 0 ? '无微调' : `微调 ${strikes} 处`} · rev ${current.revision} · ${stageText}`}
      sx={{ color: tone, borderColor: tone, fontWeight: 700 }} />
  )
}

/**
 * docs/architecture/33 §5: the trader's side of a manual centre adjustment. Every change is a
 * preview first (amber on the chart and in the table); only "确认应用" stores a version, and the
 * centre service decides when it is in force.
 */
export function CentreAdjustCard({
  current, frameRevision, chainStrikes, forward, tradingDay, selection, sliders, onSliders, draft, previewing,
  onResetRange, onResetAll, onCancel, onSubmit, now,
}: {
  current: CentreAdjustmentVersion | null
  frameRevision: number | undefined
  chainStrikes: number[]
  forward: number | null
  tradingDay: number | null
  selection: [number, number] | null
  sliders: Sliders
  onSliders: (next: Sliders) => void
  /** The full offsets the preview shows; null when nothing is being previewed. */
  draft: Offsets | null
  previewing: boolean
  onResetRange: () => void
  onResetAll: () => void
  onCancel: () => void
  onSubmit: (change: AdjustSubmit) => Promise<void>
  now: number
}) {
  const [expiry, setExpiry] = useState<ExpiryChoice>('TODAY')
  const [day, setDay] = useState('')
  const [reason, setReason] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [twice, setTwice] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const base = current?.offsets ?? {}
  const changes = useMemo(() => {
    if (!draft) return []
    const keys = new Set([...Object.keys(compact(base)), ...Object.keys(compact(draft))])
    return [...keys].map(Number).sort((a, b) => a - b)
      .map((strike) => ({ strike, before: offsetOf(base, strike), after: offsetOf(draft, strike) }))
      .filter((row) => Math.abs(row.after - row.before) >= 5e-7)
  }, [draft, base])
  const tooLarge = draft ? Object.entries(draft).filter(([, value]) => Math.abs(value) > MAX_OFFSET + 1e-9) : []
  const large = draft ? Object.values(draft).some((value) => Math.abs(value) > CONFIRM_TWICE_OFFSET + 1e-9) : false
  const selected = selection
    ? chainStrikes.filter((strike) => strike >= selection[0] && strike <= selection[1]) : []

  const expiryKind: ExpiryKind = expiry === 'PERIOD' ? 'PERIOD' : 'DAY_CLOSE'
  const expiryDay = expiry === 'PERIOD' ? null : expiry === 'TODAY' ? dayOf(tradingDay) : day

  const open = () => {
    setError('')
    if (!reason.trim()) { setError('请填写原因'); return }
    if (expiryKind === 'DAY_CLOSE' && !/^\d{4}-\d{2}-\d{2}$/.test(expiryDay ?? '')) {
      setError('请指定失效的交易日'); return
    }
    setTwice(false)
    setConfirming(true)
  }

  const confirm = async () => {
    if (!draft) return
    setBusy(true)
    setError('')
    try {
      const batch: (BatchParams & Record<string, unknown>) | null = selection && forward
        && (sliders.atm !== 0 || sliders.skew !== 0 || sliders.curvature !== 0)
        ? { ...sliders, forward, from: selection[0], to: selection[1] } : null
      await onSubmit({ offsets: compact(draft), batch, expiryKind, expiryDay, reason: reason.trim() })
      setConfirming(false)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '提交失败')
    } finally {
      setBusy(false)
    }
  }

  const slider = (label: string, key: keyof Sliders, unit: string) => (
    <Stack direction="row" spacing={1.5} alignItems="center">
      <Typography variant="caption" sx={{ width: 64, color: deskPalette.textSecondary }}>{label}</Typography>
      <Slider size="small" min={-3} max={3} step={0.1} value={sliders[key]} disabled={!selection}
        data-testid={`adjust-${key}`}
        onChange={(_, value) => onSliders({ ...sliders, [key]: value as number })}
        sx={{ color: deskPalette.ask, flex: 1 }} />
      <Typography variant="caption" sx={{ width: 56, textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}>
        {sliders[key].toFixed(1)}{unit}
      </Typography>
    </Stack>
  )

  return (
    <Card variant="outlined" data-testid="centre-adjust" sx={{ borderColor: previewing ? deskPalette.ask : deskPalette.border }}>
      <CardContent>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="subtitle2" sx={{ fontWeight: 700 }}>中枢微调</Typography>
          <Box sx={{ flex: 1 }} />
          <AdjustStatusChip current={current} frameRevision={frameRevision} now={now} />
        </Stack>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="body2" data-testid="adjust-selection" sx={{ flex: 1 }}>
            {selection
              ? `选中 ${selection[0]}${selection[1] !== selection[0] ? `–${selection[1]}` : ''}（${selected.length} 档）· 叠加在现有偏移上`
              : '点图上的点或表里的行权价选择，Shift 再点选区间'}
          </Typography>
          <Button size="small" variant="outlined" disabled={!selection} onClick={onResetRange}
            data-testid="adjust-reset-range">重置选中区间</Button>
          <Button size="small" variant="outlined" onClick={onResetAll}
            data-testid="adjust-reset-all">全部重置</Button>
        </Stack>
        {slider('ATM 偏移', 'atm', ' vol')}
        {slider('偏度', 'skew', '')}
        {slider('曲率', 'curvature', '')}
        <Typography variant="caption" display="block" color="text.secondary" sx={{ mb: 1 }}>
          每档偏移 = ATM 偏移 + 偏度·x + 曲率·x²，x = ln(K/F) ÷ 10%，确认时按当时的 F 逐档算好存下。
          表里单档的偏移框也可直接改，同样先进预览。
        </Typography>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="caption" color="text.secondary">失效</Typography>
          <Select size="small" value={expiry} data-testid="adjust-expiry"
            onChange={(event) => setExpiry(event.target.value as ExpiryChoice)} sx={{ minWidth: 200 }}>
            <MenuItem value="TODAY">今日收盘（{dayOf(tradingDay) || '—'}）</MenuItem>
            <MenuItem value="DAY">指定交易日收盘</MenuItem>
            <MenuItem value="PERIOD">本期有效（到期自动结束）</MenuItem>
          </Select>
          {expiry === 'DAY' && (
            <TextField size="small" type="date" value={day} onChange={(event) => setDay(event.target.value)}
              inputProps={{ 'data-testid': 'adjust-expiry-day' }} />
          )}
        </Stack>
        <TextField size="small" fullWidth label="原因（必填，记入历史）" value={reason}
          inputProps={{ 'data-testid': 'adjust-reason', maxLength: 500 }}
          onChange={(event) => setReason(event.target.value)} sx={{ mb: 1 }} />
        {previewing && (
          <Typography variant="caption" display="block" data-testid="adjust-summary"
            sx={{ color: tooLarge.length > 0 ? deskPalette.sell : deskPalette.ask, mb: 1 }}>
            {tooLarge.length > 0
              ? `${tooLarge.map(([strike]) => strike).join('、')} 的偏移超过 ±3 vol，不能确认`
              : changes.length === 0 ? '预览与已确认的版本相同' : `预览改动 ${changes.length} 档（琥珀色），确认前不生效`}
          </Typography>
        )}
        {error && <Alert severity="error" sx={{ mb: 1 }} onClose={() => setError('')}>{error}</Alert>}
        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button size="small" disabled={!previewing} onClick={onCancel} data-testid="adjust-cancel">取消预览</Button>
          <Button size="small" variant="contained" data-testid="adjust-apply"
            disabled={!previewing || changes.length === 0 || tooLarge.length > 0} onClick={open}>确认应用</Button>
        </Stack>
        <Typography variant="caption" display="block" color="text.secondary" sx={{ mt: 1 }}>
          重置 = 把偏移预览为 0（回到原始中枢），同样要确认才生效。只想让某档不交易用启停；只想更难触发用带宽乘数。
        </Typography>
      </CardContent>

      <Dialog open={confirming} onClose={() => !busy && setConfirming(false)} maxWidth="xs" fullWidth>
        <DialogTitle>确认中枢微调</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1 }}>
            {changes.length} 档改动，失效：{expiryKind === 'PERIOD' ? '本期有效' : `${expiryDay} 收盘`}。
            确认后由中枢服务带上新版本，{ADJUST_TIMEOUT_S} 秒内未生效会标为超时。
          </Typography>
          <TableContainer sx={{ maxHeight: 240 }}>
            <Table size="small" data-testid="adjust-confirm-table">
              <TableHead><TableRow><TableCell>行权价</TableCell><TableCell align="right">原偏移</TableCell>
                <TableCell align="right">新偏移（vol）</TableCell></TableRow></TableHead>
              <TableBody>
                {changes.map((row) => (
                  <TableRow key={row.strike}>
                    <TableCell>{row.strike}</TableCell>
                    <TableCell align="right">{volPoints(row.before)}</TableCell>
                    <TableCell align="right" sx={{ color: deskPalette.ask, fontWeight: 700 }}>{volPoints(row.after)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          {large && (
            <FormControlLabel sx={{ mt: 1 }}
              control={<Checkbox checked={twice} onChange={(event) => setTwice(event.target.checked)}
                inputProps={{ 'data-testid': 'adjust-twice' } as Record<string, string>} />}
              label="有偏移超过 1 vol，我已核对" />
          )}
          {error && <Alert severity="error" sx={{ mt: 1 }}>{error}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button disabled={busy} onClick={() => setConfirming(false)}>返回</Button>
          <Button variant="contained" data-testid="adjust-confirm" disabled={busy || (large && !twice)}
            onClick={confirm}>确认</Button>
        </DialogActions>
      </Dialog>
    </Card>
  )
}

/** Every version, newest first, with its receipt; "回到此版" loads one as a preview. */
export function AdjustHistoryCard({ history, onRestore }: {
  history: CentreAdjustmentVersion[]
  onRestore: (version: CentreAdjustmentVersion) => void
}) {
  return (
    <Card variant="outlined" sx={{ borderColor: deskPalette.border }}>
      <CardContent sx={{ p: 0, '&:last-child': { pb: 0 } }}>
        <Typography variant="subtitle2" sx={{ fontWeight: 700, px: 2, py: 1 }}>中枢微调历史</Typography>
        <TableContainer sx={{ maxHeight: 260 }}>
          <Table size="small" stickyHeader data-testid="adjust-history">
            <TableHead>
              <TableRow>
                <TableCell>rev</TableCell><TableCell>提交</TableCell><TableCell>操作人</TableCell>
                <TableCell align="right">档数</TableCell><TableCell>失效</TableCell><TableCell>原因</TableCell>
                <TableCell>状态</TableCell><TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {history.length === 0 && (
                <TableRow><TableCell colSpan={8} sx={{ color: deskPalette.textSecondary }}>还没有微调过</TableCell></TableRow>
              )}
              {history.map((version) => {
                const stage = adjustStage(version)
                return (
                  <TableRow key={version.revision} hover>
                    <TableCell>{version.revision}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      {version.submittedAt ? new Date(version.submittedAt).toLocaleString('zh-CN', { hour12: false }) : '—'}
                    </TableCell>
                    <TableCell>{version.operator}</TableCell>
                    <TableCell align="right">{Object.keys(compact(version.offsets)).length}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      {version.expiryKind === 'PERIOD' ? '本期' : version.expiryDay}
                    </TableCell>
                    <TableCell sx={{ maxWidth: 140, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                      title={version.reason}>{version.reason}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap', fontWeight: 600,
                      color: stage === 'TIMEOUT' ? deskPalette.sell : stage === 'SUBMITTED' ? deskPalette.warn
                        : stage === 'APPLIED' ? deskPalette.buy : deskPalette.textSecondary }}>
                      {ADJUST_STAGE_LABELS[stage]}
                    </TableCell>
                    <TableCell>
                      <Button size="small" data-testid={`adjust-restore-${version.revision}`}
                        onClick={() => onRestore(version)}>回到此版</Button>
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </TableContainer>
      </CardContent>
    </Card>
  )
}
