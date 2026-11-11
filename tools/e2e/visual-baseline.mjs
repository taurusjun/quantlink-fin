/**
 * Visual baseline at 1440/1280/900 for the three core trading pages.
 *
 * First run (or QF_VISUAL_UPDATE=1) writes docs/evidence/visual-baseline.
 * Reference snapshots are not compared by default because live PnL/timestamps
 * change every second. Set QF_VISUAL_COMPARE=1 to compare SHA-256 and fail on
 * a changed viewport; the CI gate is the stable layout spec instead.
 * Set QF_WEB_URL (default https://101.43.54.190:8443) and basic auth via
 * QF_BASIC_USER/QF_BASIC_PASS.
 */
import { chromium } from '@playwright/test'
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const baseURL = process.env.QF_WEB_URL ?? 'https://101.43.54.190:8443'
const user = process.env.QF_BASIC_USER ?? 'test_admin'
const pass = process.env.QF_BASIC_PASS ?? 'test'
const update = process.env.QF_VISUAL_UPDATE === '1'
const compare = process.env.QF_VISUAL_COMPARE === '1'
const widths = [1920, 1440, 1280, 900]
const pages = [
  ['/dashboard', 'dashboard'],
  ['/orders', 'orders'],
  ['/strategy-center', 'strategy-center'],
]
const root = 'docs/evidence/visual-baseline'

const browser = await chromium.launch({ args: ['--ignore-certificate-errors'] })
const results = []
for (const width of widths) {
  const context = await browser.newContext({
    ignoreHTTPSErrors: true,
    httpCredentials: { username: user, password: pass },
    viewport: { width, height: 900 },
  })
  await context.addInitScript(({ username, password }) => {
    localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
  }, { username: user, password: pass })
  const page = await context.newPage()
  for (const [path, slug] of pages) {
    await page.goto(baseURL + path, { waitUntil: 'domcontentloaded', timeout: 45_000 })
    await page.waitForTimeout(2000)
    const buffer = await page.screenshot({ fullPage: false })
    const dir = join(root, String(width))
    mkdirSync(dir, { recursive: true })
    const file = join(dir, `${slug}.png`)
    const hash = createHash('sha256').update(buffer).digest('hex')
    if (!existsSync(file) || update) {
      writeFileSync(file, buffer)
      results.push({ width, path, status: 'WRITE', hash })
    } else if (!compare) {
      results.push({ width, path, status: 'SKIP', hash })
    } else {
      const expected = createHash('sha256').update(readFileSync(file)).digest('hex')
      results.push({ width, path, status: expected === hash ? 'PASS' : 'FAIL', hash })
    }
  }
  await context.close()
}
await browser.close()

const failed = results.filter((row) => row.status === 'FAIL')
for (const row of results) console.log(`${row.status}  ${row.width}px ${row.path}`)
console.log(`\n${results.length} shots, ${failed.length} changed`)
process.exit(failed.length === 0 ? 0 : 1)
