import { useCallback, useEffect, useState } from 'react'
import { Alert, Stack } from '@mui/material'
import { apiGet } from '../api/client'
import { useMarketEvent } from '../hooks/useMarketData'
import { beep } from '../utils/beep'

type ThresholdStatus = {
  metric: string
  label: string
  threshold: number
  windowSeconds: number
  count: number
  breached: boolean
}

/**
 * Global banner for the configurable order/cancel/duplicate/trade count
 * thresholds. The backend only broadcasts on state changes, so the banner also
 * polls the status endpoint to recover a breach that happened before the page
 * loaded.
 */
export function RiskThresholdBanner() {
  const [breached, setBreached] = useState<ThresholdStatus[]>([])

  const load = useCallback(() => {
    apiGet<ThresholdStatus[]>('/api/v1/risk-thresholds')
      .then((rows) => setBreached(rows.filter((row) => row.breached)))
      .catch(() => { /* the next poll or event retries */ })
  }, [])

  useEffect(() => {
    load()
    const timer = window.setInterval(load, 5000)
    return () => window.clearInterval(timer)
  }, [load])

  useMarketEvent((payload) => {
    if (payload.type !== 'risk-threshold') return
    if (payload.state === 'FIRING') beep()
    load()
  })

  if (breached.length === 0) return null
  return (
    <Stack spacing={1} sx={{ mb: 2 }} data-testid="risk-threshold-banner">
      {breached.map((row) => (
        <Alert key={row.metric} severity="error">
          风控阈值预警 · {row.label}：窗口 {row.windowSeconds} 秒内 {row.count} 笔 ≥ 阈值 {row.threshold} 笔
        </Alert>
      ))}
    </Stack>
  )
}
