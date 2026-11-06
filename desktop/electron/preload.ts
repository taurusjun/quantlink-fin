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
  setAlwaysOnTop: (value: boolean) =>
    ipcRenderer.invoke('window:set-always-on-top', value) as Promise<boolean>,
})
