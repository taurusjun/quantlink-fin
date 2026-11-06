import { contextBridge, ipcRenderer } from 'electron'

contextBridge.exposeInMainWorld('quantlink', {
  platform: process.platform,
  versions: {
    electron: process.versions.electron,
    chrome: process.versions.chrome,
    node: process.versions.node,
  },
  version: () => ipcRenderer.invoke('app:version') as Promise<string>,
  toggleWindow: () => ipcRenderer.invoke('window:toggle') as Promise<boolean>,
  openMonitor: () => ipcRenderer.invoke('monitor:open') as Promise<boolean>,
  openWindow: (route: string) => ipcRenderer.invoke('window:open-route', route) as Promise<boolean>,
  notify: (title: string, body: string) =>
    ipcRenderer.invoke('alert:notify', title, body) as Promise<boolean>,
  checkUpdate: () => ipcRenderer.invoke('update:check'),
  offlineSave: (kind: string, rows: unknown[]) =>
    ipcRenderer.invoke('offline:save', kind, rows) as Promise<boolean>,
  offlineLoad: (kind: string) =>
    ipcRenderer.invoke('offline:load', kind) as Promise<unknown[] | null>,
  offlineStatus: () =>
    ipcRenderer.invoke('offline:status') as Promise<{ available: boolean; rows: number }>,
  setAlwaysOnTop: (value: boolean) =>
    ipcRenderer.invoke('window:set-always-on-top', value) as Promise<boolean>,
})
