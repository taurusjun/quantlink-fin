import { useEffect, useState } from 'react'
import { apiGet } from '../api/client'

type Me = {
  username: string
  role: string
  canTrade: boolean
}

export function useRole() {
  const [me, setMe] = useState<Me>({ username: '', role: 'VIEWER', canTrade: false })
  useEffect(() => {
    let cancelled = false
    void apiGet<Me>('/api/v1/me')
      .then((value) => { if (!cancelled) setMe(value) })
      .catch(() => { if (!cancelled) setMe({ username: '', role: 'VIEWER', canTrade: false }) })
    return () => { cancelled = true }
  }, [])
  return me
}
