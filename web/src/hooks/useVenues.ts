import { useEffect, useState } from 'react'

export type Venue = {
  id: string
  name: string
  type: string
  enabled: boolean
  detail: string
}

const FALLBACK: Venue[] = [
  { id: 'SIM', name: '模拟交易所', type: 'SIM', enabled: true, detail: '进程内 SimExchange' },
  { id: 'CTP', name: 'CTP / SimNow', type: 'CTP', enabled: false, detail: 'CTP bridge 未连接' },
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
        if (!cancelled && data && data.length > 0) setVenues(data)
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
