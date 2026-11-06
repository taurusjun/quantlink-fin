import { useEffect, useRef } from 'react'
import * as echarts from 'echarts'

type Point = { strike: number; callIV: number; putIV: number }

export default function VolSmileChart({ data }: { data: Point[] }) {
  const ref = useRef<HTMLDivElement | null>(null)

  useEffect(() => {
    if (!ref.current) return
    const chart = echarts.init(ref.current, 'dark', { renderer: 'canvas' })
    chart.setOption({
      backgroundColor: 'transparent',
      grid: { left: 40, right: 16, top: 20, bottom: 28 },
      tooltip: { trigger: 'axis' },
      legend: { data: ['Call IV', 'Put IV'], textStyle: { fontSize: 11 }, top: 0 },
      xAxis: {
        type: 'category',
        data: data.map((d) => d.strike),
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
          data: data.map((d) => d.callIV),
          lineStyle: { color: '#4caf50' },
          itemStyle: { color: '#4caf50' },
        },
        {
          name: 'Put IV',
          type: 'line',
          smooth: true,
          symbolSize: 5,
          data: data.map((d) => d.putIV),
          lineStyle: { color: '#ef5350' },
          itemStyle: { color: '#ef5350' },
        },
      ],
    })
    const resize = () => chart.resize()
    window.addEventListener('resize', resize)
    return () => {
      window.removeEventListener('resize', resize)
      chart.dispose()
    }
  }, [data])

  return <div ref={ref} data-testid="vol-smile-chart" style={{ height: 180 }} />
}
