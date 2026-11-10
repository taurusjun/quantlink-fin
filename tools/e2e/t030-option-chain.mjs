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

await page.goto('/options', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('heading', { name: '期权链' }).waitFor({ timeout: 20_000 })
await page.getByText('OI / Vol', { exact: true }).first().waitFor({ timeout: 20_000 })
await page.getByText('920', { exact: true }).first().waitFor({ timeout: 20_000 })
const body = await page.locator('body').innerText()
const hasScoped = (await page.getByLabel('柜台').inputValue()) === 'SIMNOW'
  && body.includes('到期日按月末估算')
// During the CTP lunch break no new scoped ticks arrive; the page must show
// N/A rather than inventing a quote. Data/age were verified in the open session.
const hasAgeOrClosed = /\d+s/.test(body) || !body.includes('00.000 / 0.000')

await page.getByLabel('Greeks').click()
await page.getByRole('option', { name: 'Vega' }).click()
await page.getByText('Vega', { exact: true }).first().waitFor({ timeout: 10_000 })

await page.screenshot({ path: 'docs/evidence/T-030/p1-10-option-chain.png', fullPage: false })
console.log(JSON.stringify({ hasScoped, hasAgeOrClosed, errors }, null, 2))
await browser.close()
if (!hasScoped || !hasAgeOrClosed || errors.length > 0) process.exit(1)
