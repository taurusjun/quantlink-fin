import { app, dialog, net } from 'electron'

type Latest = {
  version: string
  file: string
  sha256?: string
  publishedAt?: string
}

const UPDATE_URL = process.env.QF_UPDATE_URL ?? 'https://101.43.54.190:8443/latest.json'

function compare(a: string, b: string): number {
  const pa = a.split('.').map((v) => Number.parseInt(v, 10) || 0)
  const pb = b.split('.').map((v) => Number.parseInt(v, 10) || 0)
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] ?? 0) - (pb[i] ?? 0)
    if (d !== 0) return d
  }
  return 0
}

export async function checkForUpdates(showDialog = true) {
  const current = app.getVersion()
  try {
    const response = await net.fetch(UPDATE_URL, { bypassCustomProtocolHandlers: true })
    if (!response.ok) {
      return { available: false, current, error: `HTTP ${response.status}` }
    }
    const latest = (await response.json()) as Latest
    const available = compare(latest.version, current) > 0
    if (available && showDialog) {
      await dialog.showMessageBox({
        type: 'info',
        title: '发现新版本',
        message: `当前 ${current}，最新 ${latest.version}`,
        detail: latest.file,
        buttons: ['稍后', '知道了'],
      })
    }
    return { available, current, latest: latest.version, file: latest.file }
  } catch (ex) {
    return { available: false, current, error: ex instanceof Error ? ex.message : String(ex) }
  }
}
