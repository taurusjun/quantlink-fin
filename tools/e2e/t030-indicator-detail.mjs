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

await page.goto('/indicators', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('heading', { name: '指标中心' }).waitFor({ timeout: 20_000 })
await page.getByRole('button', { name: '详情', exact: true }).first().click()
await page.getByText(/指标详情 ·/).waitFor({ timeout: 15_000 })
await page.getByText('公式 / 参数', { exact: true }).waitFor({ timeout: 15_000 })
const body = await page.locator('body').innerText()
const hasHistory = body.includes('历史（最近') && body.includes('冻结版本')
const hasVersion = /v\d+/.test(body)

await page.screenshot({ path: 'docs/evidence/T-030/p2-03-indicator-detail.png', fullPage: false })
console.log(JSON.stringify({ hasHistory, hasVersion, errors }, null, 2))
await browser.close()
if (!hasHistory || !hasVersion || errors.length > 0) process.exit(1)
