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

async function check(path, expected) {
  await page.goto(path, { waitUntil: 'networkidle', timeout: 60_000 })
  await page.waitForTimeout(1_000)
  return (await page.locator('body').innerText()).includes(expected)
}

const strategyCenter = await check('/strategy-center', '策略中心')
const manualOrderEntry = (await page.locator('body').innerText()).includes('手工下单')
await page.getByRole('button', { name: '手工下单' }).click()
await page.waitForTimeout(300)
const manualDialog = (await page.locator('body').innerText()).includes('V2 手工下单')
await page.getByRole('button', { name: '取消' }).last().click()
await page.getByRole('button', { name: '新建策略' }).click()
await page.waitForTimeout(500)
const wizardBody = await page.locator('body').innerText()
const newStrategyDialog = wizardBody.includes('策略 ID 由系统分配')
  && wizardBody.includes('策略名称')
await page.getByRole('button', { name: '取消' }).last().click()
const result = {
  strategyCenter,
  manualOrderEntry,
  manualDialog,
  newStrategyDialog,
  venueSelectorCount: await page.locator('[data-testid="venue-selector"]').count(),
  orders: await check('/orders', '订单与成交'),
  options: await check('/options', '期权链'),
  monitoring: await check('/monitor', '系统监控'),
  errors,
}
console.log(JSON.stringify(result, null, 2))
await browser.close()
if (!result.strategyCenter || !result.manualOrderEntry || !result.manualDialog || !result.newStrategyDialog || result.venueSelectorCount !== 0
  || !result.orders || !result.options || !result.monitoring || errors.length > 0) {
  process.exit(1)
}
