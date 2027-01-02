import { expect, test, type Page } from '@playwright/test'

const FIXED_TIME = new Date('2027-01-02T10:30:00+08:00')
const BASELINE_PROJECTS = new Set(['web-dark-1440x900', 'web-dark-1920x1080'])

const SYSTEM_STATUS = {
  deployEnv: '',
  environment: '',
  controlPlane: 'UP',
  agentOnline: true,
  orsRunning: true,
  marketFresh: false,
  marketAgeMs: 4200,
  agents: [],
  ors: [],
  serverTime: FIXED_TIME.getTime(),
}

async function installDeterministicPage(page: Page, deployEnv: 'shadow' | 'prod' | 'other') {
  await page.clock.setFixedTime(FIXED_TIME)
  await page.addInitScript(() => {
    const NativeWebSocket = window.WebSocket
    class QuietWebSocket {
      static CONNECTING = 0
      static OPEN = 1
      static CLOSING = 2
      static CLOSED = 3
      readyState = 0
      onopen: ((event: Event) => void) | null = null
      onmessage: ((event: MessageEvent) => void) | null = null
      onerror: ((event: Event) => void) | null = null
      onclose: ((event: CloseEvent) => void) | null = null
      constructor(_url: string, _protocols?: string | string[]) {
        void NativeWebSocket
      }
      close() { this.readyState = QuietWebSocket.CLOSED }
      send() { /* mock: do not send */ }
      addEventListener() { /* mock */ }
      removeEventListener() { /* mock */ }
    }
    // @ts-expect-error test-only quiet websocket stub
    window.WebSocket = QuietWebSocket
  })

  // Fallback first; Playwright resolves the most recently registered matching route first.
  await page.route('**/api/v1/**', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: '[]',
  }))
  await page.route('**/version.json**', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: '{}',
  }))
  await page.route('**/api/v1/health', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({
      status: 'UP',
      service: 'quantlink-fin-control-plane',
      deployEnv: deployEnv === 'other' ? 'staging' : deployEnv,
      time: '2027-01-02T02:30:00Z',
    }),
  }))
  await page.route('**/api/v1/system/status', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({
      ...SYSTEM_STATUS,
      deployEnv: deployEnv === 'other' ? 'staging' : deployEnv,
      environment: deployEnv === 'prod' ? 'LIVE' : 'SHADOW',
    }),
  }))
  await page.route('**/api/v1/me', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ username: 'test_admin', role: 'ADMIN', canTrade: true }),
  }))
  await page.route('**/api/v1/broker-test', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ enabled: false }),
  }))
  await page.route('**/api/v1/calendar/status', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ todayTradingDay: true, nextTradingDay: '2027-01-04', nextGapDays: 0 }),
  }))
  await page.route('**/api/v1/calendar/session-clock**', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({
      closed: false,
      trading: true,
      message: '日盘交易中',
      activeSession: 'day',
      activeLabel: '日盘',
      minutesToClose: 120,
      nextOpen: null,
      nextOpenLabel: null,
      sessions: [{ type: 'day', label: '日盘', start: '09:00', end: '15:00', active: true, tradable: true }],
    }),
  }))
  await page.route('**/api/v1/calendar/post-close', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ asOf: '2027-01-02T10:30:00+08:00', positionCount: 0, positions: [], accounts: [], sessions: [] }),
  }))
  await page.route('**/api/v1/emergency/state', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ reduceOnly: false }),
  }))
  await page.route('**/api/v1/strategy/alerts**', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: '[]',
  }))
}

async function settle(page: Page) {
  await page.evaluate(async () => {
    if ('fonts' in document) await document.fonts.ready
  })
  await page.waitForTimeout(150)
}

function maybeSkipOutsideBaselineProjects() {
  if (!BASELINE_PROJECTS.has(test.info().project.name)) test.skip()
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('qf_basic_auth', btoa('test_admin:test')))
})

test.describe.configure({ timeout: 90_000 })

test.describe('deploy environment identity', () => {
  test('shadow login shows 测试环境 · SHADOW', async ({ page }) => {
    maybeSkipOutsideBaselineProjects()
    await installDeterministicPage(page, 'shadow')
    await page.goto('/login', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('login-deploy-env')).toBeVisible()
    await expect(page.getByTestId('login-deploy-env')).toContainText('测试环境 · SHADOW')
    await expect(page.getByTestId('login-shadow-warning')).toContainText('模拟数据')
    await expect(page.getByTestId('login-prod-warning')).toHaveCount(0)
    await expect(page).toHaveTitle(/^\[测试\]/)
    expect(await page.evaluate(() => document.documentElement.dataset.deployEnv)).toBe('shadow')
    await settle(page)
    await expect(page).toHaveScreenshot('deploy-env-login-shadow.png', { fullPage: true })
  })

  test('prod login shows 正式环境 · PROD', async ({ page }) => {
    maybeSkipOutsideBaselineProjects()
    await installDeterministicPage(page, 'prod')
    await page.goto('/login', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('login-deploy-env')).toBeVisible()
    await expect(page.getByTestId('login-deploy-env')).toContainText('正式环境 · PROD')
    await expect(page.getByTestId('login-prod-warning')).toContainText('真实资金')
    await expect(page.getByTestId('login-shadow-warning')).toHaveCount(0)
    await expect(page).toHaveTitle(/^\[正式\]/)
    expect(await page.evaluate(() => document.documentElement.dataset.deployEnv)).toBe('prod')
    await settle(page)
    await expect(page).toHaveScreenshot('deploy-env-login-prod.png', { fullPage: true })
  })

  test('unknown deployEnv fails closed and never defaults to shadow', async ({ page }) => {
    maybeSkipOutsideBaselineProjects()
    await installDeterministicPage(page, 'other')
    await page.goto('/login', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('login-deploy-env')).toContainText('部署环境未知')
    await expect(page.getByTestId('login-deploy-env')).not.toContainText('测试环境')
    await expect(page).toHaveTitle(/^\[环境未知\]/)
    expect(await page.evaluate(() => document.documentElement.dataset.deployEnv)).toBe('unknown')
  })

  test('shadow shell shows deployment badge separately from trading env', async ({ page }) => {
    maybeSkipOutsideBaselineProjects()
    await installDeterministicPage(page, 'shadow')
    await page.goto('/monitor', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('app-deploy-env')).toBeVisible()
    await expect(page.getByTestId('app-deploy-env')).toContainText('测试 · SHADOW')
    await expect(page.getByTestId('trading-env-chip')).toContainText('交易 SHADOW')
    await expect(page).toHaveTitle(/^\[测试\]/)
    await expect(page.getByText('系统监控')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('deploy-env-shell-shadow.png', { fullPage: true })
  })

  test('prod shell shows deployment badge separately from trading env', async ({ page }) => {
    maybeSkipOutsideBaselineProjects()
    await installDeterministicPage(page, 'prod')
    await page.goto('/monitor', { waitUntil: 'domcontentloaded' })
    await expect(page.getByTestId('app-deploy-env')).toBeVisible()
    await expect(page.getByTestId('app-deploy-env')).toContainText('正式 · PROD')
    await expect(page.getByTestId('trading-env-chip')).toContainText('交易 LIVE')
    await expect(page).toHaveTitle(/^\[正式\]/)
    await expect(page.getByText('系统监控')).toBeVisible()
    await settle(page)
    await expect(page).toHaveScreenshot('deploy-env-shell-prod.png', { fullPage: true })
  })
})
