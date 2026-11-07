import { useEffect, useState } from 'react'

declare const __APP_VERSION__: string

type VersionFile = { version?: string }

export function useAppUpdate(pollMs = 60_000) {
  const [available, setAvailable] = useState(false)

  useEffect(() => {
    const current = typeof __APP_VERSION__ === 'string' ? __APP_VERSION__ : ''
    if (!current) return

    let cancelled = false
    const check = async () => {
      try {
        const response = await fetch(`/version.json?t=${Date.now()}`, { cache: 'no-store' })
        if (!response.ok) return
        const data = (await response.json()) as VersionFile
        if (!cancelled && data.version && data.version !== current) {
          setAvailable(true)
        }
      } catch {
        // keep the current page; next poll retries
      }
    }

    void check()
    const timer = window.setInterval(check, pollMs)
    const onFocus = () => { void check() }
    window.addEventListener('focus', onFocus)
    return () => {
      cancelled = true
      window.clearInterval(timer)
      window.removeEventListener('focus', onFocus)
    }
  }, [pollMs])

  return {
    available,
    reload: () => window.location.reload(),
  }
}
