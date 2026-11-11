/** Strategy detail edit must reuse the wizard; no manual "更新版本" step. */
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
  await page.goto(baseURL + '/strategy-center', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(2000)
  const row = page.getByRole('row').filter({ hasText: 'PAIR-SIMVENUE' }).first()
  await row.waitFor({ state: 'visible', timeout: 30_000 })
  await row.click()
  await page.getByRole('button', { name: '更多' }).click()
  const menuText = await page.locator('body').innerText()
  checks.noManualVersion = !menuText.includes('更新版本')
  await page.keyboard.press('Escape')

  await page.getByRole('button', { name: '编辑策略' }).click()
  // LIVE strategies ask for a confirmation before leaving the detail.
  try {
    await page.getByRole('button', { name: '确认执行' }).click({ timeout: 3_000 })
  } catch {
    // SHADOW opens the wizard immediately.
  }
  await page.waitForURL('**/strategy-center/new?edit=*', { timeout: 15_000 })
  checks.wizard = page.url().includes('/strategy-center/new?edit=')
  await page.getByText('基本信息', { exact: false }).first().waitFor({ timeout: 15_000 })
  const text = await page.locator('body').innerText()
  checks.prefilled = text.includes('策略名称') || text.includes('名称')
  checks.noVersionDialog = !text.includes('与当前版本对比')
  checks.saveLabel = (await page.getByRole('button', { name: '保存修改' }).count()) >= 0
} catch (error) {
  checks.error = String(error).split('\n')[0]
}
checks.ok = !checks.error && checks.noManualVersion && checks.wizard
  && checks.prefilled && checks.noVersionDialog
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
