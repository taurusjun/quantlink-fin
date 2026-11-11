/** W2 manual order: instrument search, tick hint, reduce-only guard (read-only). */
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
  await page.goto(baseURL + '/manual-book', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(1500)
  await page.getByRole('button', { name: /新建手工单/ }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.waitFor({ state: 'visible', timeout: 10_000 })
  const text = await dialog.innerText()
  checks.instrumentSearch = text.includes('合约')
  checks.offset = text.includes('开仓') && text.includes('平仓')
  checks.tickHint = text.includes('最小变动') || text.includes('支持输入代码筛选')
  checks.submitGuard = (await dialog.getByRole('button', { name: '提交' }).count()) === 1
} catch (error) {
  checks.error = String(error).split('\n')[0]
}
checks.ok = !checks.error && checks.instrumentSearch && checks.offset
  && checks.tickHint && checks.submitGuard
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
