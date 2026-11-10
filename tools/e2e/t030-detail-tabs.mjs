import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const strategyId = process.env.QF_STRATEGY_ID || 'SIMNOW-NIGHT-OPT'

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
}, { username, password })
const page = await context.newPage()
const errors = []
page.on('pageerror', (error) => errors.push(String(error)))

await page.goto('/strategy-center', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByText(strategyId, { exact: true }).first().click()
await page.getByText('策略指标', { exact: true }).waitFor({ timeout: 30_000 })

const tabs = ['PnL', '风险', '对账', '日志']
const visible = {}
for (const tab of tabs) {
  await page.getByRole('tab', { name: new RegExp(`^${tab}`) }).click()
  await page.waitForTimeout(800)
  visible[tab] = (await page.locator('body').innerText()).length > 0
}

await page.getByRole('tab', { name: /^PnL/ }).click()
await page.getByText('PnL 曲线（Agent 快照）', { exact: true }).waitFor({ timeout: 15_000 })
const pnlHistoryRows = await page.locator('table').last().locator('tbody tr').count()

await page.screenshot({ path: 'docs/evidence/T-030/p1-01-strategy-detail-tabs.png', fullPage: false })
console.log(JSON.stringify({ tabs: visible, pnlHistoryRows, errors }, null, 2))
await browser.close()
if (errors.length > 0 || Object.values(visible).some((value) => !value)) process.exit(1)
