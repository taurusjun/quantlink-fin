import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const tradeId = process.env.QF_E2E_CLAIM_TRADE || 'T030-E2E-CLAIM'

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username, password })
const page = await context.newPage()
await page.goto('/strategy-center', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('tab', { name: /未分配/ }).click()
await page.waitForTimeout(800)
const row = page.locator('tr', { hasText: tradeId })
const seen = await row.count()
await row.getByRole('button', { name: '认领' }).click()
await page.getByRole('button', { name: '确认认领' }).click()
await page.waitForTimeout(1_500)
const body = await page.locator('body').innerText()
const claimed = !body.includes(tradeId) || body.includes('未分配为 0')
console.log(JSON.stringify({ tradeId, seen, claimed }, null, 2))
await browser.close()
if (seen !== 1 || !claimed) process.exit(1)
