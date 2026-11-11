/**
 * W4: navigation groups, F2/F3/F8/F12 shortcuts and kiosk mode.
 * Read-only apart from opening confirmation dialogs, then Escape.
 */
import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL ?? 'https://101.43.54.190:8443'
const user = process.env.QF_BASIC_USER ?? 'test_admin'
const pass = process.env.QF_BASIC_PASS ?? 'test'

const browser = await chromium.launch({ args: ['--ignore-certificate-errors'] })
const context = await browser.newContext({
  ignoreHTTPSErrors: true,
  httpCredentials: { username: user, password: pass },
  viewport: { width: 1440, height: 900 },
})
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username: user, password: pass })
const page = await context.newPage()
const checks = {}
try {
  await page.goto(baseURL + '/', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(1500)
  checks.navItems = (await page.locator('a[href]').count()) - 1
  checks.navGroups = await page.locator('.MuiListSubheader-root').count()
  checks.navOk = checks.navItems <= 16 && checks.navGroups === 5

  await page.keyboard.press('F2')
  await page.waitForURL('**/orders', { timeout: 10_000 })
  checks.f2 = page.url().includes('/orders')

  await page.keyboard.press('F3')
  await page.waitForURL('**/manual-book', { timeout: 10_000 })
  checks.f3 = page.url().includes('/manual-book')

  await page.keyboard.press('F8')
  const cancelDialog = page.getByRole('dialog')
  await cancelDialog.waitFor({ state: 'visible', timeout: 10_000 })
  checks.f8 = (await cancelDialog.innerText()).includes('全撤')
  await page.keyboard.press('Escape')

  await page.keyboard.press('F12')
  await page.getByRole('dialog').waitFor({ state: 'visible', timeout: 10_000 })
  checks.f12 = (await page.getByRole('dialog').innerText()).includes('停止全部')
  await page.keyboard.press('Escape')

  await page.goto(baseURL + '/?kiosk=1', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(1200)
  checks.kiosk = (await page.locator('[data-testid="dashboard-page"][data-kiosk="true"]').count()) === 1
    && (await page.locator('header.MuiAppBar-root').count()) === 0

  checks.ok = Object.entries(checks).every(([key, value]) => key === 'navItems'
    || key === 'navGroups' || value === true)
} catch (error) {
  checks.error = String(error).split('\n')[0]
  checks.ok = false
}
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
