import { expect, test } from '@playwright/test'

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
  })
})

async function settle(page: import('@playwright/test').Page) {
  await page.waitForLoadState('load')
  await page.evaluate(async () => {
    if ('fonts' in document) await document.fonts.ready
  })
  await page.waitForTimeout(150)
}

test.describe('M0 web skeleton', () => {
  test('login page', async ({ page }) => {
    await page.goto('/login')
    await expect(page.getByTestId('login-page')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('login.png', { fullPage: true })
  })

  test('trading dashboard', async ({ page }) => {
    await page.goto('/')
    await expect(page.getByTestId('dashboard-page')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('dashboard.png', { fullPage: true })
  })

  test('option chain', async ({ page }) => {
    await page.goto('/options')
    await expect(page.getByTestId('option-chain-page')).toBeVisible()
    await expect(page.getByTestId('option-chain-table')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('option-chain.png', { fullPage: true })
  })

  test('orders', async ({ page }) => {
    await page.goto('/orders')
    await expect(page.getByTestId('orders-page')).toBeVisible()
    await expect(page.getByTestId('orders-table')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('orders.png', { fullPage: true })
  })

  test('indicators', async ({ page }) => {
    await page.goto('/indicators')
    await expect(page.getByTestId('indicator-page')).toBeVisible()
    await expect(page.getByTestId('indicator-grid')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('indicators.png', { fullPage: true })
  })

  test('manual order', async ({ page }) => {
    await page.goto('/manual-book')
    await expect(page.getByTestId('manual-book-page')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('manual-order.png', { fullPage: true })
  })

  test('strategy wizard', async ({ page }) => {
    await page.goto('/strategy-center')
    await page.getByTestId('create-strategy').click()
    await expect(page.getByRole('heading', { name: '新建策略' })).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('strategy-wizard.png', { fullPage: true })
  })

  test('strategies', async ({ page }) => {
    await page.goto('/strategy-center')
    await expect(page.getByTestId('strategies-page')).toBeVisible()
    await expect(page.getByTestId('strategy-table')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('strategies.png', { fullPage: true })
  })

  test('audit', async ({ page }) => {
    await page.goto('/audit')
    await expect(page.getByTestId('audit-page')).toBeVisible()
    await expect(page.getByTestId('audit-table')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('audit.png', { fullPage: true })
  })

  test('monitoring', async ({ page }) => {
    await page.goto('/monitor')
    await expect(page.getByTestId('monitoring-page')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('monitoring.png', { fullPage: true })
  })
})
