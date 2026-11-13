// 全站只读 smoke：B10 的回归入口。
// 只做页面加载与文本断言，不点任何写操作按钮，可以安全地打在 SHADOW。
//
// 用法：
//   QF_WEB_URL=https://101.43.54.190:8443 node tools/e2e/readonly-smoke.mjs
//   node tools/e2e/readonly-smoke.mjs --json
//
// 退出码：0 通过 / 1 失败 / 3 不可达（SKIP）
import http from 'node:http'
import https from 'node:https'
import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || process.env.QF_BASE_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || process.env.QF_BASE_PASSWORD || 'test'
const asJson = process.argv.includes('--json')

// 单独探测后端健康：Node 原生 fetch 不认自签证书，会把“证书不受信”误判成“不可达”。
function probeHealth(url) {
  return new Promise((resolve) => {
    const lib = url.startsWith('https') ? https : http
    const request = lib.get(
      url.replace(/\/+$/, '') + '/api/v1/health',
      { rejectUnauthorized: false, timeout: 8_000 },
      (response) => {
        response.resume()
        resolve(response.statusCode === 200)
      })
    request.on('error', () => resolve(false))
    request.on('timeout', () => { request.destroy(); resolve(false) })
  })
}

// marker 为空表示只检查“有内容、无报错、无 5xx”。
const pages = [
  { path: '/', marker: '交易驾驶舱' },
  { path: '/strategy-center', marker: '策略中心', core: true },
  { path: '/orders', marker: '订单与成交', core: true },
  { path: '/options', marker: '期权链', core: true },
  { path: '/monitor', marker: '系统监控', core: true },
  { path: '/alerts', marker: '消息中心' },
  { path: '/system-alerts', marker: '' },
  { path: '/audit', marker: '审计日志' },
  { path: '/approvals', marker: '变更审批' },
  { path: '/indicators', marker: '' },
  { path: '/manual-book', marker: '手工簿' },
  { path: '/accounting', marker: '账务与结算' },
  { path: '/scheduler', marker: '统一任务调度' },
  { path: '/calendar', marker: '' },
  { path: '/fees', marker: '' },
  { path: '/venues', marker: '' },
  { path: '/execution', marker: '' },
  { path: '/common-config', marker: '' },
  { path: '/meta', marker: '' },
]

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({
  ignoreHTTPSErrors: true,
  baseURL,
  viewport: { width: 1440, height: 900 },
})

const reachable = await probeHealth(baseURL)
if (!reachable) {
  await browser.close()
  const out = { status: 'SKIPPED', reason: `control plane unreachable: ${baseURL}`, baseURL }
  console.log(asJson ? JSON.stringify(out, null, 2) : `SKIP  ${out.reason}`)
  process.exit(3)
}

await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username, password })
const page = await context.newPage()

const results = []
for (const target of pages) {
  const errors = []
  const serverErrors = []
  const onPageError = (error) => errors.push(String(error))
  const onResponse = (response) => {
    if (response.status() >= 500) {
      serverErrors.push(`${response.status()} ${response.url()}`)
    }
  }
  page.on('pageerror', onPageError)
  page.on('response', onResponse)
  let body = ''
  let failure = ''
  let tableMismatch = ''
  try {
    await page.goto(target.path, { waitUntil: 'domcontentloaded', timeout: 45_000 })
    // The SHADOW host is heavily loaded: wait up to 10s for the page component
    // to render instead of sampling once at 1.2s.
    const deadline = Date.now() + 10_000
    do {
      await page.waitForTimeout(500)
      body = await page.locator('body').innerText()
      const ready = target.marker ? body.includes(target.marker) : body.length > 200
      if (ready) break
    } while (Date.now() < deadline)
    if (target.path === '/execution') {
      tableMismatch = await page.evaluate(() => {
        for (const table of document.querySelectorAll('table')) {
          const heads = table.querySelectorAll('thead th').length
          const firstRow = table.tBodies[0]?.rows[0]
          if (firstRow && firstRow.cells.length !== heads
              && !(firstRow.cells.length === 1 && firstRow.cells[0].colSpan >= heads)) {
            return `${heads} headers vs ${firstRow.cells.length} cells`
          }
        }
        return ''
      })
    }
  } catch (error) {
    failure = String(error).split('\n')[0]
  }
  page.off('pageerror', onPageError)
  page.off('response', onResponse)

  const markerOk = target.marker ? body.includes(target.marker) : body.length > 200
  const venueSelectorCount = target.path === '/strategy-center'
    ? await page.locator('[data-testid="venue-selector"]').count()
    : 0

  const ok = !failure && markerOk && errors.length === 0 && serverErrors.length === 0
    && venueSelectorCount === 0 && !tableMismatch
  results.push({
    path: target.path,
    core: Boolean(target.core),
    ok,
    markerOk,
    tableMismatch,
    bodyLength: body.length,
    errors,
    serverErrors,
    venueSelectorCount,
    failure,
  })
}

// W1-07: at 900px every page must stay exactly viewport-wide; wide tables
// scroll inside their card so no action becomes unreachable.
await page.setViewportSize({ width: 900, height: 900 })
for (const path of ['/dashboard', '/orders', '/strategy-center', '/alerts', '/execution']) {
  let failure = ''
  let overflow = 0
  try {
    await page.goto(path, { waitUntil: 'domcontentloaded', timeout: 45_000 })
    await page.waitForTimeout(1500)
    overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
  } catch (error) {
    failure = String(error).split('\n')[0]
  }
  results.push({
    path: `${path}@900`,
    core: false,
    ok: !failure && overflow <= 1,
    markerOk: true,
    tableMismatch: '',
    bodyLength: 0,
    errors: [],
    serverErrors: [],
    venueSelectorCount: 0,
    failure: failure || (overflow > 1 ? `page scrollWidth exceeds viewport by ${overflow}px` : ''),
  })
}

await browser.close()

const failed = results.filter((row) => !row.ok)
// 运行期间后端掉线（nginx 502）属于环境问题，不是 UI 回归：复探一次健康检查后按 SKIP 退出。
const allServerErrors = results.length > 0 && results.every((row) => row.serverErrors.length > 0)
if (allServerErrors) {
  const stillUp = await probeHealth(baseURL)
  if (!stillUp) {
    const out = {
      status: 'SKIPPED',
      reason: `backend became unhealthy during the run (nginx 502): ${baseURL}`,
      pages: results.length,
    }
    console.log(asJson ? JSON.stringify(out, null, 2) : `SKIP  ${out.reason}`)
    process.exit(3)
  }
}
const out = {
  status: failed.length === 0 ? 'PASS' : 'FAIL',
  baseURL,
  pages: results.length,
  failed: failed.length,
  results,
}
if (asJson) {
  console.log(JSON.stringify(out, null, 2))
} else {
  for (const row of results) {
    console.log(`${row.ok ? 'PASS' : 'FAIL'}  ${row.path}  (${row.bodyLength} bytes)`)
    if (!row.ok) {
      console.log(`      marker=${row.markerOk} errors=${row.errors.length} 5xx=${row.serverErrors.length} venueSelector=${row.venueSelectorCount}`)
      if (row.failure) console.log(`      ${row.failure}`)
      for (const error of [...row.errors, ...row.serverErrors].slice(0, 3)) {
        console.log(`      ${error}`)
      }
    }
  }
  console.log(`\n${results.length} 个页面，${failed.length} 个失败`)
}
process.exit(failed.length === 0 ? 0 : 1)
