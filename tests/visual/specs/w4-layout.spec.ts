import { expect, test, type Page } from '@playwright/test'

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
  })
})

const settle = async (page: Page) => {
  await page.waitForLoadState('load')
  await page.waitForTimeout(1200)
}

test.describe('W4 trading layout invariants', () => {
  test('navigation has 5 groups and at most 16 entries', async ({ page }) => {
    await page.goto('/')
    await expect(page.getByTestId('dashboard-page')).toBeVisible({ timeout: 30_000 })
    await settle(page)
    expect(await page.locator('.MuiListSubheader-root').count()).toBe(5)
    expect(await page.locator('a[href]').count()).toBeLessThanOrEqual(17) // + skip link
  })

  test('no page-level horizontal scroll at the active viewport', async ({ page }) => {
    for (const path of ['/dashboard', '/orders', '/strategy-center', '/alerts', '/execution']) {
      await page.goto(path)
      await page.waitForTimeout(1200)
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth - window.innerWidth)
      expect(overflow, `${path} widened the page`).toBeLessThanOrEqual(1)
    }
  })

  test('kiosk hides the app chrome and compacts the dashboard', async ({ page }) => {
    await page.goto('/?kiosk=1')
    const dashboard = page.locator('[data-testid="dashboard-page"]')
    await expect(dashboard).toHaveAttribute('data-kiosk', 'true', { timeout: 30_000 })
    expect(await page.locator('header.MuiAppBar-root').count()).toBe(0)
  })
})
