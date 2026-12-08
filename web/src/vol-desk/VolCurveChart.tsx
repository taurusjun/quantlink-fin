import { useEffect, useMemo, useRef } from 'react'
import * as echarts from 'echarts'
import type { ExpirySnapshot } from './types'
import { deskPalette } from './theme'

type Point = [number, number]

export type CurveChartProps = {
  expiry: ExpirySnapshot | null
  draftGrid: number[] | null
  height?: number
  testId?: string
}

/**
 * Volatility curve: the model centre (grey), the effective centre after the
 * trader's overrides (blue), the base band (shaded), the draft curve (dashed)
 * and the market implied vols (orange asks, green bids). The x axis is K/F.
 */
export default function VolCurveChart({ expiry, draftGrid, height = 300, testId }: CurveChartProps) {
  const host = useRef<HTMLDivElement | null>(null)
  const chart = useRef<echarts.ECharts | null>(null)

  const option = useMemo(() => buildOption(expiry, draftGrid), [expiry, draftGrid])

  useEffect(() => {
    if (!host.current) return
    chart.current = echarts.init(host.current, undefined, { renderer: 'svg' })
    chart.current.setOption(option)
    const onResize = () => chart.current?.resize()
    window.addEventListener('resize', onResize)
    return () => {
      window.removeEventListener('resize', onResize)
      chart.current?.dispose()
      chart.current = null
    }
  }, [])

  useEffect(() => {
    chart.current?.setOption(option, { notMerge: true })
  }, [option])

  return <div ref={host} data-testid={testId} style={{ width: '100%', height }} />
}

function buildOption(expiry: ExpirySnapshot | null, draftGrid: number[] | null) {
  const empty = expiry == null || !expiry.gridK || !expiry.gridModel
  const gridK = expiry?.gridK ?? []
  const model: Point[] = empty ? [] : zip(gridK, expiry!.gridModel!)
  const effective: Point[] = empty ? [] : zip(gridK, expiry!.gridEffective ?? expiry!.gridModel!)
  const draft: Point[] = !empty && draftGrid && draftGrid.length === gridK.length
    ? zip(gridK, draftGrid) : []
  const lower: Point[] = !empty && expiry!.gridBandLower
    ? zip(gridK, expiry!.gridBandLower) : []
  const upper: Point[] = !empty && expiry!.gridBandUpper
    ? zip(gridK, expiry!.gridBandUpper) : []

  const asks: Point[] = (expiry?.contracts ?? [])
    .filter((row) => row.k != null && row.askIv != null)
    .map((row) => [Math.exp(row.k!), row.askIv!])
  const bids: Point[] = (expiry?.contracts ?? [])
    .filter((row) => row.k != null && row.bidIv != null)
    .map((row) => [Math.exp(row.k!), row.bidIv!])

  const pct = (value: number) => `${(value * 100).toFixed(1)}%`
  return {
    animation: false,
    grid: { left: 56, right: 24, top: 44, bottom: 34 },
    legend: {
      top: 4,
      left: 8,
      itemWidth: 14,
      itemHeight: 8,
      textStyle: { color: deskPalette.textSecondary, fontSize: 13 },
      data: ['模型中枢', '生效中枢', 'Ask IV', 'Bid IV', '阴影：基础带', '草稿'],
      selected: { 草稿: draft.length > 0 },
    },
    tooltip: {
      trigger: 'axis',
      backgroundColor: deskPalette.navy,
      borderWidth: 0,
      textStyle: { color: '#fff', fontSize: 12 },
      valueFormatter: (value: unknown) =>
        typeof value === 'number' ? pct(value) : String(value ?? ''),
    },
    xAxis: {
      type: 'value',
      min: 0.85,
      max: 1.15,
      interval: 0.05,
      axisLabel: {
        color: deskPalette.textSecondary,
        formatter: (value: number) => value.toFixed(2),
      },
      axisLine: { lineStyle: { color: deskPalette.border } },
      splitLine: { show: false },
    },
    yAxis: {
      type: 'value',
      scale: true,
      axisLabel: { color: deskPalette.textSecondary, formatter: pct },
      splitLine: { lineStyle: { color: deskPalette.border } },
    },
    series: [
      {
        name: '阴影：基础带',
        type: 'line',
        data: lower,
        lineStyle: { opacity: 0 },
        symbol: 'none',
        stack: 'band',
        areaStyle: { color: 'rgba(31,95,196,0.10)' },
        z: 0,
        tooltip: { show: false },
      },
      {
        name: '基础带上沿',
        type: 'line',
        data: upper.map(([x, y], index) => [x, y - (lower[index]?.[1] ?? y)]),
        lineStyle: { opacity: 0 },
        symbol: 'none',
        stack: 'band',
        areaStyle: { color: 'rgba(31,95,196,0.10)' },
        z: 0,
        tooltip: { show: false },
      },
      {
        name: '模型中枢',
        type: 'line',
        data: model,
        symbol: 'none',
        smooth: true,
        lineStyle: { color: deskPalette.model, width: 2 },
        z: 2,
      },
      {
        name: '草稿',
        type: 'line',
        data: draft,
        symbol: 'none',
        smooth: true,
        lineStyle: { color: deskPalette.primaryDark, width: 2, type: 'dashed' },
        z: 3,
      },
      {
        name: '生效中枢',
        type: 'line',
        data: effective,
        symbol: 'none',
        smooth: true,
        lineStyle: { color: deskPalette.primary, width: 3 },
        z: 4,
      },
      {
        name: 'Ask IV',
        type: 'scatter',
        data: asks,
        symbolSize: 9,
        itemStyle: { color: deskPalette.ask, borderColor: '#fff', borderWidth: 1 },
        z: 5,
      },
      {
        name: 'Bid IV',
        type: 'scatter',
        data: bids,
        symbol: 'rect',
        symbolSize: 8,
        itemStyle: { color: deskPalette.buy, borderColor: '#fff', borderWidth: 1 },
        z: 5,
      },
    ],
  }
}

function zip(x: number[], y: number[]): Point[] {
  const size = Math.min(x.length, y.length)
  const out: Point[] = []
  for (let i = 0; i < size; i++) out.push([x[i], y[i]])
  return out
}
