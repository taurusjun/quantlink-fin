/** W1/W3/W4 cockpit visibility checks (read-only). */
import { chromium } from '@playwright/test'
const baseURL = process.env.QF_WEB_URL ?? 'https://101.43.54.190:8443'
const browser = await chromium.launch({ args: ['--ignore-certificate-errors'] })
const context = await browser.newContext({
  ignoreHTTPSErrors: true,
  httpCredentials: { username: 'test_admin', password: 'test' },
  viewport: { width: 1440, height: 900 },
})
await context.addInitScript(() => localStorage.setItem('qf_basic_auth', btoa('test_admin:test')))
const page = await context.newPage()
const checks = {}
try {
  await page.goto(baseURL + '/', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(2000)
  const body = await page.locator('body').innerText()
  checks.kpi = body.includes('今日委托') && body.includes('未归属')
  checks.freshness = body.includes('账户快照')
  checks.riskKpi = body.includes('风控额度') && !/风控额度\s*—/.test(body)

  const venueChip = page.locator('header').getByText(/柜台 \d+\/\d+/).first()
  await venueChip.waitFor({ state: 'visible', timeout: 20_000 })
  checks.venueChip = true
  await venueChip.click()
  checks.venueMenu = (await page.locator('body').innerText()).includes('逐柜台健康')
  await page.keyboard.press('Escape')

  await page.getByText('未归属', { exact: true }).first().click()
  await page.waitForURL('**/strategy-center?tab=unassigned', { timeout: 10_000 })
  await page.waitForTimeout(1500)
  let unassignedBody = await page.locator('body').innerText()
  if (!unassignedBody.includes('未分配') && !unassignedBody.includes('未归属')) {
    // The tab query may need a reload on a slow host.
    await page.reload({ waitUntil: 'domcontentloaded' })
    await page.waitForTimeout(1500)
    unassignedBody = await page.locator('body').innerText()
  }
  checks.unassignedDrilldown = unassignedBody.includes('未分配')
    || unassignedBody.includes('未归属')

  await page.goto(baseURL + '/strategy-center', { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(1500)
  const row = page.getByRole('row').filter({ hasText: 'PAIR-SIMVENUE' }).first()
  await row.waitFor({ state: 'visible', timeout: 30_000 })
  await row.click()
  await page.waitForTimeout(1500)
  const detail = await page.locator('body').innerText()
  checks.singleRunState = detail.includes('运行中') || detail.includes('INACTIVE') || detail.includes('ACTIVE')
  checks.pnlBasis = detail.includes('运行体上报') && detail.includes('账户权威')
} catch (error) {
  checks.error = String(error).split('\n')[0]
}
checks.ok = !checks.error && checks.kpi && checks.freshness && checks.riskKpi && checks.venueChip
  && checks.venueMenu && checks.unassignedDrilldown && checks.singleRunState && checks.pnlBasis
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
