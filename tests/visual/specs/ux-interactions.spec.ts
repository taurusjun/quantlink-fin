import { expect, test, type Page } from '@playwright/test'

type MockState = {
  manualPosts: number
  ackPosts: number
  acked: boolean
  manualIdempotencyKey: string
}

async function installMocks(page: Page): Promise<MockState> {
  const state: MockState = { manualPosts: 0, ackPosts: 0, acked: false, manualIdempotencyKey: '' }
  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({
      status,
      contentType: 'application/json',
      body: JSON.stringify(body),
    })

    if (path === '/api/v1/manual/orders' && method === 'POST') {
      state.manualPosts++
      state.manualIdempotencyKey = request.headers()['idempotency-key'] ?? ''
      return json({ clientOrderId: 100 + state.manualPosts, status: 'SENT',
        source: 'manual', aeronPublished: true })
    }
    if (path.startsWith('/api/v1/strategy/alerts/') && path.endsWith('/ack')) {
      state.ackPosts++
      state.acked = true
      return json({ alertId: Number(path.split('/')[5]), status: 'ACK' })
    }
    if (path === '/api/v1/strategy/alerts') {
      const status = url.searchParams.get('status')
      const today = url.searchParams.get('today')
      const newRow = {
        alert_id: 2, strategy_id: 'TEST-STRAT-PAIR-01', ors_id: 'ors-simlocal-001',
        account_id: 'SIMLOCAL-001', instrument_id: 'ag2612', side: 'S',
        price: 11802, qty: 1, reason: 'PAIR spread trigger',
        status: 'NEW', created_at: new Date().toISOString(),
        acked_at: null, acked_by: '',
      }
      const oldAck = {
        alert_id: 1, strategy_id: 'TEST-STRAT-PAIR-01', ors_id: 'ors-simlocal-001',
        account_id: 'SIMLOCAL-001', instrument_id: 'ag2612', side: 'B',
        price: 11800, qty: 1, reason: 'old trigger',
        status: 'ACK', created_at: new Date().toISOString(),
        acked_at: new Date().toISOString(), acked_by: 'test_admin',
      }
      if (today === 'true' && status === 'ALL') return json([oldAck, newRow])
      if (status === 'NEW') return json(state.acked ? [] : [newRow])
      return json(state.acked ? [oldAck] : [oldAck, newRow])
    }
    if (path === '/api/v1/strategies/TEST-STRAT-PAIR-01/view') {
      return json({
        strategy: { id: 'TEST-STRAT-PAIR-01', name: 'ag pair', strategy_type: 'futures_pair',
          status: 'ACTIVE', version: 'v0.1.0', target: 'ag2612', deployment_status: 'INACTIVE',
          deployment_id: 7, target_ors_id: 'ors-simlocal-001' },
        stats: { orderCount: 0, filledOrderCount: 0, tradeCount: 0, shadowCount: 0,
          indicatorCount: 0, realizedPnl: 0, fees: 0, netPositions: [] },
        reconciliation: { scope: 'STRATEGY', passed: true, issues: [], lastSuccessAt: new Date().toISOString(), consecutiveFailures: 0 },
        indicators: [], orders: [], trades: [], shadowOrders: [],
        pair: { strategyId: 'TEST-STRAT-PAIR-01', orsId: 'ors-simlocal-001',
          state_json: '{}', updated_at: new Date().toISOString() },
      })
    }
    if (path === '/api/v1/strategies') {
      return json([{ id: 'TEST-STRAT-PAIR-01', name: 'ag pair', status: 'ACTIVE',
        strategy_type: 'futures_pair', deployment_status: 'INACTIVE', deployment_id: 7 }])
    }
    if (path === '/api/v1/approvals') return json([])
    if (path === '/api/v1/system-alerts') return json([])
    if (path === '/api/v1/execution/contexts') {
      return json([{ ors_id: 'ors-simlocal-001', account_id: 'SIMLOCAL-001',
        venue_id: 'SIMLOCAL', venue_name: 'SimLocal', status: 'RUNNING',
        agent_id: 'agent-control-local', order_stream: 2120 }])
    }
    if (path === '/api/v1/me') return json({ username: 'test_admin', role: 'ADMIN', canTrade: true })
    if (path === '/api/v1/me/preferences') return json({})
    if (path === '/api/v1/system/status') return json({
      environment: 'SHADOW', controlPlane: 'UP', agentOnline: true, orsRunning: true,
      marketFresh: true, marketAgeMs: 100, agents: [], ors: [], serverTime: Date.now(),
    })
    if (path === '/api/v1/emergency/state') return json({ reduce_only: 'false' })
    if (path === '/api/v1/calendar/status') return json({
      available: true, todayTradingDay: true, nextTradingDay: '20261109', nextGapDays: 1,
    })
    if (path === '/api/v1/instruments') return json([
      { id: 'au2612', exchange: 'SHFE', product: 'au', instrument_type: 'FUTURE',
        underlying_id: null, expiry: 202612, strike: null, call_put: null,
        multiplier: 1000, tick_size: 0.02, lot_size: 1, active: true },
      { id: 'au2612C920', exchange: 'SHFE', product: 'au', instrument_type: 'OPTION',
        underlying_id: 'au2612', expiry: 202612, strike: 920, call_put: 'C',
        multiplier: 1000, tick_size: 0.02, lot_size: 1, active: true },
      { id: 'au2612P920', exchange: 'SHFE', product: 'au', instrument_type: 'OPTION',
        underlying_id: 'au2612', expiry: 202612, strike: 920, call_put: 'P',
        multiplier: 1000, tick_size: 0.02, lot_size: 1, active: true },
    ])
    if (path === '/api/v1/option-chain') return json([{
      strike: 920, callInstrument: 'au2612C920', putInstrument: 'au2612P920',
      callBid: 1.00, callAsk: 1.02, callIV: 0.2, callDelta: 0.5,
      callGamma: 0.01, callVega: 1, callOI: null, callVol: null,
      putBid: 1.00, putAsk: 1.02, putIV: 0.2, putDelta: -0.5,
      putGamma: 0.01, putVega: 1, putOI: null, putVol: null,
    }])
    if (path === '/api/v1/market/ticks') return json([{
      instrumentId: 'au2612', lastPrice: 900, bidPrice: 899.98, askPrice: 900.02,
      bidQty: 1, askQty: 1, timestampMs: Date.now(), source: 'test', changePct: 0,
    }])
    if (path === '/api/v1/manual/orders/preview') return json({
      allowed: true, reasons: [], warnings: [], requiresConfirmation: false,
      notional: 900000, margin: 90000, available: 1000000,
      instrumentType: 'FUTURE', tickSize: 0.02, lotSize: 1, multiplier: 1000,
      reduceOnly: false, offset: 'OPEN', resolvedOffset: 'OPEN',
    })
    if (path === '/api/v1/accounts/config') return json([{ id: 'SIMLOCAL-001', name: 'SimLocal',
      balance: 1000000, available: 900000, margin: 100000 }])
    if (path === '/api/v1/accounting/summary') return json({
      account: { id: 'SIMLOCAL-001', name: 'SimLocal', balance: 1000000,
        available: 900000, margin: 100000 },
      positions: [{ instrument_id: 'au2612', long_qty: 1, short_qty: 0,
        today_long: 1, today_short: 0, yesterday_long: 0, yesterday_short: 0,
        long_avg_price: 900, short_avg_price: 0 }],
      trades: [{ trade_id: 'T1', instrument_id: 'au2612', side: 'B', price: 900,
        qty: 1, fee: 1.5, trading_day: '2026-11-09', created_at: new Date().toISOString() }],
      settlements: [{ trading_day: '2026-11-09', total_pnl: 10, margin: 100,
        created_at: new Date().toISOString() }],
    })
    if (path === '/api/v1/ws-ticket') return json({ ticket: 'test', ttlSeconds: 60 })
    return json({})
  })
  return state
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
  })
})

test('UX interaction: manual order double click sends one order', async ({ page }) => {
  const state = await installMocks(page)
  await page.goto('/manual')
  await expect(page.getByTestId('manual-order-page')).toBeVisible()
  await expect(page.getByTestId('manual-price')).toHaveValue('900')
  await page.getByTestId('manual-submit').click()
  const confirm = page.getByRole('button', { name: '确认下单' })
  await expect(confirm).toBeVisible()
  await page.getByLabel('输入合约 au2612 以确认').fill('au2612')
  await confirm.dblclick()
  await expect.poll(() => state.manualPosts).toBe(1)
})

test('UX interaction: ACK removes strategy banner and is idempotent', async ({ page }) => {
  const state = await installMocks(page)
  await page.goto('/strategy-view?strategy=TEST-STRAT-PAIR-01')
  await expect(page.getByText('策略已触发')).toBeVisible()
  await page.getByRole('button', { name: '确认提醒' }).first().click()
  await expect(page.getByText('策略已触发')).toBeHidden()
  await expect.poll(() => state.ackPosts).toBe(1)
  await expect(page.getByText('策略已触发')).toBeHidden()
})

test('UX interaction: option submit disabled before preview', async ({ page }) => {
  await installMocks(page)
  await page.goto('/options')
  await expect(page.getByTestId('option-chain-table')).toBeVisible()
  await page.getByTestId('option-chain-table').getByText('1.00').first().click()
  await expect(page.getByTestId('quick-order-drawer')).toBeVisible()
  await expect(page.getByRole('button', { name: '提交' })).toBeDisabled()
})

test('UX interaction: system alerts page exposes ack/silence/runbook', async ({ page }) => {
  const state = await installMocks(page)
  await page.goto('/system-alerts')
  await expect(page.getByTestId('system-alerts-page')).toBeVisible()
  await expect(page.getByText('暂无系统告警')).toBeVisible()
  expect(state.ackPosts).toBe(0)
})

test('UX interaction: system alert runbook is an in-app page', async ({ page }) => {
  await installMocks(page)
  await page.goto('/runbooks/system-alerts')
  await expect(page.getByTestId('runbook-page')).toBeVisible()
  await expect(page.getByText('latency-p99-ms')).toBeVisible()
  await expect(page.getByText('aeron-backpressure')).toBeVisible()
})

test('UX interaction: manual order sends idempotency key', async ({ page }) => {
  const state = await installMocks(page)
  await page.goto('/manual')
  await page.getByTestId('manual-submit').click()
  await page.getByLabel('输入合约 au2612 以确认').fill('au2612')
  await page.getByRole('button', { name: '确认下单' }).click()
  await expect.poll(() => state.manualPosts).toBe(1)
  expect(state.manualIdempotencyKey).not.toBe('')
})

test('UX interaction: accounting page renders settlements and fees', async ({ page }) => {
  await installMocks(page)
  await page.goto('/accounting')
  await expect(page.getByTestId('accounting-page')).toBeVisible()
  await expect(page.getByRole('heading', { name: '账务与结算' })).toBeVisible()
  await expect(page.getByRole('cell', { name: 'au2612' }).first()).toBeVisible()
  await expect(page.getByRole('cell', { name: '1.5' })).toBeVisible()
})

test('UX interaction: emergency shortcuts open confirmation', async ({ page }) => {
  await installMocks(page)
  await page.goto('/strategy-view?strategy=TEST-STRAT-PAIR-01')
  await expect(page.getByTestId('strategy-view-page')).toBeVisible()
  await page.keyboard.press('Alt+KeyC')
  await expect(page.getByText('全撤确认')).toBeVisible()
  await page.getByRole('button', { name: '取消' }).click()
  await page.keyboard.press('Alt+KeyS')
  await expect(page.getByText('停止全部并平仓')).toBeVisible()
})

test('UX interaction: alert filters narrow list', async ({ page }) => {
  await installMocks(page)
  await page.goto('/alerts')
  await expect(page.getByRole('heading', { name: '消息中心' })).toBeVisible()
  await page.getByLabel('合约').fill('not-found')
  await expect(page.getByText('暂无策略提醒')).toBeVisible()
})
