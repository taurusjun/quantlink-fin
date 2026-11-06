export {}

declare global {
  interface Window {
    quantlink?: {
      platform: string
      versions: { electron: string; chrome: string; node: string }
      version: () => Promise<string>
      toggleWindow: () => Promise<boolean>
      openMonitor: () => Promise<boolean>
      openWindow: (route: string) => Promise<boolean>
      notify: (title: string, body: string) => Promise<boolean>
      checkUpdate: () => Promise<unknown>
      offlineSave: (kind: string, rows: unknown[]) => Promise<boolean>
      offlineLoad: (kind: string) => Promise<unknown[] | null>
      offlineStatus: () => Promise<{ available: boolean; rows: number }>
      setAlwaysOnTop: (value: boolean) => Promise<boolean>
    }
  }
}
