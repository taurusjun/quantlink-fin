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

await page.goto('/manual-book', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('heading', { name: '手工簿' }).waitFor({ timeout: 20_000 })
await page.getByText('SIMVENUE-001', { exact: true }).first().waitFor({ timeout: 20_000 })
await page.getByText('au2612C920 · SHFE', { exact: true }).first().waitFor({ timeout: 20_000 })

await page.getByRole('button', { name: '平仓', exact: true }).first().click()
await page.getByText('手工簿平仓 · au2612C920', { exact: true }).waitFor({ timeout: 15_000 })
const previewButton = page.getByRole('button', { name: '预览', exact: true })
const submitButton = page.getByRole('button', { name: '提交平仓', exact: true })
const dialogOk = await previewButton.isVisible() && await submitButton.isDisabled()
await page.getByRole('button', { name: '取消', exact: true }).last().click()

await page.getByRole('tab', { name: /订单/ }).click()
await page.getByText('900000000023', { exact: true }).waitFor({ timeout: 15_000 })

await page.screenshot({ path: 'docs/evidence/T-030/p1-09-manual-book.png', fullPage: false })
console.log(JSON.stringify({ dialogOk, errors }, null, 2))
await browser.close()
if (!dialogOk || errors.length > 0) process.exit(1)
