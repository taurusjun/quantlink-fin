import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const strategyId = process.env.QF_STRATEGY_ID || 'PAIR-SIMVENUE-MW9C01BR'

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username, password })
const page = await context.newPage()
const errors = []
page.on('pageerror', (error) => errors.push(String(error)))

await page.goto(`/orders?strategyId=${encodeURIComponent(strategyId)}`, {
  waitUntil: 'networkidle', timeout: 60_000,
})
await page.getByText(`策略 ${strategyId}`, { exact: true }).waitFor({ timeout: 20_000 })

await page.getByLabel('时间').click()
await page.getByRole('option', { name: '全部' }).click()
await page.getByText('900000000028', { exact: true }).waitFor({ timeout: 20_000 })
const strategyRows = await page.getByText(strategyId, { exact: true }).count()

await page.getByRole('tab', { name: /总持仓/ }).click()
await page.getByText('TEST-001', { exact: true }).first().waitFor({ timeout: 20_000 })
const positionRows = await page.locator('table tbody tr').count()

await page.screenshot({ path: 'docs/evidence/T-030/p1-03-orders-filters.png', fullPage: false })
console.log(JSON.stringify({ strategyRows, positionRows, errors }, null, 2))
await browser.close()
if (strategyRows < 1 || positionRows < 1 || errors.length > 0) process.exit(1)
