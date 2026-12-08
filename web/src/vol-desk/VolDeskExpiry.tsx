import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router-dom'
import {
  Alert, Box, Button, Card, CardContent, Chip, CircularProgress, Dialog, DialogActions,
  DialogContent, DialogTitle, Divider, MenuItem, Stack, Tab, Table, TableBody,
  TableCell, TableHead, TableRow, Tabs, TextField, Tooltip, Typography,
} from '@mui/material'
import { useConfirm } from '../components/ConfirmDialog'
import VolCurveChart from './VolCurveChart'
import {
  discardDraft, fetchDetail, previewTicket, publishDraft, resetModel, saveDraft, submitTicket,
} from './api'
import { deskPalette } from './theme'
import { useDraftPreview, useExpiryLive, useStrategyLive } from './useCarryState'
import { blockReasonLabel } from './VolDeskOverview'
import type {
  ContractSnapshot, DeskDetail, DeskDraft, DraftBody, ExpirySnapshot, TicketPreview,
} from './types'

const number = (value: number | null | undefined, digits = 2) =>
  value == null || !Number.isFinite(value) ? '—' : value.toFixed(digits)

const money = (value: number | null | undefined) =>
  value == null || !Number.isFinite(value) ? '—' : value.toFixed(1)

const volPt = (value: number | null | undefined, signed = false) => {
  if (value == null || !Number.isFinite(value)) return '—'
  const text = `${Math.abs(value).toFixed(2)} vol pt`
  return value < 0 ? `−${text}` : signed ? `+${text}` : text
}

const quote = (bid: number | null | undefined, ask: number | null | undefined,
               bidQty?: number | null, askQty?: number | null) =>
  bid == null && ask == null ? '—'
    : `${money(bid)}${bidQty != null ? `×${bidQty}` : ''} / ${money(ask)}${askQty != null ? `×${askQty}` : ''}`

const age = (value: number | null | undefined) =>
  value == null ? '—' : value < 1000 ? `${Math.round(value)}ms` : `${Math.round(value / 1000)}s`

type DraftState = {
  pivotShiftVolPt: string
  contracts: Record<string, { thetaVolPt: string; bandWidthMult: string }>
}

function draftToState(draft: DeskDraft | null, expiry: ExpirySnapshot | null): DraftState {
  const contracts: DraftState['contracts'] = {}
  for (const contract of expiry?.contracts ?? []) {
    const override = draft?.contracts?.[contract.instrumentId]
    contracts[contract.instrumentId] = {
      thetaVolPt: override?.thetaVolPt != null ? String(override.thetaVolPt) : '',
      bandWidthMult: override?.bandWidthMult != null ? String(override.bandWidthMult) : '',
    }
  }
  return {
    pivotShiftVolPt: draft ? String(draft.pivotShiftVolPt) : '0',
    contracts,
  }
}

function stateToBody(state: DraftState): DraftBody {
  const contracts: DraftBody['contracts'] = {}
  for (const [instrumentId, value] of Object.entries(state.contracts)) {
    const node: { thetaVolPt?: number; bandWidthMult?: number } = {}
    if (value.thetaVolPt.trim() !== '' && Number.isFinite(Number(value.thetaVolPt))) {
      node.thetaVolPt = Number(value.thetaVolPt)
    }
    if (value.bandWidthMult.trim() !== '' && Number.isFinite(Number(value.bandWidthMult))) {
      node.bandWidthMult = Number(value.bandWidthMult)
    }
    if (Object.keys(node).length) contracts[instrumentId] = node
  }
  const pivot = Number(state.pivotShiftVolPt)
  return { pivotShiftVolPt: Number.isFinite(pivot) ? pivot : 0, contracts }
}

function initialDraftVersion(detail: DeskDetail | null) {
  return detail?.draft?.draftHash ?? null
}

export default function VolDeskExpiry() {
  const navigate = useNavigate()
  const params = useParams<{ strategyId: string; expiry: string }>()
  const [search] = useSearchParams()
  const confirm = useConfirm()
  const strategyId = params.strategyId ?? ''
  const expiry = Number(params.expiry)

  const [detail, setDetail] = useState<DeskDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [draft, setDraft] = useState<DraftState | null>(null)
  const [dirty, setDirty] = useState(false)
  const [selected, setSelected] = useState<string>(search.get('contract') ?? '')
  const [tab, setTab] = useState(0)
  const [ticket, setTicket] = useState<TicketPreview | null>(null)
  const [ticketBusy, setTicketBusy] = useState(false)
  const [price, setPrice] = useState('')
  const [qty, setQty] = useState('1')
  const [tif, setTif] = useState('IOC')

  const live = useStrategyLive(strategyId)
  const liveView = useExpiryLive(strategyId, expiry, detail?.expiry ?? null,
    detail?.stale ?? true)
  const current = liveView.expiry
  const preview = useDraftPreview(live, expiry, detail?.draft?.draftHash)
  const baseDraftVersion = useRef<string | null>(null)

  const load = useCallback(() => {
    if (!strategyId || !Number.isFinite(expiry)) return
    setLoading(true)
    setError('')
    fetchDetail(strategyId, expiry)
      .then((next) => {
        setDetail(next)
        // A page never inherits the previous expiry's editable draft: reset the
        // editor to the saved draft (or the effective parameters).
        baseDraftVersion.current = initialDraftVersion(next)
        setDraft(draftToState(next.draft, next.expiry))
        setDirty(false)
      })
      .catch((ex) => setError(ex instanceof Error ? ex.message : '到期月加载失败'))
      .finally(() => setLoading(false))
  }, [strategyId, expiry])

  useEffect(() => { load() }, [load])

  // A snapshot that arrives over the socket may contain the first view of an
  // expiry the HTTP call did not have yet; seed the editor once.
  useEffect(() => {
    if (draft || !current) return
    setDraft(draftToState(detail?.draft ?? null, current))
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [current])

  const chosen = useMemo<ContractSnapshot | null>(() => {
    if (!current) return null
    return current.contracts.find((row) => row.instrumentId === selected)
      ?? current.contracts.find((row) => row.opportunity != null)
      ?? current.contracts[Math.floor(current.contracts.length / 2)]
      ?? null
  }, [current, selected])

  const months = useMemo(() => {
    const rows = live?.state.expiries?.map((row) => row.expiry) ?? []
    if (rows.length) return rows
    return detail ? [detail.expiry?.expiry ?? expiry] : [expiry]
  }, [live, detail, expiry])

  const opposite = months.filter((value) => value !== expiry)

  const applyDraft = async () => {
    if (!draft) return
    setBusy(true)
    setError('')
    try {
      const result = await saveDraft(strategyId, expiry, stateToBody(draft))
      setDetail((currentDetail) => currentDetail
        ? { ...currentDetail, draft: result.draft } : currentDetail)
      setDirty(false)
      setMessage('草稿已保存，运行体将在下一次快照中给出影响预览；发布只更新参数，不直接报单。')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '保存草稿失败')
    } finally {
      setBusy(false)
    }
  }

  const discard = async () => {
    setBusy(true)
    try {
      await discardDraft(strategyId, expiry)
      baseDraftVersion.current = null
      setDetail((currentDetail) => currentDetail
        ? { ...currentDetail, draft: null, preview: null } : currentDetail)
      setDraft(draftToState(null, current))
      setDirty(false)
      setMessage('已丢弃草稿，编辑器回到生效参数。')
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '丢弃草稿失败')
    } finally {
      setBusy(false)
    }
  }

  const publish = async () => {
    if (!detail?.draft) return
    const ok = await confirm({
      title: '发布草稿',
      message: `发布 ${detail?.strategy.product ?? ''} ${expiry} 的新参数版本？发布只更新参数，不会直接报单。`,
      confirmLabel: '发布',
    })
    if (!ok) return
    setBusy(true)
    try {
      const result = await publishDraft(strategyId, expiry, detail.draft.draftHash,
        detail.strategy.currentVersion)
      setMessage(`已发布版本 ${result.version}；运行体将在 5 秒内热加载。`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '发布失败')
    } finally {
      setBusy(false)
    }
  }

  const restore = async () => {
    const ok = await confirm({
      title: '恢复模型',
      message: `清除 ${expiry} 的全部覆盖（中枢偏移与合约 θ / 带宽倍率），回到模型曲线？`,
      confirmLabel: '恢复模型',
      danger: true,
    })
    if (!ok) return
    setBusy(true)
    try {
      const result = await resetModel(strategyId, expiry, detail?.strategy.currentVersion ?? '')
      setMessage(`已恢复模型并生成版本 ${result.version}。`)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '恢复模型失败')
    } finally {
      setBusy(false)
    }
  }

  const openTicket = (contract: ContractSnapshot) => {
    setSelected(contract.instrumentId)
    const buy = contract.opportunity === 'BUY'
    setPrice(String(buy ? contract.ask ?? '' : contract.bid ?? ''))
    setQty('1')
    setTif('IOC')
    setTicket(null)
  }

  const runPreview = async () => {
    if (!chosen || !current) return
    const buy = chosen.opportunity === 'BUY'
    setTicketBusy(true)
    setError('')
    try {
      const result = await previewTicket(strategyId, expiry, {
        instrumentId: chosen.instrumentId,
        side: buy ? 'B' : 'S',
        price: Number(price),
        qty: Number(qty),
        timeInForce: tif,
        expectedVersion: liveView.version ?? detail?.strategy.version ?? '',
        reviewedMarketPrice: buy ? chosen.ask : chosen.bid,
      })
      setTicket(result)
      if (!result.ok) setError(`${result.code}：${result.message}`)
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '复核失败')
      setTicket(null)
    } finally {
      setTicketBusy(false)
    }
  }

  const submit = async () => {
    if (!chosen || !ticket?.ok) return
    const buy = chosen.opportunity === 'BUY'
    setTicketBusy(true)
    try {
      const result = await submitTicket(strategyId, expiry, {
        instrumentId: chosen.instrumentId,
        side: buy ? 'B' : 'S',
        price: Number(price),
        qty: Number(qty),
        timeInForce: tif,
        expectedVersion: liveView.version ?? '',
        reviewedMarketPrice: buy ? chosen.ask : chosen.bid,
      })
      setMessage(`票据已提交：${result.clientOrderId} ${result.status}`)
      setTicket(null)
      await load()
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : '下单失败')
    } finally {
      setTicketBusy(false)
    }
  }

  if (loading && !detail) {
    return <Stack alignItems="center" sx={{ py: 10 }} data-testid="vol-desk-expiry-loading">
      <CircularProgress size={28} />
    </Stack>
  }

  if (!current) {
    return (
      <Box data-testid="vol-desk-expiry">
        <Alert severity="error">{error || '运行体尚未上报该到期月。'}</Alert>
        <Button sx={{ mt: 2 }} onClick={() => navigate('/vol-desk')}>返回总览</Button>
      </Box>
    )
  }

  const stale = liveView.stale
  const liveAge = liveView.ageMs

  return (
    <Box data-testid="vol-desk-expiry">
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
        <Typography variant="caption" color="text.secondary">工作台 / 总览 /</Typography>
        <Typography variant="caption" fontWeight={700}>
          {detail?.strategy.product} {detail?.strategy.productName}
        </Typography>
      </Stack>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between"
        alignItems={{ xs: 'stretch', md: 'flex-start' }} spacing={2}>
        <Box>
          <Typography variant="h4" data-testid="vol-desk-title">
            {detail?.strategy.product} {detail?.strategy.productName} / {expiry}
          </Typography>
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1.5 }} flexWrap="wrap"
            useFlexGap>
            <Chip size="small" label={`${expiry} · 当前`}
              sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark,
                fontWeight: 700 }} />
            {opposite.map((value) => (
              <Chip key={value} size="small" variant="outlined" clickable
                label={String(value)} onClick={() => navigate(`/vol-desk/${strategyId}/${value}`)} />
            ))}
            <Typography variant="body2" color="text.secondary" sx={{ ml: 1 }}>
              标的 {current.underlyingId} | F mid {number(current.forwardMid, 1)}
              {' | '}行情 {current.marketStatus === 'OK' ? '正常' : current.marketStatus}
              {' | '}生效版本 {liveView.version ?? detail?.strategy.version ?? '—'}
            </Typography>
          </Stack>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center">
          <Chip size="small"
            label={liveView.mode === 'AUTO_QUOTE' ? '自动报价 · 已启用'
              : `待确认 · 未启用自动下单（${expiry} 覆盖）`}
            sx={{ bgcolor: liveView.mode === 'AUTO_QUOTE' ? deskPalette.buySoft : '#eef1f5',
              color: liveView.mode === 'AUTO_QUOTE' ? deskPalette.buy : deskPalette.textSecondary }} />
          <Chip size="small" variant="outlined"
            color={stale ? 'warning' : 'success'}
            label={liveAge == null ? 'HTTP 快照' : `运行体 ${age(liveAge)}`} />
          <Chip size="small" label="02 / 02"
            sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark }} />
        </Stack>
      </Stack>

      {error && <Alert severity="error" sx={{ mt: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {message && (
        <Alert severity="success" sx={{ mt: 2 }} onClose={() => setMessage('')}>{message}</Alert>
      )}
      {current.openState === 'BLOCKED' && (
        <Alert severity="warning" sx={{ mt: 2 }} data-testid="vol-desk-blocked">
          该到期月禁开仓：{blockReasonLabel(current.blockReasons)}。减仓与对冲仍可独立执行。
        </Alert>
      )}

      <Box sx={{ display: 'grid', gap: 20, mt: 2,
        gridTemplateColumns: { xs: '1fr', xl: 'minmax(0, 1.55fr) minmax(0, 1fr)' } }}>
        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}>
          <CardContent sx={{ pb: 0 }}>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="h6" sx={{ fontSize: 22 }}>交易中枢与市场 IV</Typography>
              <Chip size="small" label="模型 / 生效 / 草稿"
                sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark }} />
            </Stack>
            <VolCurveChart expiry={current} draftGrid={preview?.gridEffective ?? null}
              height={320} testId="vol-desk-curve" />
          </CardContent>
        </Card>

        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}
          data-testid="vol-desk-pivot">
          <CardContent>
            <Typography variant="h6" sx={{ fontSize: 20 }}>中枢偏移 · 月份级</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
              模型 ATM {volPt(current.model.atmVol)} {'→'} 生效 ATM {volPt(current.effectiveAtmVol)}
            </Typography>
            <Typography variant="h4" sx={{ fontSize: 30, mt: 1,
              color: current.pivotShiftVolPt === 0 ? deskPalette.text : deskPalette.primaryDark }}>
              当前 {volPt(current.pivotShiftVolPt, true)}
            </Typography>
            <Box sx={{ mt: 1.5, p: 1.5, border: `1px solid ${deskPalette.border}`,
              borderRadius: 2, bgcolor: '#fbfcfe' }}>
              <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                <Typography variant="body2" fontWeight={700}>草稿</Typography>
                <TextField size="small" label="中枢偏移 (vol pt)" value={draft?.pivotShiftVolPt ?? '0'}
                  onChange={(event) => {
                    setDirty(true)
                    setDraft((value) => value
                      ? { ...value, pivotShiftVolPt: event.target.value } : value)
                  }}
                  inputProps={{ 'data-testid': 'vol-desk-pivot-input' }}
                  sx={{ width: 190 }} />
                <Typography variant="caption" color="text.secondary">
                  {draft && Number(draft.pivotShiftVolPt) === current.pivotShiftVolPt
                    ? '（尚未生效）' : '（尚未生效）'}
                </Typography>
              </Stack>
            </Box>
            <Typography variant="body2" sx={{ mt: 1.5 }}>
              预览：{preview == null
                ? (detail?.draft ? '等待运行体下一次快照…' : '未保存草稿')
                : `${preview.movedCount} 张合约触发发价移动 ≥ 1 tick`}
            </Typography>
            {(preview?.movedContracts?.length ?? 0) > 0 && (
              <Typography variant="caption" color="text.secondary">
                {preview!.movedContracts.slice(0, 6).join('、')}
                {preview!.movedContracts.length > 6 ? ' …' : ''}
              </Typography>
            )}
            <Stack direction="row" spacing={1} sx={{ mt: 2 }} flexWrap="wrap" useFlexGap>
              <Button size="small" variant="outlined" disabled={busy || !draft}
                onClick={applyDraft}>预览影响</Button>
              <Button size="small" variant="contained" disabled={busy || !detail?.draft}
                onClick={publish}>发布草稿</Button>
              <Button size="small" disabled={busy} onClick={restore} color="error">恢复模型</Button>
              {detail?.draft && (
                <Button size="small" disabled={busy} onClick={discard}>丢弃草稿</Button>
              )}
            </Stack>
            <Typography variant="caption" color="text.secondary" sx={{ mt: 1.5, display: 'block' }}>
              发布只更新参数，不直接报单。
              {dirty ? ' · 草稿未保存' : ''}
            </Typography>
          </CardContent>
        </Card>

        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}>
          <CardContent sx={{ pb: 1 }}>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="h6" sx={{ fontSize: 20 }}>期权链 · 当前机会</Typography>
              <Chip size="small" label="切换 Call / Put 镜像"
                sx={{ bgcolor: deskPalette.primarySoft, color: deskPalette.primaryDark }} />
            </Stack>
          </CardContent>
          <Table size="small" data-testid="vol-desk-chain">
            <TableHead>
              <TableRow>
                <TableCell>合约</TableCell>
                <TableCell>市场 Bid / Ask</TableCell>
                <TableCell>生效理论</TableCell>
                <TableCell>买上限 / 卖下限</TableCell>
                <TableCell>带宽倍率</TableCell>
                <TableCell>我方委托</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {current.contracts.map((contract) => {
                const active = contract.instrumentId === chosen?.instrumentId
                return (
                  <TableRow key={contract.instrumentId} hover selected={active}
                    onClick={() => openTicket(contract)}
                    sx={{ cursor: 'pointer' }}>
                    <TableCell>
                      <Typography variant="body2" fontWeight={active ? 700 : 500}>
                        {contract.code}
                      </Typography>
                    </TableCell>
                    <TableCell>{quote(contract.bid, contract.ask,
                      contract.bidQty, contract.askQty)}</TableCell>
                    <TableCell>{money(contract.theo)}</TableCell>
                    <TableCell>{money(contract.buyCap)} / {money(contract.sellFloor)}</TableCell>
                    <TableCell sx={{ color: contract.bandWidthMult !== 1
                      ? deskPalette.primaryDark : undefined }}>
                      {contract.bandWidthMult.toFixed(2)}×{contract.bandWidthMult !== 1 ? ' 改' : ''}
                    </TableCell>
                    <TableCell>
                      {contract.ourBid == null && contract.ourAsk == null ? '—'
                        : contract.ourBid != null && contract.ourAsk != null
                          ? `${money(contract.ourBid)} × ${money(contract.ourAsk)}`
                          : contract.ourBid != null ? `买 ${money(contract.ourBid)}`
                            : `卖 ${money(contract.ourAsk)}`}
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
          {chosen && (
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', p: 2 }}>
              选中 {chosen.code}：基础 θ {volPt(chosen.baseThetaVolPt, true)} → 生效 θ{' '}
              {volPt(chosen.thetaVolPt, true)}；仅覆盖这一张合约。
            </Typography>
          )}
          <Box sx={{ p: 2 }}>
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
              <TextField size="small" label="合约级 θ 覆盖 (vol pt)"
                value={chosen ? draft?.contracts[chosen.instrumentId]?.thetaVolPt ?? '' : ''}
                onChange={(event) => {
                  if (!chosen) return
                  setDirty(true)
                  setDraft((value) => value ? {
                    ...value,
                    contracts: {
                      ...value.contracts,
                      [chosen.instrumentId]: {
                        ...value.contracts[chosen.instrumentId],
                        thetaVolPt: event.target.value,
                      },
                    },
                  } : value)
                }}
                inputProps={{ 'data-testid': 'vol-desk-theta-input' }}
                sx={{ width: 200 }} />
              <TextField size="small" label="带宽倍率" value={
                chosen ? draft?.contracts[chosen.instrumentId]?.bandWidthMult ?? '' : ''}
                onChange={(event) => {
                  if (!chosen) return
                  setDirty(true)
                  setDraft((value) => value ? {
                    ...value,
                    contracts: {
                      ...value.contracts,
                      [chosen.instrumentId]: {
                        ...value.contracts[chosen.instrumentId],
                        bandWidthMult: event.target.value,
                      },
                    },
                  } : value)
                }}
                inputProps={{ 'data-testid': 'vol-desk-mult-input' }}
                sx={{ width: 140 }} />
              <Typography variant="caption" color="text.secondary">
                倍率 &lt; 1 收窄（攻），&gt; 1 放宽（守）；留空表示不覆盖。
              </Typography>
            </Stack>
          </Box>
        </Card>

        <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3 }}
          data-testid="vol-desk-ticket">
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="h6" sx={{ fontSize: 20 }}>
                订单票据 · {chosen?.code ?? '—'}
              </Typography>
              {chosen?.opportunity && (
                <Chip size="small" label={chosen.opportunity === 'BUY' ? '买入候选' : '卖出候选'}
                  sx={{ bgcolor: chosen.opportunity === 'BUY' ? deskPalette.buySoft
                    : deskPalette.sellSoft,
                  color: chosen.opportunity === 'BUY' ? deskPalette.buy : deskPalette.sell }} />
              )}
            </Stack>
            {!chosen?.opportunity && (
              <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
                选中合约当前没有机会。机会必须通过行情检查（报价龄、双边、价差、IV、曲线与 Band）。
              </Typography>
            )}
            {chosen && (
              <Stack spacing={1.2} sx={{ mt: 1.5 }}>
                <Row label="市场" value={chosen.opportunity === 'BUY'
                  ? `Ask ${money(chosen.ask)} × ${chosen.askQty ?? '—'}`
                  : `Bid ${money(chosen.bid)} × ${chosen.bidQty ?? '—'}`} />
                <Stack direction="row" spacing={1}>
                  <TextField size="small" label="委托限价" value={price}
                    onChange={(event) => { setPrice(event.target.value); setTicket(null) }}
                    inputProps={{ 'data-testid': 'vol-desk-ticket-price' }} sx={{ flex: 1 }} />
                  <TextField size="small" label="数量" value={qty}
                    onChange={(event) => { setQty(event.target.value); setTicket(null) }}
                    sx={{ width: 100 }} />
                  <TextField select size="small" label="TIF" value={tif}
                    onChange={(event) => { setTif(event.target.value); setTicket(null) }}
                    sx={{ width: 110 }}>
                    <MenuItem value="IOC">IOC</MenuItem>
                    <MenuItem value="DAY">DAY</MenuItem>
                    <MenuItem value="FOK">FOK</MenuItem>
                  </TextField>
                </Stack>
                <Row label={chosen.opportunity === 'BUY' ? '策略限价上限' : '策略卖价下限'}
                  value={money(chosen.opportunity === 'BUY' ? chosen.buyCap : chosen.sellFloor)} />
                <Row label="合约级 θ / 带宽倍率" value={`${volPt(chosen.thetaVolPt, true)} / ${
                  chosen.bandWidthMult.toFixed(2)}×`} />
                {ticket?.ok && (
                  <Alert severity="success">
                    复核通过：{ticket.opportunity} · 限价 {money(ticket.limit)} · 盘口{' '}
                    {money(ticket.marketPrice)} × {ticket.marketQty ?? '—'}
                  </Alert>
                )}
                <Button fullWidth variant="contained" size="large"
                  disabled={!chosen.opportunity || ticketBusy || stale}
                  onClick={ticket?.ok ? submit : runPreview}
                  data-testid="vol-desk-ticket-submit">
                  {ticket?.ok ? '下单' : '复核盘口并确认'}
                </Button>
                <Typography variant="caption" color="text.secondary">
                  价格越界或版本变化时重新确认。
                  {stale ? ' 运行体快照过期，票据已禁用。' : ''}
                </Typography>
              </Stack>
            )}
          </CardContent>
        </Card>
      </Box>

      <Card variant="outlined" sx={{ borderColor: deskPalette.border, borderRadius: 3, mt: 20 }}>
        <Tabs value={tab} onChange={(_, value) => setTab(value)} sx={{ px: 1 }}>
          <Tab label={`订单 (${detail?.blotter.orders.length ?? 0})`} />
          <Tab label={`成交 (${detail?.blotter.trades.length ?? 0})`} />
          <Tab label={`持仓 (${detail?.blotter.positions.length ?? 0})`} />
        </Tabs>
        <Divider />
        {tab === 0 && (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>订单</TableCell><TableCell>合约</TableCell><TableCell>方向</TableCell>
              <TableCell align="right">价格</TableCell><TableCell align="right">数量 / 成交</TableCell>
              <TableCell>状态</TableCell><TableCell>归属</TableCell><TableCell>时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(detail?.blotter.orders ?? []).map((order) => (
                <TableRow key={order.client_order_id}>
                  <TableCell>{order.client_order_id}</TableCell>
                  <TableCell>{order.instrument_id}</TableCell>
                  <TableCell>{order.side === 'B' ? '买' : '卖'} {order.offset_flag}</TableCell>
                  <TableCell align="right">{money(order.price)}</TableCell>
                  <TableCell align="right">{order.qty} / {order.filled_qty}</TableCell>
                  <TableCell>{order.status}</TableCell>
                  <TableCell>{order.owner ?? '—'}</TableCell>
                  <TableCell>{order.created_at}</TableCell>
                </TableRow>
              ))}
              {!(detail?.blotter.orders.length) && (
                <TableRow><TableCell colSpan={8}>该到期月暂无订单</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}
        {tab === 1 && (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>成交</TableCell><TableCell>订单</TableCell><TableCell>合约</TableCell>
              <TableCell>方向</TableCell><TableCell align="right">价格</TableCell>
              <TableCell align="right">数量</TableCell><TableCell align="right">费用</TableCell>
              <TableCell>时间</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(detail?.blotter.trades ?? []).map((trade) => (
                <TableRow key={trade.trade_id}>
                  <TableCell>{trade.trade_id}</TableCell>
                  <TableCell>{trade.client_order_id}</TableCell>
                  <TableCell>{trade.instrument_id}</TableCell>
                  <TableCell>{trade.side === 'B' ? '买' : '卖'}</TableCell>
                  <TableCell align="right">{money(trade.price)}</TableCell>
                  <TableCell align="right">{trade.qty}</TableCell>
                  <TableCell align="right">{number(trade.fee, 2)}</TableCell>
                  <TableCell>{trade.created_at}</TableCell>
                </TableRow>
              ))}
              {!(detail?.blotter.trades.length) && (
                <TableRow><TableCell colSpan={8}>该到期月暂无成交</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}
        {tab === 2 && (
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>合约</TableCell><TableCell>归属</TableCell>
              <TableCell align="right">多</TableCell><TableCell align="right">空</TableCell>
              <TableCell align="right">均价</TableCell><TableCell align="right">净 Δ</TableCell>
              <TableCell>对冲建议</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(detail?.blotter.positions ?? []).map((position) => {
                const net = position.long_qty - position.short_qty
                return (
                  <TableRow key={`${position.owner}-${position.instrument_id}`}>
                    <TableCell>{position.instrument_id}</TableCell>
                    <TableCell>{position.owner === 'MANUAL' ? '手工簿' : '策略'}</TableCell>
                    <TableCell align="right">{position.long_qty}</TableCell>
                    <TableCell align="right">{position.short_qty}</TableCell>
                    <TableCell align="right">{money(position.avg_price)}</TableCell>
                    <TableCell align="right">{net}</TableCell>
                    <TableCell>{net === 0 ? '无' : '可查看盘口；减仓与对冲独立检查'}</TableCell>
                  </TableRow>
                )
              })}
              {!(detail?.blotter.positions.length) && (
                <TableRow><TableCell colSpan={7}>该到期月暂无持仓</TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        )}
      </Card>

      <Stack direction="row" spacing={2} sx={{ mt: 2 }}>
        <Typography variant="caption" color="text.secondary">
          订单 / 成交 / 持仓 / 对冲 · 无在途开仓单 · 净 Δ{' '}
          {current.netDeltaLots == null ? '—' : `${current.netDeltaLots.toFixed(1)} 手`}
        </Typography>
        <Box sx={{ flex: 1 }} />
        <Tooltip title="曲线的点、Band、IV、上下限与机会全部来自运行体快照">
          <Typography variant="caption" color="text.secondary">
            到期日 {current.expiryDate} · 剩余 {number(current.yearsToExpiry * 365, 0)} 天
          </Typography>
        </Tooltip>
      </Stack>

      <Dialog open={ticket != null && !ticket.ok} onClose={() => setTicket(null)} maxWidth="xs"
        fullWidth>
        <DialogTitle>复核未通过</DialogTitle>
        <DialogContent>
          <Typography variant="body2">{ticket?.code}：{ticket?.message}</Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setTicket(null)}>知道了</Button>
        </DialogActions>
      </Dialog>
    </Box>
  )
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <Stack direction="row" justifyContent="space-between" alignItems="baseline">
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography variant="body2" fontWeight={700}>{value}</Typography>
    </Stack>
  )
}
