import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username, password })
const page = await context.newPage()
const errors = []
page.on('pageerror', (error) => errors.push(String(error)))

await page.goto('/strategy-center', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('button', { name: '手工下单' }).click()
await page.getByText('V2 手工下单', { exact: true }).waitFor({ timeout: 15_000 })
await page.getByLabel('合约').fill('au2612')
await page.getByLabel('价格').fill('839.00')
await page.getByLabel('数量').fill('1')

const responsePromise = page.waitForResponse(
  (response) => response.url().includes('/api/v1/manual/orders/preview')
    && response.request().method() === 'POST',
  { timeout: 30_000 })
await page.getByRole('button', { name: '预览', exact: true }).click()
const response = await responsePromise
const preview = await response.json()
await page.getByText(/名义 .* 保证金/).waitFor({ timeout: 15_000 })

await page.screenshot({ path: 'docs/evidence/T-030/p1-02-manual-order-preview.png', fullPage: false })
console.log(JSON.stringify({
  status: response.status(),
  allowed: preview.allowed,
  requiresConfirmation: preview.requiresConfirmation,
  notional: preview.notional,
  margin: preview.margin,
  exchange: preview.exchange,
  reasons: preview.reasons,
  errors,
}, null, 2))
await browser.close()
if (!response.ok() || typeof preview.notional !== 'number' || errors.length > 0) process.exit(1)
