import { useEffect, useMemo, useRef, useState } from 'react'
import * as echarts from 'echarts'
import { Box, Chip, Stack, Typography } from '@mui/material'
import { deskPalette } from '../vol-desk/theme'
import type { OptionQuoteRow, PanelCenter, PanelFit } from './types'
import type { PreviewCurve } from './centreAdjust'

/**
 * Four colours, one per (side, option type). The book side decides warm or
 * cold — bids cold, asks warm — and the option type decides which of the two
 * cold or warm colours it is. Colour alone identifies a point; the marker shape
 * is only a reinforcement.
 */
const BID_CALL = deskPalette.buy        // green
const BID_PUT = deskPalette.primary     // blue
const ASK_CALL = deskPalette.ask        // orange
const ASK_PUT = deskPalette.sell        // red

/** Half-width of the default vol axis, in vol points. */
const VOL_MARGIN = 0.02

type Point = { strike: number; vol: number; price: number; qty: number; side: 'bid' | 'ask'; call: boolean }

function colorOf(call: boolean, side: 'bid' | 'ask') {
  if (side === 'bid') return call ? BID_CALL : BID_PUT
  return call ? ASK_CALL : ASK_PUT
}

/**
 * Raw implied vols of the best bid and best ask, against strike.
 *
 * <p>No curve is fitted and no quote is dropped: every vol the runtime solved
 * is a point. A quote whose vol could not be solved has no point, which is why
 * a series can be sparse. Circles are the bid side, triangles the ask side, so
 * the vertical gap between the two is the spread in vol points.</p>
 */
export default function IvScatterChart({
  rows, forward, fit = null, center = null, height = 320, preview = null, selected = null, onPick,
}: {
  rows: OptionQuoteRow[]
  forward: number | null
  fit?: PanelFit | null
  center?: PanelCenter | null
  height?: number
  /** A draft centre adjustment drawn in amber over the published centre (33 §5). */
  preview?: PreviewCurve | null
  /** The selected strike range, shaded. */
  selected?: [number, number] | null
  /** A click on a point; {@code extend}: shift was held, to select a range. */
  onPick?: (strike: number, extend: boolean) => void
}) {
  const host = useRef<HTMLDivElement | null>(null)
  const chart = useRef<echarts.ECharts | null>(null)
  // The full range keeps extreme out-of-the-money quotes from flattening the
  // middle of the chart; the toggle is off by default and the points are always
  // in the data, never filtered out of it.
  const [fullRange, setFullRange] = useState(false)

  const points = useMemo(() => collect(rows), [rows])
  const option = useMemo(
    () => buildOption(points, forward, fullRange, fit, center, preview, selected),
    [points, forward, fullRange, fit, center, preview, selected])
  const pick = useRef(onPick)
  pick.current = onPick
  const hidden = useMemo(
    () => countOutside(points, option.strikes, option.vols), [points, option.strikes, option.vols])

  useEffect(() => {
    if (!host.current) return
    chart.current = echarts.init(host.current, undefined, { renderer: 'svg' })
    chart.current.on('click', (params) => {
      const value = (params as { value?: unknown; event?: { event?: MouseEvent } }).value
      const strike = Array.isArray(value) ? Number(value[0]) : NaN
      const extend = (params as { event?: { event?: MouseEvent } }).event?.event?.shiftKey === true
      if (Number.isFinite(strike) && (params as { seriesType?: string }).seriesType === 'scatter') {
        pick.current?.(strike, extend)
      }
    })
    const onResize = () => chart.current?.resize()
    window.addEventListener('resize', onResize)
    return () => {
      window.removeEventListener('resize', onResize)
      chart.current?.dispose()
      chart.current = null
    }
  }, [])

  useEffect(() => {
    chart.current?.setOption(option.option, { notMerge: true })
  }, [option])

  return (
    <Box data-testid="iv-scatter">
      <Stack direction="row" alignItems="center" justifyContent="space-between"
        spacing={1} useFlexGap sx={{ mb: 1, flexWrap: 'wrap' }}>
        <Stack direction="row" spacing={1.5} alignItems="center" useFlexGap sx={{ flexWrap: 'wrap' }}>
          <Typography variant="caption" color="text.secondary">
            {fit?.fitted ? '原始 IV 与拟合曲线' : '原始 IV（未拟合）'}
          </Typography>
          <LegendDot color={BID_CALL} label="Call 买" />
          <LegendDot color={BID_PUT} label="Put 买" />
          <LegendDot color={ASK_CALL} label="Call 卖" />
          <LegendDot color={ASK_PUT} label="Put 卖" />
          {fit?.fitted && <>
            <LegendLine color={SKELETON_COLOR} dashed label="骨架 SVI" />
            {!fit.residualOff && <LegendLine color={INSTANT_COLOR} label="即时C" />}
          </>}
          {hasCenterCurve(center) && <>
            <LegendLine color={CENTER_COLOR} label={center?.centerRaw ? '中枢（含微调）' : '中枢'} />
            <LegendLine color={CENTER_COLOR} dashed label="中枢 ± θc" />
            {center?.centerRaw && <LegendLine color={CENTER_COLOR} dotted label="原始中枢" />}
          </>}
          {preview && <LegendLine color={PREVIEW_COLOR} dashed label="预览（未生效）" />}
          <FitChip fit={fit} />
          <CenterChip center={center} />
        </Stack>
        <Chip size="small" variant={fullRange ? 'filled' : 'outlined'}
          data-testid="iv-scatter-range"
          onClick={() => setFullRange((value) => !value)}
          label={fullRange ? '显示全部范围' : `裁剪极端值${hidden > 0 ? `（${hidden} 点）` : ''}`}
          sx={{ fontWeight: 600, cursor: 'pointer' }} />
      </Stack>
      <Box ref={host} data-testid="iv-scatter-canvas" style={{ width: '100%', height }} />
    </Box>
  )
}

/**
 * The two curves share a colour family with nothing else on the chart: the
 * skeleton is the dashed grey line the instants sit on, the instant curve is
 * the solid teal one. When the frame fails the gate the two coincide and only
 * the instant is drawn, because drawing one line twice says nothing.
 */
const SKELETON_COLOR = deskPalette.textSecondary
const INSTANT_COLOR = deskPalette.curve

/**
 * Why a frame did not earn its residual. The gate has four conditions and the
 * counts alone do not say which one bit; on a live screen that is the
 * difference between "the market is thin" and "this product's spreads are
 * simply wider than the gate was calibrated for".
 */
function gateMisses(fit: PanelFit): string[] {
  const misses: string[] = []
  if (fit.liquidPoints < 10) misses.push(`流动性点 ${fit.liquidPoints}/10`)
  if (fit.liquidLeft < 3 || fit.liquidRight < 3) {
    misses.push(`左右翼 ${fit.liquidLeft}/${fit.liquidRight}，各需 3`)
  }
  if (fit.pointsAtm < 5) misses.push(`平值附近 ${fit.pointsAtm}/5`)
  if (fit.medianSpread > fit.spreadCap) {
    misses.push(`价差中位 ${bp(fit.medianSpread)} > 门 ${bp(fit.spreadCap)}`)
  }
  return misses
}

function bp(vol: number) {
  return `${(vol * 10000).toFixed(0)}bp`
}

function FitChip({ fit }: { fit: PanelFit | null }) {
  if (!fit || fit.atMs == null) return null
  const [label, color] = !fit.fitted
    ? ['未拟合：点不足', 'default']
    : fit.residualOff
      ? ['流动性不足 · 仅骨架', 'warning']
      : fit.alpha < 1
        ? [`即时C · 凸性收缩 α=${fit.alpha.toFixed(2)}`, 'info']
        : ['即时C · 全额残差', 'success']
  const misses = fit.residualOff && fit.fitted ? gateMisses(fit) : []
  const detail = `流动性点 ${fit.liquidPoints}（左 ${fit.liquidLeft} / 右 ${fit.liquidRight}）`
    + ` · 域内 ${fit.pointsInDomain} · 价差中位 ${bp(fit.medianSpread)} / 门 ${bp(fit.spreadCap)}`
  return (
    <Chip size="small" color={color as 'default' | 'warning' | 'info' | 'success'}
      variant="outlined" data-testid="iv-fit-chip" label={label}
      title={misses.length === 0 ? detail : `${detail}
未通过：${misses.join('；')}`} />
  )
}

const CENTER_COLOR = deskPalette.center
/** Amber: a draft that is not in force, on the chart and in the table alike. */
export const PREVIEW_COLOR = deskPalette.ask

/**
 * A band wider than this is not a band: in the deep wings one option tick is
 * worth tens of vol points, so the tick floor shuts those strikes out on
 * purpose. They are not drawn rather than stretching the chart.
 */
const MAX_DRAWN_THETA = 0.10

function hasCenterCurve(center: PanelCenter | null): boolean {
  return center != null && (center.status === 'READY' || center.status === 'WARMING')
    && Array.isArray(center.center) && Array.isArray(center.strikes) && Array.isArray(center.thetaC)
}

function CenterChip({ center }: { center: PanelCenter | null }) {
  if (!center) return null
  const labels: Record<PanelCenter['status'], [string, 'default' | 'warning' | 'info' | 'success' | 'error']> = {
    OFFLINE: ['中枢：未连上中枢服务', 'error'],
    UNSUPPORTED: ['中枢：未启用', 'default'],
    SEEDING: ['中枢：等待首个有效帧', 'default'],
    WARMING: ['中枢 · 预热中', 'warning'],
    READY: ['中枢 · 已就绪', 'success'],
  }
  const [base, baseColor] = labels[center.status]
  const late = center.stale === true
  const label = late ? `${base} · 已 ${Math.floor((center.frameAgeMs ?? 0) / 60_000)} 分钟未更新` : base
  const color = late ? 'error' : baseColor
  const detail = center.status === 'UNSUPPORTED' || center.status === 'OFFLINE'
    ? center.error ?? ''
    : [
        center.seedDay ? `播种 ${center.seedDay}` : null,
        center.halfLifeS ? `半衰期 ${center.halfLifeS.toFixed(0)}s（1 交易日）` : null,
        center.z != null ? `z=${center.z.toFixed(2)}` : null,
        center.records != null ? `标定样本 ${center.records} 帧` : null,
        center.thin ? '薄品种门槛' : null,
        center.optionTick != null ? `tick ${center.optionTick}` : null,
      ].filter(Boolean).join(' · ')
  return (
    <Chip size="small" color={color} variant="outlined" data-testid="iv-center-chip"
      label={label} title={detail} />
  )
}

function LegendLine({ color, label, dashed = false, dotted = false }: {
  color: string
  label: string
  dashed?: boolean
  dotted?: boolean
}) {
  return (
    <Stack direction="row" spacing={0.5} alignItems="center">
      <Box sx={{ width: 14, height: 0,
        borderTop: `2px ${dotted ? 'dotted' : dashed ? 'dashed' : 'solid'} ${color}` }} />
      <Typography variant="caption">{label}</Typography>
    </Stack>
  )
}

function LegendDot({ color, label }: { color: string; label: string }) {
  return (
    <Stack direction="row" spacing={0.5} alignItems="center">
      <Box sx={{ width: 9, height: 9, borderRadius: '2px', bgcolor: color }} />
      <Typography variant="caption">{label}</Typography>
    </Stack>
  )
}

/** Every solved vol of every quoted side, as one flat list of points. */
function collect(rows: OptionQuoteRow[]): Point[] {
  const points: Point[] = []
  for (const row of rows) {
    if (row.bidVol != null && row.bid != null) {
      points.push({ strike: row.strike, vol: row.bidVol, price: row.bid, qty: row.bidQty,
        side: 'bid', call: row.call })
    }
    if (row.askVol != null && row.ask != null) {
      points.push({ strike: row.strike, vol: row.askVol, price: row.ask, qty: row.askQty,
        side: 'ask', call: row.call })
    }
  }
  return points
}

function quantile(sorted: number[], fraction: number) {
  if (sorted.length === 0) return null
  const index = (sorted.length - 1) * fraction
  const lower = Math.floor(index)
  const upper = Math.ceil(index)
  return sorted[lower] + (sorted[upper] - sorted[lower]) * (index - lower)
}

/**
 * The strike window the chart shows by default: the strikes a trader reads,
 * centred on the forward. The deep wings stay in the data and the toggle
 * widens the view to all of them; this only decides what the first paint
 * frames, so a handful of far strikes cannot flatten the smile.
 */
function strikeWindow(points: Point[], forward: number | null,
                      full: boolean): [number, number] {
  const strikes = points.map((point) => point.strike).sort((a, b) => a - b)
  if (strikes.length === 0) return [0, 1]
  if (full) return [strikes[0], strikes[strikes.length - 1]]
  const centre = forward != null && forward > 0 ? forward : strikes[Math.floor(strikes.length / 2)]
  // the liquid band around the money; the wings are one click away
  const low = centre * 0.86
  const high = centre * 1.16
  return [Math.max(strikes[0], low), Math.min(strikes[strikes.length - 1], high)]
}

/**
 * The vol range of the points inside {@code strikes}.
 *
 * <p>The default is the 10th–90th percentile plus a fixed margin in vol points,
 * so a few thinly quoted wings cannot stretch the axis until the body of the
 * smile is a flat line. The toggle uses the real minimum and maximum instead.
 * Points outside the range stay in the data and are counted for the label.</p>
 */
function volRange(points: Point[], strikes: [number, number], full: boolean): [number, number] {
  const inside = points
    .filter((point) => point.strike >= strikes[0] && point.strike <= strikes[1])
    .map((point) => point.vol)
    .sort((a, b) => a - b)
  if (inside.length === 0) return [0, 1]
  const low = full ? inside[0] : quantile(inside, 0.10) ?? inside[0]
  const high = full ? inside[inside.length - 1] : quantile(inside, 0.90) ?? inside[inside.length - 1]
  return [Math.max(0, low - VOL_MARGIN), high + VOL_MARGIN]
}

function countOutside(points: Point[], strikes: [number, number], vols: [number, number]) {
  return points.filter((point) => point.strike < strikes[0] || point.strike > strikes[1]
    || point.vol < vols[0] || point.vol > vols[1]).length
}

const seriesOf = (points: Point[], call: boolean, side: 'bid' | 'ask') => ({
  name: `${call ? 'Call' : 'Put'} ${side === 'bid' ? '买' : '卖'}`,
  type: 'scatter',
  // the four series are told apart by colour; the shape only reinforces it
  symbol: side === 'bid' ? 'circle' : 'triangle',
  symbolSize: side === 'bid' ? 6 : 8,
  itemStyle: {
    color: colorOf(call, side),
    borderColor: colorOf(call, side),
    borderWidth: 0,
    opacity: 0.85,
  },
  data: points
    .filter((point) => point.call === call && point.side === side)
    .map((point) => [point.strike, percent(point.vol), point.price, point.qty]),
  emphasis: { scale: 1.4 },
})

function percent(vol: number) {
  return Math.round(vol * 10000) / 100
}

/**
 * The fitted curves clipped to the visible strike window.
 *
 * <p>{@code from(...)} publishes the grid through the forward, so the series
 * line up with the scatter without redoing {@code forward * exp(k)} here. A
 * gated frame publishes the skeleton as its instant curve, so only one line is
 * drawn then — the two would be identical.</p>
 */
function curveSeries(fit: PanelFit | null, window: [number, number]) {
  if (!fit?.fitted || !fit.strikes || !fit.instant) return []
  const inside = (strike: number) => strike >= window[0] && strike <= window[1]
  const instant = fit.strikes
    .map((strike, index) => [strike, percent(fit.instant![index])] as [number, number])
    .filter(([strike]) => inside(strike))
  if (fit.residualOff) {
    // Gated frames publish the skeleton as their instant curve. Drawing it as
    // the instant line would claim a residual that the data did not support, so
    // it is drawn in the skeleton's own style.
    return [{
      name: '骨架 SVI',
      type: 'line',
      symbol: 'none',
      silent: true,
      lineStyle: { color: SKELETON_COLOR, type: 'dashed', width: 2, opacity: 0.9 },
      data: instant,
    }]
  }
  const series: Record<string, unknown>[] = []
  if (fit.raw) {
    series.push({
      name: '骨架 SVI',
      type: 'line',
      symbol: 'none',
      silent: true,
      lineStyle: { color: SKELETON_COLOR, type: 'dashed', width: 1.2, opacity: 0.7 },
      data: fit.strikes
        .map((strike, index) => [strike, percent(fit.raw![index])] as [number, number])
        .filter(([strike]) => inside(strike)),
    })
  }
  // A light halo under the curve: at the money the scatter is a solid band of
  // points and a 2px line disappears into it, which would make the curve look
  // like it only exists on the sparse wings. The halo is the same hue as the
  // curve so the pair reads as one thick line rather than a white band.
  series.push({
    name: '即时C',
    type: 'line',
    symbol: 'none',
    silent: true,
    z: 2,
    lineStyle: { color: '#d3e9e5', width: 5, opacity: 1 },
    data: instant,
    tooltip: { show: false },
  })
  series.push({
    name: '即时C',
    type: 'line',
    symbol: 'none',
    smooth: false,
    z: 3,
    lineStyle: { color: INSTANT_COLOR, width: 3 },
    itemStyle: { color: INSTANT_COLOR },
    data: instant,
  })
  return series
}

/**
 * The centre and its band {@code centre ± thetaC}, clipped to the strike
 * window. The band drawn is theta_c alone; the tradable band adds 1.5 half
 * spreads per quote and is in each row's {@code bandVol}. Strikes whose band
 * exceeds {@link MAX_DRAWN_THETA} break the band lines instead of spiking them.
 */
function centerSeries(center: PanelCenter | null, window: [number, number]) {
  if (!hasCenterCurve(center)) return []
  const strikes = center!.strikes!
  const values = center!.center!
  const theta = center!.thetaC!
  const inside = (strike: number) => strike >= window[0] && strike <= window[1]
  const line = (sign: number) => strikes
    .map((strike, index) => [strike,
      theta[index] > MAX_DRAWN_THETA ? null : percent(values[index] + sign * theta[index])])
    .filter(([strike]) => inside(strike as number))
  const band = (name: string, sign: number) => ({
    name,
    type: 'line',
    symbol: 'none',
    silent: true,
    z: 2,
    connectNulls: false,
    lineStyle: { color: CENTER_COLOR, type: 'dashed', width: 1.2, opacity: 0.8 },
    data: line(sign),
  })
  const raw = center!.centerRaw
  return [
    ...(raw ? [{
      // the fitted centre the adjustment sits on, so the trader sees what was moved
      name: '原始中枢',
      type: 'line',
      symbol: 'none',
      silent: true,
      z: 3,
      lineStyle: { color: CENTER_COLOR, type: 'dotted', width: 1.5, opacity: 0.8 },
      data: strikes
        .map((strike, index) => [strike, percent(raw[index])] as [number, number])
        .filter(([strike]) => inside(strike)),
    }] : []),
    band('中枢 − θc', -1),
    band('中枢 + θc', 1),
    {
      name: '中枢',
      type: 'line',
      symbol: 'none',
      silent: true,
      z: 4,
      lineStyle: { color: CENTER_COLOR, width: 2 },
      data: strikes
        .map((strike, index) => [strike, percent(values[index])] as [number, number])
        .filter(([strike]) => inside(strike)),
    },
  ]
}

/** The draft's centre and band in amber, dashed: what confirming would give, not yet in force. */
function previewSeries(preview: PreviewCurve | null, window: [number, number]) {
  if (!preview) return []
  const inside = (strike: number) => strike >= window[0] && strike <= window[1]
  const line = (name: string, sign: number, width: number, type: string) => ({
    name,
    type: 'line',
    symbol: 'none',
    silent: true,
    z: 5,
    connectNulls: false,
    lineStyle: { color: PREVIEW_COLOR, type, width },
    data: preview.strikes
      .map((strike, index) => [strike, sign !== 0 && preview.theta[index] > MAX_DRAWN_THETA ? null
        : percent(preview.center[index] + sign * preview.theta[index])])
      .filter(([strike]) => inside(strike as number)),
  })
  return [line('预览中枢', 0, 2.5, 'dashed'), line('预览 − θc', -1, 1.2, 'dotted'), line('预览 + θc', 1, 1.2, 'dotted')]
}

function selectionSeries(selected: [number, number] | null) {
  if (!selected) return []
  const [from, to] = selected
  return [{
    name: '选中',
    type: 'line',
    silent: true,
    data: [],
    markArea: {
      silent: true,
      itemStyle: { color: 'rgba(224,138,30,0.10)', borderColor: PREVIEW_COLOR, borderWidth: 1, borderType: 'dashed' },
      // a single strike gets a thin band so it is visible
      data: [[{ xAxis: from === to ? from - 0.0015 * from : from }, { xAxis: from === to ? to + 0.0015 * to : to }]],
    },
  }]
}

function buildOption(points: Point[], forward: number | null, full: boolean,
                     fit: PanelFit | null = null, center: PanelCenter | null = null,
                     preview: PreviewCurve | null = null, selected: [number, number] | null = null) {
  const strikes = strikeWindow(points, forward, full)
  const vols = volRange(points, strikes, full)
  const option = {
    strikes,
    vols,
    option: {
      animation: false,
      grid: { left: 56, right: 18, top: 16, bottom: 40 },
      tooltip: {
        trigger: 'item',
        formatter: (item: { seriesName: string; value: [number, number, number, number] }) => {
          const [strike, vol, price, qty] = item.value
          return `${item.seriesName}<br/>行权价 ${strike}<br/>IV ${vol.toFixed(2)}%`
            + `<br/>报价 ${price} × ${qty}`
        },
      },
      legend: { show: false },
      xAxis: {
        type: 'value',
        scale: true,
        min: strikes[0],
        max: strikes[1],
        name: '行权价',
        nameLocation: 'middle',
        nameGap: 26,
        axisLabel: { formatter: (value: number) => String(Math.round(value)) },
        splitLine: { lineStyle: { color: '#eef1f5' } },
      },
      yAxis: {
        type: 'value',
        name: 'IV %',
        scale: true,
        min: percent(vols[0]),
        max: percent(vols[1]),
        axisLabel: { formatter: (value: number) => `${value.toFixed(0)}%` },
        splitLine: { lineStyle: { color: '#eef1f5' } },
      },
      series: [
        seriesOf(points, true, 'bid'),
        seriesOf(points, true, 'ask'),
        seriesOf(points, false, 'bid'),
        seriesOf(points, false, 'ask'),
        ...curveSeries(fit, strikes),
        ...centerSeries(center, strikes),
        ...previewSeries(preview, strikes),
        ...selectionSeries(selected),
        {
          // the futures mid the vols were solved against
          name: forward == null ? '' : '期货中间价',
          type: 'line',
          silent: true,
          symbol: 'none',
          lineStyle: { color: deskPalette.textSecondary, type: 'dashed', width: 1 },
          data: forward == null ? [] : [[forward, percent(vols[0])], [forward, percent(vols[1])]],
          tooltip: { show: false },
        },
      ],
    },
  }
  return option
}
