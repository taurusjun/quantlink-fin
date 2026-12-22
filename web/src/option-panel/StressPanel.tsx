import { useEffect, useMemo, useRef, useState } from 'react'
import * as echarts from 'echarts'
import {
  Alert, Box, Button, Card, CardContent, MenuItem, Select, Slider, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, Typography,
} from '@mui/material'
import { deskPalette } from '../vol-desk/theme'
import type { PanelFit } from './types'
import {
  instantAt, runStress, stressedAt, ZERO_STRESS, type StressParams, type StressResult,
} from './stress'

/** Long red, short green, as Chinese desks read a position; quote and order sides keep their own colours. */
export const LONG_COLOR = deskPalette.sell
export const SHORT_COLOR = deskPalette.buy
export const positionColor = (position: number) => (position > 0 ? LONG_COLOR : SHORT_COLOR)
export const signed = (value: number, digits = 0) => {
  const text = value.toFixed(digits)
  // a value that rounds to zero has no sign
  return Number(text) === 0 ? (0).toFixed(digits) : value > 0 ? `+${text}` : text
}

export type HeldOption = { instrumentId: string; call: boolean; strike: number; position: number }

const SLIDERS: { key: 'forwardPct' | 'atm' | 'skew' | 'curvature'; label: string; max: number; unit: string }[] = [
  { key: 'forwardPct', label: '平移 F', max: 10, unit: '%' },
  { key: 'atm', label: 'ATM IV', max: 15, unit: ' vol' },
  { key: 'skew', label: '偏度', max: 5, unit: ' vol' },
  { key: 'curvature', label: '曲度', max: 5, unit: ' vol' },
]

const sameParams = (a: StressParams, b: StressParams) => a.forwardPct === b.forwardPct && a.atm === b.atm
  && a.skew === b.skew && a.curvature === b.curvature && a.stickyStrike === b.stickyStrike

export function StressCard({ chainId, strategyId, params, onParams }: {
  chainId: string
  strategyId: string | null
  params: StressParams
  onParams: (params: StressParams) => void
}) {
  const [answer, setAnswer] = useState<{ params: StressParams; result: StressResult } | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const run = async () => {
    if (!strategyId) return
    setBusy(true)
    setError('')
    try {
      const result = await runStress(strategyId, chainId, params)
      if (result.error) { setAnswer(null); setError(result.error) } else setAnswer({ params, result })
    } catch (ex) {
      setAnswer(null)
      setError(ex instanceof Error ? ex.message : '压测失败')
    } finally {
      setBusy(false)
    }
  }
  const result = answer?.result
  const outdated = answer != null && !sameParams(answer.params, params)
  const pct = (value: number | null) => (value == null ? '—' : (value * 100).toFixed(1))
  return (
    <Card variant="outlined" sx={{ borderColor: deskPalette.border }}>
      <CardContent>
        {SLIDERS.map(({ key, label, max, unit }) => (
          <Stack key={key} direction="row" spacing={2} alignItems="center">
            <Typography variant="body2" sx={{ width: 64, flexShrink: 0 }}>{label}</Typography>
            <Slider size="small" min={-max} max={max} step={0.5} value={params[key]} track={false}
              marks={[{ value: 0 }]} data-testid={`stress-${key}`} aria-label={label}
              onChange={(_, value) => onParams({ ...params, [key]: value as number })} />
            <Typography variant="body2" align="right"
              sx={{ width: 76, flexShrink: 0, fontVariantNumeric: 'tabular-nums' }}>
              {signed(params[key], 1)}{unit}
            </Typography>
          </Stack>
        ))}
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 0.5 }}>
          <Typography variant="body2" sx={{ width: 72, flexShrink: 0 }}>F 移动时</Typography>
          <Select size="small" value={params.stickyStrike ? 'strike' : 'moneyness'} data-testid="stress-stickiness"
            onChange={(event) => onParams({ ...params, stickyStrike: event.target.value === 'strike' })}
            sx={{ flex: 1, fontSize: 13 }}>
            <MenuItem value="moneyness">曲线跟着 F 平移</MenuItem>
            <MenuItem value="strike">各行权价 IV 不变</MenuItem>
          </Select>
          <Button size="small" onClick={() => onParams(ZERO_STRESS)} data-testid="stress-reset">归零</Button>
          <Button size="small" variant="contained" disabled={busy || !strategyId} onClick={run}
            data-testid="stress-run">{busy ? '计算中' : '压测'}</Button>
        </Stack>
        {!strategyId && (
          <Alert severity="info" sx={{ mt: 1 }}>这个品种月份没有策略在运行，没有持仓可以压测。</Alert>
        )}
        {error && <Alert severity="error" sx={{ mt: 1 }}>{error}</Alert>}
        {result && (
          <Box sx={{ mt: 1.5, opacity: outdated ? 0.5 : 1 }} data-testid="stress-result">
            <Typography variant="caption" color="text.secondary">
              压测 PnL − 当前 PnL（元）· F {result.forwardNow.toFixed(1)} → {result.forwardStress.toFixed(1)}
              {outdated ? ' · 参数已改，点“压测”重新计算。' : ''}
            </Typography>
            <Typography variant="h5" data-testid="stress-total" sx={{ fontVariantNumeric: 'tabular-nums', fontWeight: 700,
              color: Math.round(result.pnlChange) === 0 ? deskPalette.text : positionColor(result.pnlChange) }}>
              {signed(result.pnlChange)}
            </Typography>
            {result.rows.length === 0 ? <Typography variant="body2">当前没有持仓。</Typography> : (
              <TableContainer sx={{ maxHeight: 220 }}>
                <Table size="small" stickyHeader>
                  <TableHead>
                    <TableRow>
                      <TableCell>合约</TableCell><TableCell align="right">手数</TableCell>
                      <TableCell align="right">IV 现→压</TableCell><TableCell align="right">价格 现→压</TableCell>
                      <TableCell align="right">PnL 变化</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {result.rows.map((row) => (
                      <TableRow key={row.instrumentId} sx={{ '& td': { fontVariantNumeric: 'tabular-nums', px: 1 } }}>
                        <TableCell title={row.clamped ? '行权价超出即时 C 曲线范围，或压测 IV 触及下限，用最近端的 IV' : ''}>
                          {row.instrumentId}{row.clamped ? ' *' : ''}
                        </TableCell>
                        <TableCell align="right" sx={{ color: positionColor(row.position), fontWeight: 600 }}>{signed(row.position)}</TableCell>
                        <TableCell align="right">{row.ivNow == null ? '期货' : `${pct(row.ivNow)}→${pct(row.ivStress)}`}</TableCell>
                        <TableCell align="right">{row.priceNow.toFixed(1)}→{row.priceStress.toFixed(1)}</TableCell>
                        <TableCell align="right">{signed(row.pnlChange)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            )}
            {result.rows.some((row) => row.clamped) && (
              <Typography variant="caption" color="text.secondary">
                * 行权价超出即时 C 曲线范围，或压测 IV 触及下限，用最近端的 IV
              </Typography>
            )}
          </Box>
        )}
      </CardContent>
    </Card>
  )
}

/** The instant C curve, the stressed curve and the held options on the first one, by strike. */
export function StressChart({ fit, params, held, strikes }: {
  fit: PanelFit | null
  params: StressParams
  held: HeldOption[]
  strikes: number[]
}) {
  const host = useRef<HTMLDivElement | null>(null)
  const chart = useRef<echarts.ECharts | null>(null)
  const option = useMemo(() => buildOption(fit, params, held, strikes), [fit, params, held, strikes])
  useEffect(() => {
    if (!host.current) return
    chart.current = echarts.init(host.current, undefined, { renderer: 'svg' })
    const onResize = () => chart.current?.resize()
    window.addEventListener('resize', onResize)
    return () => {
      window.removeEventListener('resize', onResize)
      chart.current?.dispose()
      chart.current = null
    }
  }, [])
  useEffect(() => { if (option) chart.current?.setOption(option, { notMerge: true }) }, [option])
  return (
    <Box data-testid="stress-chart">
      <Typography variant="caption" color="text.secondary">
        绿实线：当前即时 C · 橙虚线：压测曲线 · 圆点：实际持仓（红多、绿空）· 竖线：当前 F 与压测 F
      </Typography>
      {!option && <Alert severity="info" sx={{ mt: 1 }}>还没有即时 C 曲线。</Alert>}
      <Box ref={host} style={{ width: '100%', height: 360 }} />
    </Box>
  )
}

function buildOption(fit: PanelFit | null, params: StressParams, held: HeldOption[],
                     strikes: number[]): echarts.EChartsOption | null {
  const base = instantAt(fit)
  const stressed = stressedAt(fit, params)
  if (!base || !stressed || !fit?.forward) return null
  const now = fit.forward
  const after = now * (1 + params.forwardPct / 100)
  const reach = [...held.map((row) => row.strike), now * 0.88, now * 1.14, after]
  const low = Math.max(Math.min(...reach), fit.strikes[0])
  const high = Math.min(Math.max(...reach), fit.strikes[fit.strikes.length - 1])
  const grid = [...new Set([...fit.strikes, ...strikes])].filter((strike) => strike >= low && strike <= high)
    .sort((a, b) => a - b)
  const line = (at: (strike: number) => number) => grid.map((strike) => [strike, at(strike) * 100])
  // calls and puts of one strike sit on the same point: one label names both
  const points = new Map<number, HeldOption[]>()
  for (const row of held) points.set(row.strike, [...(points.get(row.strike) ?? []), row])
  return {
    animation: false,
    grid: { left: 48, right: 20, top: 24, bottom: 32 },
    tooltip: { trigger: 'axis', valueFormatter: (value) => (typeof value === 'number' ? `${value.toFixed(2)}%` : '—') },
    xAxis: { type: 'value', min: low, max: high, splitLine: { show: false },
      axisLabel: { formatter: (value: number) => String(Math.round(value)) } },
    yAxis: { type: 'value', scale: true, axisLabel: { formatter: (value: number) => `${value.toFixed(0)}%` } },
    series: [
      { name: '当前即时 C', type: 'line', showSymbol: false, data: line(base),
        lineStyle: { color: deskPalette.curve, width: 2 }, itemStyle: { color: deskPalette.curve },
        markLine: { silent: true, symbol: 'none', label: { formatter: ({ name }: { name?: string }) => name ?? '' },
          data: [
            { name: 'F', xAxis: now, lineStyle: { color: deskPalette.model } },
            ...(after === now ? [] : [{ name: '压测 F', xAxis: after, lineStyle: { color: deskPalette.ask } }]),
          ] } },
      { name: '压测曲线', type: 'line', showSymbol: false, data: line(stressed),
        lineStyle: { color: deskPalette.ask, width: 2, type: 'dashed' }, itemStyle: { color: deskPalette.ask } },
      { name: '持仓', type: 'scatter', symbolSize: 10, z: 5,
        data: [...points].map(([strike, rows]) => ({
          value: [strike, base(strike) * 100],
          itemStyle: { color: positionColor(rows.reduce((sum, row) => sum + row.position, 0)) },
          label: { show: true, position: 'top' as const, color: deskPalette.text, fontSize: 11,
            formatter: rows.map((row) => `${row.call ? 'C' : 'P'} ${signed(row.position)}`).join('\n') },
        })) },
    ],
  }
}
