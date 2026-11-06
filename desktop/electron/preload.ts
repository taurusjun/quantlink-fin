import { contextBridge } from 'electron'

contextBridge.exposeInMainWorld('quantlink', {
  platform: process.platform,
  versions: {
    electron: process.versions.electron,
    chrome: process.versions.chrome,
    node: process.versions.node,
  },
})
