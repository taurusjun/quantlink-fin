import { useEffect, useState } from 'react'
import { Chip } from '@mui/material'
import { formatAge } from '../utils/format'

/**
 * One freshness vocabulary everywhere: green < 1s, amber < 5s, red beyond.
 * The badge ticks locally so a stale value is visible without a page refresh.
 */
export default function FreshnessBadge({ asOf, label = '数据' }: {
  asOf?: string | null
  label?: string
}) {
  const [now, setNow] = useState(Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])
  const age = asOf ? Math.max(0, now - new Date(asOf).getTime()) : null
  const color = age == null ? 'default' : age > 5000 ? 'error' : age > 1000 ? 'warning' : 'success'
  return <Chip size="small" variant="outlined" color={color}
    label={`${label} ${age == null ? '—' : formatAge(age)}`} />
}
