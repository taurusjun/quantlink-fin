import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(() => {
  localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
})
const page = await context.newPage()
const errors = []
page.on('pageerror', (error) => errors.push(String(error)))

await page.goto('/strategy-center/new', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('heading', { name: '新建策略' }).waitFor()
await page.getByLabel('策略名称').fill('TEST-STRATEGY')
for (let i = 0; i < 3; i += 1) {
  await page.getByRole('button', { name: '下一步' }).click()
}
const wizard = await page.locator('body').innerText()
const indicatorStep = wizard.includes('引用指标') && wizard.includes('覆盖全局通用配置')

await page.goto('/manual-book', { waitUntil: 'networkidle', timeout: 60_000 })
await page.getByRole('button', { name: '新建手工单' }).click()
const manualDialog = (await page.locator('body').innerText()).includes('新建手工单')
await page.getByRole('button', { name: '取消' }).last().click()

await page.goto('/strategy-center', { waitUntil: 'networkidle', timeout: 60_000 })
const body = await page.locator('body').innerText()
const emergencyMenu = body.includes('应急') && !(await page.getByRole('button', { name: '全撤' }).count())
const closedReminder = body.includes('已收盘')
const activationEntry = (await page.getByRole('button', { name: '激活', exact: true }).count()) > 0

console.log(JSON.stringify({
  indicatorStep, manualDialog, emergencyMenu, closedReminder, activationEntry, errors,
}, null, 2))
await browser.close()
if (!indicatorStep || !manualDialog || !emergencyMenu || !closedReminder || errors.length) process.exit(1)
