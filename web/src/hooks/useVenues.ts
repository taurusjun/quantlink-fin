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
  const [venue, setVenueState] = useState(() => localStorage.getItem('qf_venue') ?? 'SIMLOCAL')

  useEffect(() => {
    let cancelled = false

    const load = () => {
      const token = localStorage.getItem('qf_basic_auth')
      fetch('/api/v1/exchanges', {
        headers: token ? { Authorization: `Basic ${token}` } : {},
      })
        .then((response) => (response.ok ? response.json() : null))
        .then((data: Venue[] | null) => {
          if (cancelled || !data || data.length === 0) return
          setVenues(data)
          const current = localStorage.getItem('qf_venue') ?? 'SIMLOCAL'
          const selected = data.find((item) => item.id === current)
          if (!selected || !selected.enabled) {
            const fallback = data.find((item) => item.enabled)
            if (fallback) {
              localStorage.setItem('qf_venue', fallback.id)
              setVenueState(fallback.id)
            }
          }
        })
        .catch(() => { /* fallback */ })
    }

    const onVenueChanged = (event: Event) => {
      const id = (event as CustomEvent<string>).detail
      if (id) setVenueState(id)
    }
    const onVenuesChanged = () => load()

    load()
    window.addEventListener('qf-venue-changed', onVenueChanged)
    window.addEventListener('qf-venues-changed', onVenuesChanged)
    return () => {
      cancelled = true
      window.removeEventListener('qf-venue-changed', onVenueChanged)
      window.removeEventListener('qf-venues-changed', onVenuesChanged)
    }
  }, [])

  const setVenue = (id: string) => {
    localStorage.setItem('qf_venue', id)
    setVenueState(id)
    window.dispatchEvent(new CustomEvent('qf-venue-changed', { detail: id }))
  }

  return { venues, venue, setVenue }
}
