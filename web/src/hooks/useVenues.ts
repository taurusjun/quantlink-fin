import { useEffect, useState } from 'react'

export type Venue = {
  id: string
  name: string
  type: string
  enabled: boolean
  detail: string
}

const FALLBACK: Venue[] = [
  { id: 'SIMLOCAL', name: 'SimLocal', type: 'SIM', enabled: true, detail: '进程内模拟交易所' },
  { id: 'SIMNOW', name: 'SimNow 测试柜台', type: 'SIMNOW', enabled: false, detail: 'C++ CTP Adapter 未连接' },
  { id: 'SIMSHENGLI', name: 'SimShengli', type: 'SIMSHENGLI', enabled: false, detail: '盛立模拟环境前置未配置' },
]

export function useVenues() {
  const [venues, setVenues] = useState<Venue[]>(FALLBACK)
  const [venue, setVenueState] = useState(() => localStorage.getItem('qf_venue') ?? 'SIM')

  useEffect(() => {
    let cancelled = false
    const token = localStorage.getItem('qf_basic_auth')
    fetch('/api/v1/exchanges', {
      headers: token ? { Authorization: `Basic ${token}` } : {},
    })
      .then((response) => (response.ok ? response.json() : null))
      .then((data: Venue[] | null) => {
        if (!cancelled && data && data.length > 0) {
          setVenues(data)
          const selected = data.find((item) => item.id === venue)
          if (!selected || !selected.enabled) {
            const fallback = data.find((item) => item.enabled)
            if (fallback) setVenue(fallback.id)
          }
        }
      })
      .catch(() => { /* fallback */ })
    return () => { cancelled = true }
  }, [])

  const setVenue = (id: string) => {
    localStorage.setItem('qf_venue', id)
    setVenueState(id)
  }

  return { venues, venue, setVenue }
}
