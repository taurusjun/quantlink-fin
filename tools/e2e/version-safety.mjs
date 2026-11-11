/** W2 version form, diff and carry guard (read-only, no deploy). */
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
  await page.getByRole('menuitem', { name: '更新版本' }).click()
  // LIVE strategies ask for an explicit live confirmation before the form opens.
  const liveConfirm = page.getByRole('button', { name: '确认执行' })
  try {
    await liveConfirm.waitFor({ state: 'visible', timeout: 3_000 })
    await liveConfirm.click()
  } catch {
    // SHADOW opens the version dialog directly.
  }
  const dialog = page.getByRole('dialog')
  await dialog.waitFor({ state: 'visible', timeout: 15_000 })
  const text = await dialog.innerText()
  checks.diff = text.includes('与当前版本对比')
  checks.carry = text.includes('带仓升级')
  checks.noImplicitStop = text.includes('保留持仓') || text.includes('需输入策略 ID 确认')
  await page.keyboard.press('Escape')
} catch (error) {
  checks.error = String(error).split('\n')[0]
}
checks.ok = !checks.error && checks.diff && checks.carry && checks.noImplicitStop
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
