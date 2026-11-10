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

await page.goto('/strategy-center?q=PAIR', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByText('Pair edited MW9C01BR', { exact: true }).waitFor({ timeout: 20_000 })
await page.getByTitle('收藏').first().click()

await page.goto('/strategy-center?q=PAIR&favorite=1', {
  waitUntil: 'networkidle', timeout: 60_000,
})
await page.getByText('Pair edited MW9C01BR', { exact: true }).waitFor({ timeout: 20_000 })
const chip = await page.getByText(/\d+ \/ \d+/).first().innerText()

const downloadPromise = page.waitForEvent('download', { timeout: 15_000 })
await page.getByRole('button', { name: '导出 CSV' }).click()
const download = await downloadPromise

await page.screenshot({ path: 'docs/evidence/T-030/p2-01-strategy-list.png', fullPage: false })
console.log(JSON.stringify({ chip, download: download.suggestedFilename(), errors }, null, 2))
await browser.close()
if (!download.suggestedFilename().endsWith('.csv') || errors.length > 0) process.exit(1)
