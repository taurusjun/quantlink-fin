import { useEffect, useState } from 'react'

export type Venue = {
  id: string
  name: string
  type: string
  enabled: boolean
  detail: string
  accountId?: string
  venueId?: string
  orsId?: string
  agentId?: string
}

const FALLBACK: Venue[] = [
  { id: 'ors-simlocal-001', name: 'SIMLOCAL-001 · SimLocal', type: 'SIM',
    enabled: true, detail: '进程内 ORS', accountId: 'SIMLOCAL-001',
    venueId: 'SIMLOCAL', orsId: 'ors-simlocal-001', agentId: 'agent-control-local' },
]

export function useVenues() {
  const [venues, setVenues] = useState<Venue[]>(FALLBACK)
  const [venue, setVenueState] = useState(() => localStorage.getItem('qf_venue') ?? 'ors-simlocal-001')

  useEffect(() => {
    let cancelled = false

    const load = () => {
      const token = localStorage.getItem('qf_basic_auth')
      const headers: Record<string, string> = token ? { Authorization: `Basic ${token}` } : {}
      Promise.all([
        fetch('/api/v1/execution/contexts', { headers }).then((response) => response.ok ? response.json() : null),
        fetch('/api/v1/me/preferences', { headers }).then((response) => response.ok ? response.json() : null),
      ])
        .then(([rows, prefs]: [Array<Record<string, unknown>> | null,
          { preferredOrsId?: string; preferredAccountId?: string } | null]) => {
          if (cancelled) return
          const contexts = (rows ?? []).map((row) => ({
            id: String(row.ors_id),
            name: `${row.account_id} · ${row.venue_name ?? row.venue_id}`,
            type: String(row.venue_id),
            enabled: 'RUNNING' === String(row.status),
            detail: `${row.agent_id} · order ${row.order_stream}`,
            accountId: String(row.account_id),
            venueId: String(row.venue_id),
            orsId: String(row.ors_id),
            agentId: String(row.agent_id),
          }))
          if (contexts.length > 0) {
            setVenues(contexts)
            const current = prefs?.preferredOrsId
              || contexts.find((item) => item.accountId === prefs?.preferredAccountId)?.id
              || localStorage.getItem('qf_venue') || ''
            const selected = contexts.find((item) => item.id === current)
            if (!selected || !selected.enabled) {
              const fallback = contexts.find((item) => item.enabled)
              if (fallback) {
                localStorage.setItem('qf_venue', fallback.id)
                setVenueState(fallback.id)
              }
            }
            return
          }
          return fetch('/api/v1/exchanges', { headers })
            .then((response) => (response.ok ? response.json() : null))
            .then((data: Array<Record<string, unknown>> | null) => {
              if (cancelled || !data?.length) return
              const venues = data.map((row) => ({
                id: String(row.id), name: String(row.name), type: String(row.type),
                enabled: Boolean(row.enabled), detail: String(row.detail),
                venueId: String(row.id), orsId: undefined,
              }))
              setVenues(venues)
              const fallback = venues.find((item) => item.enabled)
              if (fallback) {
                localStorage.setItem('qf_venue', fallback.id)
                setVenueState(fallback.id)
              }
            })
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
    const token = localStorage.getItem('qf_basic_auth')
    void fetch('/api/v1/me/preferences', {
      method: 'PUT',
      headers: {
        ...(token ? { Authorization: `Basic ${token}` } : {}),
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        preferredOrsId: id,
        preferredAccountId: venues.find((item) => item.id === id)?.accountId ?? '',
      }),
    }).catch(() => { /* localStorage remains fallback */ })
  }

  return { venues, venue, setVenue }
}
