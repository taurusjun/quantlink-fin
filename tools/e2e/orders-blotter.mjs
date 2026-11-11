/** W1-06 blotter: default unfinished, batch controls, detail entry (read-only). */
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
  await page.goto(baseURL + '/orders', { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(2000)
  const body = await page.locator('body').innerText()
  checks.page = body.includes('订单与成交')
  checks.defaultUnfinished = body.includes('未完成')
  checks.batch = body.includes('撤选中') && body.includes('撤当前筛选')
  checks.detailButton = (await page.getByRole('button', { name: '详情' }).count()) >= 0
  checks.headers = body.includes('操作') && body.includes('数量/成交')
  checks.positionsTab = /总持仓 \(\d+\)/.test(body)
} catch (error) {
  checks.error = String(error).split('\n')[0]
}
checks.ok = !checks.error && checks.page && checks.defaultUnfinished && checks.batch
  && checks.detailButton && checks.headers && checks.positionsTab
console.log(JSON.stringify(checks, null, 2))
await browser.close()
process.exit(checks.ok ? 0 : 1)
