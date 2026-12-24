import { useEffect, useRef } from 'react'
import * as echarts from 'echarts'

type Frame = { xAxis?: unknown; yAxis?: unknown; series?: unknown }
type Series = { id?: string; name?: string }

// Each desk chart has static chrome and dynamic axes and series. The two
// instant-C strokes share a label, so the halo has its own explicit id.
function updateChart(chart: echarts.ECharts, frame: Frame, previous: Map<string, string>) {
  const series = (frame.series as Series[]).map(line => ({ ...line, id: line.id ?? line.name! }))
  const next = new Map<string, string>()
  const changed = series.filter(line => {
    const value = JSON.stringify(line)
    next.set(line.id, value)
    return previous.get(line.id) !== value
  })
  const axes = { xAxis: frame.xAxis, yAxis: frame.yAxis }
  next.set('axes', JSON.stringify(axes))
  const removed = [...previous.keys()].some(id => !next.has(id))
  const rescale = previous.get('axes') !== next.get('axes')
  if (previous.size === 0) chart.setOption({ ...frame, series }, { lazyUpdate: true })
  else if (removed || changed.length || rescale) {
    chart.setOption({ ...(rescale ? axes : {}), series: removed ? series : changed },
      { lazyUpdate: true, replaceMerge: removed ? ['series'] : [] })
  }
  return next
}

export function useDeskChart(frame: Frame | null, onPick?: (strike: number, extend: boolean) => void) {
  const host = useRef<HTMLDivElement>(null)
  const pick = useRef(onPick)
  pick.current = onPick
  const latest = useRef(frame)
  const schedule = useRef<(() => void) | null>(null)
  useEffect(() => {
    const node = host.current
    if (!node) return
    let chart: echarts.ECharts | undefined
    let previous = new Map<string, string>()
    let pending = 0
    let visible = false
    function draw() {
      pending = 0
      if (!visible || document.hidden || !node?.clientWidth || !node.clientHeight) return
      if (!latest.current) {
        if (previous.size) chart?.clear()
        previous.clear()
        return
      }
      if (!chart) {
        chart = echarts.init(node, undefined, { renderer: 'svg' })
        chart.on('click', params => {
          const { value, seriesType, event } = params as { value?: unknown; seriesType?: string; event?: { event?: MouseEvent } }
          if (seriesType === 'scatter' && Array.isArray(value) && Number.isFinite(value[0]))
            pick.current?.(value[0], !!event?.event?.shiftKey)
        })
      } else if (chart.getWidth() !== node.clientWidth || chart.getHeight() !== node.clientHeight) {
        chart.resize()
      }
      previous = updateChart(chart, latest.current, previous)
    }
    const request = () => {
      if (!pending && visible && !document.hidden) pending = requestAnimationFrame(draw)
    }
    schedule.current = request
    const resize = new ResizeObserver(request)
    const visibility = new IntersectionObserver(([entry]) => {
      visible = entry.isIntersecting
      request()
    })
    resize.observe(node)
    visibility.observe(node)
    document.addEventListener('visibilitychange', request)
    return () => {
      schedule.current = null
      cancelAnimationFrame(pending)
      document.removeEventListener('visibilitychange', request)
      visibility.disconnect()
      resize.disconnect()
      chart?.dispose()
    }
  }, [])
  useEffect(() => {
    latest.current = frame
    schedule.current?.()
  }, [frame])
  return host
}
