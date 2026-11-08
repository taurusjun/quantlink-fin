import { useEffect, useRef } from 'react'
import * as echarts from 'echarts'
import { useTheme } from '@mui/material/styles'
import { tokens } from '../theme/tokens'

type Point = { strike: number; callIV: number; putIV: number }

export default function VolSmileChart({ data }: { data: Point[] }) {
  const theme = useTheme()
  const ref = useRef<HTMLDivElement | null>(null)
  const chartRef = useRef<echarts.ECharts | null>(null)

  useEffect(() => {
    if (!ref.current) return
    const chart = echarts.init(ref.current, theme.palette.mode === 'dark' ? 'dark' : undefined,
      { renderer: 'canvas' })
    chartRef.current = chart
    chart.setOption({
      backgroundColor: 'transparent',
      animation: false,
      grid: { left: 40, right: 16, top: 20, bottom: 28 },
      tooltip: { trigger: 'axis' },
      legend: { data: ['Call IV', 'Put IV'], textStyle: { fontSize: 11 }, top: 0 },
      xAxis: {
        type: 'category',
        data: [],
        axisLabel: { fontSize: 10 },
      },
      yAxis: {
        type: 'value',
        axisLabel: { fontSize: 10, formatter: (value: number) => `${(value * 100).toFixed(0)}%` },
      },
      series: [
        {
          name: 'Call IV',
          type: 'line',
          smooth: true,
          symbolSize: 5,
          data: [],
          lineStyle: { color: tokens.buy },
          itemStyle: { color: tokens.buy },
        },
        {
          name: 'Put IV',
          type: 'line',
          smooth: true,
          symbolSize: 5,
          data: [],
          lineStyle: { color: tokens.sell },
          itemStyle: { color: tokens.sell },
        },
      ],
    })
    const resize = () => chart.resize()
    window.addEventListener('resize', resize)
    return () => {
      window.removeEventListener('resize', resize)
      chart.dispose()
      chartRef.current = null
    }
  }, [theme.palette.mode])

  useEffect(() => {
    const chart = chartRef.current
    if (!chart) return
    // Update the existing series instead of re-creating the chart. This keeps
    // the axis, tooltip and smooth transition stable during tick updates.
    chart.setOption({
      xAxis: { data: data.map((d) => d.strike) },
      series: [
        { name: 'Call IV', data: data.map((d) => d.callIV) },
        { name: 'Put IV', data: data.map((d) => d.putIV) },
      ],
    }, { notMerge: false, lazyUpdate: true })
  }, [data])

  return <div ref={ref} data-testid="vol-smile-chart" style={{ height: 180 }} />
}
