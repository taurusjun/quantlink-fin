import { app, dialog, shell } from 'electron'
import crypto from 'node:crypto'
import fs from 'node:fs'
import https from 'node:https'
import path from 'node:path'

type Latest = {
  version: string
  file: string
  sha256?: string
  publishedAt?: string
}

const UPDATE_URL = process.env.QF_UPDATE_URL ?? 'https://101.43.54.190:8443/latest.json'
const INSECURE = process.env.QF_UPDATE_INSECURE !== '0'

function compare(a: string, b: string): number {
  const pa = a.split('.').map((v) => Number.parseInt(v, 10) || 0)
  const pb = b.split('.').map((v) => Number.parseInt(v, 10) || 0)
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] ?? 0) - (pb[i] ?? 0)
    if (d !== 0) return d
  }
  return 0
}

function getBuffer(url: string): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const request = https.get(url, { rejectUnauthorized: !INSECURE }, (response) => {
      if (response.statusCode && response.statusCode >= 300 && response.statusCode < 400 && response.headers.location) {
        getBuffer(response.headers.location).then(resolve).catch(reject)
        response.resume()
        return
      }
      if (response.statusCode !== 200) {
        reject(new Error(`HTTP ${response.statusCode} ${url}`))
        response.resume()
        return
      }
      const chunks: Buffer[] = []
      response.on('data', (chunk: Buffer) => chunks.push(chunk))
      response.on('end', () => resolve(Buffer.concat(chunks)))
      response.on('error', reject)
    })
    request.on('error', reject)
    request.setTimeout(15_000, () => request.destroy(new Error('update request timeout')))
  })
}

async function download(url: string, destination: string) {
  const buffer = await getBuffer(url)
  fs.writeFileSync(destination, buffer)
  return buffer
}

export async function checkForUpdates(showDialog = true) {
  const current = app.getVersion()
  try {
    const latest = JSON.parse((await getBuffer(UPDATE_URL)).toString('utf8')) as Latest
    const available = compare(latest.version, current) > 0
    if (!available) {
      if (showDialog) {
        await dialog.showMessageBox({ type: 'info', title: '检查更新', message: `已是最新版本 ${current}` })
      }
      return { available: false, current, latest: latest.version }
    }

    const fileName = `quantlink-fin-${latest.version}-${path.basename(latest.file)}`
    const destination = path.join(app.getPath('temp'), fileName)
    const buffer = await download(new URL(latest.file, UPDATE_URL).toString(), destination)
    if (latest.sha256) {
      const hash = crypto.createHash('sha256').update(buffer).digest('hex')
      if (hash !== latest.sha256) {
        throw new Error('下载包 SHA256 校验失败')
      }
    }

    if (showDialog) {
      const result = await dialog.showMessageBox({
        type: 'info',
        title: '更新已下载',
        message: `新版本 ${latest.version} 已下载`,
        detail: `安装包：${destination}\n\n测试阶段未签名，打开后需手动放行。`,
        buttons: ['稍后', '打开安装包'],
        defaultId: 1,
      })
      if (result.response === 1) {
        await shell.openPath(destination)
      }
    }
    return { available: true, current, latest: latest.version, file: destination }
  } catch (ex) {
    if (showDialog) {
      await dialog.showMessageBox({
        type: 'error',
        title: '检查更新失败',
        message: ex instanceof Error ? ex.message : String(ex),
        detail: UPDATE_URL,
      })
    }
    return { available: false, current, error: ex instanceof Error ? ex.message : String(ex) }
  }
}
