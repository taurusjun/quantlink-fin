import { expect, test, type Page } from '@playwright/test'

/**
 * Option quote panel (T-063) layout and read-only checks.
 *
 * The panel reads `/api/v1/option-panel/**` plus the runtime's `option_panel`
 * event, and never posts anything. These tests install a deterministic chain
 * snapshot and drive the real pages, so they pass without a live quote feed.
 */

const FORWARD = 10_910
const STRIKES = [10_600, 10_800, 10_900, 11_000, 11_200, 11_400]
/** A strike grid tall enough to overflow the scroll box, for the centring test. */
const WIDE_STRIKES = Array.from({ length: 40 }, (_, index) => 9_400 + index * 100)

/**
 * A fitted curve in the runtime's wire format: eleven points from -10% to +10%
 * of the forward, following a shallow smile. The instant curve sits a little
 * below the skeleton, as a residual that pulls the wings down would.
 */
function fitCurve(normal = true) {
  const ks = Array.from({ length: 11 }, (_, index) => -0.10 + index * 0.02)
  const strikes = ks.map((k) => Number((FORWARD * Math.exp(k)).toFixed(4)))
  const raw = ks.map((k) => 0.58 + 0.9 * Math.abs(k) + 6 * k * k)
  const instant = normal ? raw.map((vol, index) => vol + 0.004 * Math.sin(index)) : [...raw]
  return {
    atMs: Date.now() - 2_000,
    fitted: true,
    normal,
    residualOff: !normal,
    alpha: 1,
    pointsInDomain: 10,
    pointsAtm: 6,
    liquidPoints: normal ? 12 : 4,
    liquidLeft: normal ? 6 : 1,
    liquidRight: normal ? 6 : 1,
    medianSpread: normal ? 0.0018 : 0.012,
    spreadCap: 0.0035,
    forward: FORWARD,
    tau: 0.0466,
    k: ks,
    strikes,
    raw,
    instant,
  }
}

/**
 * A scheme-D centre in the runtime's wire format: the same grid as the curve,
 * a band of one vol point at the money that widens to the wings, and in the
 * last grid point a tick-floored band far too wide to draw.
 */
function centerCurve(status: 'READY' | 'WARMING' | 'SEEDING' | 'UNSUPPORTED' | 'OFFLINE' = 'READY') {
  if (status === 'OFFLINE') return { status, error: 'no frame from the centre service' }
  if (status === 'UNSUPPORTED') {
    return { status, error: 'no research sessions for product xx' }
  }
  if (status === 'SEEDING') return { status, product: 'ag', halfLifeS: 33_300 }
  const curve = fitCurve(true)
  const thetaC = curve.k.map((k, index) => index === curve.k.length - 1 ? 3.2 : 0.01 + 0.2 * k * k)
  return {
    status,
    product: 'ag',
    halfLifeS: 33_300,
    floorLag: 0.0025,
    floorLoo: 0.0003,
    spreadRef: 0.0021,
    thin: false,
    spreadMult: 1.5,
    atMs: Date.now() - 20_000,
    tradingDay: '2026-12-08',
    seedDay: '2026-12-01',
    records: 640,
    forward: FORWARD,
    tau: 0.0466,
    z: 2.1,
    sLag: Array(12).fill(0.004),
    sLoo: Array(12).fill(0.001),
    k: curve.k,
    strikes: curve.strikes,
    center: curve.raw.map((vol) => vol + 0.002),
    thetaC,
  }
}

/** A chain snapshot in the exact wire format the runtime publishes. */
function chain(strikes: number[] = STRIKES, fitted = true,
               center: ReturnType<typeof centerCurve> | null = centerCurve()) {
  const options = strikes.flatMap((strike) => [true, false].map((call) => {
    const distance = Math.abs(strike - FORWARD) / FORWARD
    const vol = 0.58 + distance * 0.9
    const intrinsic = call ? Math.max(0, FORWARD - strike) : Math.max(0, strike - FORWARD)
    const mid = intrinsic + FORWARD * vol * 0.45
    return {
      instrumentId: `ag2701${call ? 'C' : 'P'}${strike}`,
      call,
      strike,
      bid: Number((mid - 1.5).toFixed(1)),
      bidQty: 4,
      ask: Number((mid + 1.5).toFixed(1)),
      askQty: 3,
      bidVol: call ? vol - 0.002 : vol - 0.001,
      askVol: vol + 0.004,
      midVol: vol + 0.001,
      crossed: false,
      last: Number(mid.toFixed(1)),
      volume: 120,
      openInterest: 900,
      upperLimit: 3025,
      lowerLimit: 0.5,
      eventTimeMs: Date.now() - 1_500,
      ageMs: 1_500,
      centerVol: vol + 0.001,
      thetaC: 0.01,
      bandVol: 0.01 + 1.5 * 0.003,
    }
  }))
  return {
    type: 'option_panel',
    chainId: 'ag2701',
    version: 42,
    publishedAt: Date.now() - 300,
    tradingDay: 20261208,
    expiryDate: '2026-12-25',
    years: 0.0466,
    rate: 0.02,
    expectedTicks: true,
    futures: {
      instrumentId: 'ag2701',
      bid: FORWARD - 1, bidQty: 40, ask: FORWARD + 1, askQty: 12,
      mid: FORWARD, last: FORWARD - 0.5,
      volume: 35_719, openInterest: 24_378,
      eventTimeMs: Date.now() - 1_200, ageMs: 1_200, ticks: 148,
    },
    feed: { state: 'UP', lastError: '', sessions: 1, downSinceMs: null },
    bootstrap: {
      atMs: Date.now() - 60_000, millis: 611, error: '',
      redisContracts: 239, redisKept: 233, feedNewer: 2, sameBook: 4, onlyFeed: 0,
    },
    alarms: [],
    options,
    fit: fitCurve(fitted),
    center,
    ageMs: 300,
  }
}

const summary = {
  chain_id: 'ag2701',
  underlying_id: 'ag2701',
  trading_day: 20261208,
  expiry_date: '2026-12-25',
  version: 42,
  published_at: new Date().toISOString(),
  received_at: new Date().toISOString(),
  contract_count: STRIKES.length * 2,
  ageMs: 300,
}

async function install(page: Page, snapshot: ReturnType<typeof chain>) {
  await page.addInitScript(() => {
    localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
  })
  await page.route('**/api/v1/me', (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ username: 'test_admin', role: 'admin' }),
  }))
  await page.route('**/api/v1/ws-ticket', (route) => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify({ ticket: 'test' }),
  }))
  await page.route('**/api/v1/option-panel', (route) => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify([summary]),
  }))
  await page.route('**/api/v1/option-panel/ag2701', (route) => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify(snapshot),
  }))
  await page.route('**/api/v1/option-panel/ag2701/session-trades**', route => route.fulfill({
    json: { chainId: 'ag2701', sessionStart: Date.now(), nextSessionStart: null, items: [], truncated: false },
  }))
  // no centre adjustment unless a test installs one
  await page.route('**/api/v1/option-panel/centre-adjustments/**', (route) => route.fulfill({
    status: 200, contentType: 'application/json',
    body: route.request().url().includes('/history') ? '[]'
      : JSON.stringify({ chainId: 'ag2701', current: null, strategies: [], service: ONLINE }),
  }))
  // the panel never needs this page's other data; keep it offline
  await page.route('**/api/v1/**', (route) => {
    if (route.request().url().includes('/option-panel')) return route.fallback()
    return route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
  })
}

test.describe('option panel', () => {
  test('the chain list shows the stored snapshot and its age', async ({ page }) => {
    await install(page, chain())
    await page.goto('/option-panel')
    await expect(page.getByTestId('option-panel-overview')).toBeVisible({ timeout: 30_000 })
    const table = page.getByRole('table')
    await expect(table.getByText('ag2701', { exact: true })).toBeVisible()
    await expect(table.getByText('2026-12-25')).toBeVisible()
    await expect(table.getByText('12', { exact: true })).toBeVisible()
  })

  test('a normal frame draws both curves and says the residual is full', async ({ page }) => {
    await install(page, chain())
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('iv-scatter')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByTestId('iv-fit-chip')).toHaveText('即时C · 全额残差')
    // the legend names both lines, so the two curves are told apart
    await expect(page.getByText('骨架 SVI', { exact: true })).toBeVisible()
    await expect(page.getByText('即时C', { exact: true })).toBeVisible()
    // and both are actually painted: the skeleton dashed grey, the instant teal
    await expect(page.getByTestId('iv-scatter-canvas').locator('svg path').first()).toBeAttached()
    const strokes = await page.getByTestId('iv-scatter').evaluate((host) => {
      const out: Record<string, number> = {}
      for (const path of Array.from(host.querySelectorAll('svg path'))) {
        const stroke = (path.getAttribute('stroke') ?? '').toLowerCase()
        if (stroke) out[stroke] = (out[stroke] ?? 0) + 1
      }
      return out
    })
    expect(strokes['#0f766e']).toBeGreaterThan(0)
    expect(strokes['#5d6b80']).toBeGreaterThan(1)
  })

  test('a frame without liquidity says so and shows the skeleton alone', async ({ page }) => {
    await install(page, chain(STRIKES, false))
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('iv-scatter')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByTestId('iv-fit-chip')).toHaveText('流动性不足 · 仅骨架')
    // the gated frame publishes the skeleton as its instant curve; only the
    // skeleton legend remains and no teal line is drawn
    await expect(page.getByText('即时C', { exact: true })).toHaveCount(0)
    await expect(page.getByTestId('iv-scatter-canvas').locator('svg path').first()).toBeAttached()
    const teal = await page.getByTestId('iv-scatter').evaluate((host) =>
      Array.from(host.querySelectorAll('svg path'))
        .filter((path) => (path.getAttribute('stroke') ?? '').toLowerCase() === '#0f766e').length)
    expect(teal).toBe(0)
  })

  test('a ready centre draws its line and band and drops the tick-floored wing', async ({ page }) => {
    await install(page, chain())
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('iv-scatter')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByTestId('iv-center-chip')).toHaveText('中枢 · 已就绪')
    await expect(page.getByText('中枢', { exact: true })).toBeVisible()
    await expect(page.getByText('中枢 ± θc', { exact: true })).toBeVisible()
    // one solid centre line and two dashed band lines, all violet
    await expect(page.getByTestId('iv-scatter-canvas').locator('svg path').first()).toBeAttached()
    const violet = await page.getByTestId('iv-scatter').evaluate((host) =>
      Array.from(host.querySelectorAll('svg path'))
        .filter((path) => (path.getAttribute('stroke') ?? '').toLowerCase() === '#7c3aed').length)
    expect(violet).toBeGreaterThanOrEqual(3)
  })

  test('a centre that is not ready only says why', async ({ page }) => {
    for (const [status, label] of [
      ['SEEDING', '中枢：等待首个有效帧'],
      ['UNSUPPORTED', '中枢：未启用'],
      ['OFFLINE', '中枢：未连上中枢服务'],
    ] as const) {
      await install(page, chain(STRIKES, true, centerCurve(status)))
      await page.goto('/option-panel/ag2701')
      await expect(page.getByTestId('iv-center-chip')).toHaveText(label, { timeout: 30_000 })
      await expect(page.getByText('中枢 ± θc', { exact: true })).toHaveCount(0)
      await expect(page.getByTestId('iv-scatter-canvas').locator('svg path').first()).toBeAttached()
      const violet = await page.getByTestId('iv-scatter').evaluate((host) =>
        Array.from(host.querySelectorAll('svg path'))
          .filter((path) => (path.getAttribute('stroke') ?? '').toLowerCase() === '#7c3aed').length)
      expect(violet).toBe(0)
    }
  })

  test('a centre the service stopped sending keeps its curve and says how late it is', async ({ page }) => {
    await install(page, chain(STRIKES, true, { ...centerCurve('READY'), stale: true, frameAgeMs: 245_000 }))
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('iv-center-chip')).toHaveText('中枢 · 已就绪 · 已 4 分钟未更新', { timeout: 30_000 })
    await expect(page.getByText('中枢 ± θc', { exact: true })).toBeVisible()
  })

  test('the chain page pairs calls and puts per strike with both vols', async ({ page }) => {
    const snapshot = chain()
    await install(page, snapshot)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('option-panel-chain')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByRole('heading', { name: 'ag2701 期权报价' })).toBeVisible()
    // the futures mid is the IV basis and is shown as such
    await expect(page.getByText('中间价（IV 基准）')).toBeVisible()
    await expect(page.getByRole('heading', { name: /10[,.]?910/ })).toBeVisible()

    // one row per strike, each with four quoted cells: bid, bid IV, ask, ask IV
    const rows = page.getByTestId('panel-table-scroll').locator('tbody tr')
    await expect(rows).toHaveCount(STRIKES.length)
    const atm = rows.filter({ hasText: '10900' }).first()
    await expect(atm).toContainText('%')
    await expect(atm.getByTestId('panel-crossed')).toHaveCount(0)
    // both sides of the same strike are on the same row
    await expect(atm.getByText('10,900', { exact: false })).toHaveCount(0)
    await expect(atm).toContainText('09')
  })

  test('a crossed quote is marked and a stale snapshot raises a status chip', async ({ page }) => {
    const snapshot = chain()
    snapshot.options[0].crossed = true
    snapshot.options[0].bid = snapshot.options[0].ask + 5
    await install(page, snapshot)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('option-panel-chain')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByTestId('panel-crossed').first()).toBeVisible()

    // a snapshot the page has not refreshed for longer than the live TTL
    await page.route('**/api/v1/option-panel/ag2701', (route) => route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ ...snapshot, publishedAt: Date.now() - 60_000, ageMs: 60_000 }),
    }))
    await page.reload()
    // the warning is a status chip, not a banner: the table must not move
    await expect(page.getByTestId('panel-stale-chip')).toBeVisible({ timeout: 30_000 })
    const tableTop = await page.getByTestId('iv-scatter').evaluate(
      (node) => node.getBoundingClientRect().top)
    expect(tableTop).toBeGreaterThan(0)
  })

  test('a data alarm is shown with its code', async ({ page }) => {
    const snapshot = chain()
    snapshot.alarms = [{
      code: 'FUTURES_FEED_LOST',
      chainId: 'ag2701',
      sinceMs: Date.now() - 9_000,
      silentMs: 9_000,
      detail: null,
    }]
    snapshot.expectedTicks = true
    await install(page, snapshot)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('panel-alarm-FUTURES_FEED_LOST')).toBeVisible({ timeout: 30_000 })
    await expect(page.getByTestId('panel-alarm-FUTURES_FEED_LOST')).toContainText('期货断流')
  })

  test('the chain page plots every solved bid and ask vol against strike', async ({ page }) => {
    const snapshot = chain()
    await install(page, snapshot)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('option-panel-chain')).toBeVisible({ timeout: 30_000 })
    const scatter = page.getByTestId('iv-scatter')
    await expect(scatter).toBeVisible()
    // with a curve published the caption says so; the points are still raw
    await expect(scatter.getByText('原始 IV 与拟合曲线')).toBeVisible()
    // all four (side, option type) combinations are in the legend
    for (const label of ['Call 买', 'Put 买', 'Call 卖', 'Put 卖']) {
      await expect(scatter.getByText(label, { exact: true })).toBeVisible()
    }
    // the chart is drawn: the svg it renders has point marks
    await expect(page.getByTestId('iv-scatter-canvas').locator('svg path').first()).toBeAttached()
  })

  test('the quote table opens at the money, not at the highest strike', async ({ page }) => {
    // 40 strikes overflow the box, so a centred at-the-money row means scrollTop > 0
    const snapshot = chain(WIDE_STRIKES)
    await install(page, snapshot)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('option-panel-chain')).toBeVisible({ timeout: 30_000 })
    // the page shows before its rows are laid out when the machine is busy
    await expect(page.getByTestId('strike-11000')).toBeVisible()
    // the atm strike (10,900 against a 10,910 forward) is inside the scroll
    // viewport right after load, while the highest strike is not
    await expect(page.getByTestId('strike-10900')).toBeInViewport()
    await expect(page.getByTestId('strike-13300')).not.toBeInViewport()
    // the scroll position is not at the top: the chain opened at the money
    const scrolled = await page.evaluate(() => {
      const box = document.querySelector('[data-testid=\"panel-table-scroll\"]')
      return box ? box.scrollTop : -1
    })
    expect(scrolled).toBeGreaterThan(0)
  })

  test('a pushed quote reaches its row, and only the pushed values change', async ({ page }) => {
    await install(page, chain())
    let push: (message: string) => void = () => {}
    await page.routeWebSocket(/ws\/market/, (socket) => { push = (message) => socket.send(message) })
    await page.goto('/option-panel/ag2701')
    const cell = page.getByTestId('iv-bid-ag2701C10900')
    await expect(cell).toBeVisible({ timeout: 30_000 })
    const other = await page.getByTestId('iv-bid-ag2701P11200').textContent()
    for (const vol of [0.6123, 0.6234]) {
      const next = chain()
      next.options.find((row) => row.instrumentId === 'ag2701C10900')!.bidVol = vol
      // the socket may still be connecting: push until the page shows it
      await expect(async () => {
        push(JSON.stringify(next))
        await expect(cell).toHaveText(`${(vol * 100).toFixed(2)}%`, { timeout: 500 })
      }).toPass({ timeout: 15_000 })
    }
    await expect(page.getByTestId('iv-bid-ag2701P11200')).toHaveText(other!)
  })

  test('neither page scrolls horizontally', async ({ page }) => {
    await install(page, chain())
    for (const path of ['/option-panel', '/option-panel/ag2701']) {
      await page.goto(path)
      await page.waitForTimeout(1_500)
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth - window.innerWidth)
      expect(overflow, `${path} widened the page`).toBeLessThanOrEqual(1)
    }
  })
})

/** A strategy trading ag2701 as its receipt reports it: one halted call, signals on two contracts. */
function legState(applied = 3, revision = 3) {
  const now = new Date().toISOString()
  return {
    strategyId: 'volrev-ag',
    orders: [
      { order_key: '1', instrument_id: 'ag2701C10900', account_id: 'SIMVENUE-001', side: 'BUY', price: 800, status: 'OPEN' },
      { order_key: '2', instrument_id: 'ag2701C10900', account_id: 'SIMVENUE-001', side: 'SELL', price: 820, status: 'REJECTED', error_msg: '超限' },
    ],
    revision,
    fetchedRevision: revision,
    appliedRevision: applied,
    reportedAt: now,
    orsId: 'ors-simvenue-001',
    chains: ['ag2701'],
    pnl: [{ chainId: 'ag2701', accountId: 'SIMVENUE-001', quoting: 1, legCount: 2, quoteState: 'ACTIVE', pnl: 1234.4, pnlMid: 1100.2, realized: 500, fees: 36, marked: true, offCurve: 1 }],
    controls: [{
      instrumentId: 'ag2701C10900', mode: 'HALT', maxLots: null, lotQty: null, thetaMult: 1,
      revision: 3, reason: '风控', operator: 'test_admin', updatedAt: now,
    }],
    legs: [
      { instrumentId: 'ag2701C10900', underlying: 'ag2701', call: true, strike: 10_900, mode: 'HALT',
        position: 2, pending: false, excessBuy: 0.002, excessSell: -0.01, block: 'HALTED' },
      { instrumentId: 'ag2701P11000', underlying: 'ag2701', call: false, strike: 11_000, mode: 'ACTIVE',
        position: -1, pending: false, excessBuy: -0.01, excessSell: 0.001, block: '' },
    ],
  }
}

async function installLegs(page: Page, puts: unknown[]) {
  await page.route('**/api/v1/option-panel/ag2701/session-trades**', (route) => route.fulfill({
    status: 200, contentType: 'application/json',
    body: JSON.stringify({ chainId: 'ag2701', sessionStart: Date.parse('2026-12-21T08:45:00+08:00'),
      nextSessionStart: Date.now() + 3_600_000, truncated: false, items: [
        { trade_id: 't2', client_order_id: 2, strategy_id: 'volrev-ag', instrument_id: 'ag2701', side: 'SELL',
          price: 10937, qty: 1, fee: 5.5, traded_at: Date.parse('2026-12-21T09:31:46+08:00') },
        { trade_id: 't1', client_order_id: 1, strategy_id: 'volrev-ag', instrument_id: 'ag2701C10900', side: 'BUY',
          offset_flag: 'CLOSE_TODAY', fill_iv: 0.2215, price: 805, qty: 2, fee: 6, traded_at: Date.parse('2026-12-21T09:31:45+08:00') }] }),
  }))
  await page.route('**/api/v1/leg-controls?chain=ag2701', (route) => route.fulfill({
    status: 200, contentType: 'application/json',
    body: JSON.stringify([{ strategyId: 'volrev-ag', revision: 3, appliedRevision: 3 }]),
  }))
  let state = legState()
  await page.route('**/api/v1/strategies/volrev-ag/leg-controls', (route) => {
    if (route.request().method() === 'PUT') {
      const body = route.request().postDataJSON()
      puts.push(body)
      // stored but not yet applied by the strategy
      state = { ...legState(3, 4), controls: [...legState().controls, ...body.changes.map((change: object) => ({
        ...change, revision: 4, reason: body.reason, operator: 'test_admin', updatedAt: new Date().toISOString(),
      }))] }
      return route.fulfill({ status: 200, contentType: 'application/json',
        body: JSON.stringify({ strategyId: 'volrev-ag', revision: 4, changes: 1 }) })
    }
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(state) })
  })
  await page.route('**/api/v1/strategies/volrev-ag/leg-controls/history**', (route) => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify([{
      id: 1, revision: 3, instrumentId: 'ag2701C10900', before: null,
      after: { mode: 'HALT', maxLots: null, lotQty: null, thetaMult: 1 }, reason: '风控', operator: 'test_admin',
      requestId: 'r1', submittedAt: new Date().toISOString(), receivedAt: new Date().toISOString(),
      appliedAt: new Date().toISOString(), rejectedReason: null, timeoutAt: null,
    }]),
  }))
}

test.describe('option panel sub-strategy controls', () => {
  test('modes, positions and the strategy-measured crossings sit in the T table', async ({ page }) => {
    await install(page, chain())
    await installLegs(page, [])
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('leg-toolbar')).toContainText('volrev-ag', { timeout: 30_000 })
    await expect(page.getByTestId('leg-mode-ag2701C10900')).toContainText('停止')
    await expect(page.getByTestId('leg-mode-ag2701P10600')).toContainText('开平')
    // ask IV under the band (buy) green, bid IV over it (sell) red, as the strategy reported
    const askBg = await page.getByTestId('iv-ask-ag2701C10900').evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(askBg).toBe('rgb(227, 244, 234)')
    const bidBg = await page.getByTestId('iv-bid-ag2701P11000').evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(bidBg).toBe('rgb(251, 234, 234)')
    const plain = await page.getByTestId('iv-ask-ag2701P11000').evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(plain).not.toBe('rgb(227, 244, 234)')
    await expect(page.getByTestId('leg-receipts')).toContainText('已生效')
  })

  test('a mode menu opens on demand and only sends an explicit selection', async ({ page }) => {
    const puts: { changes: { instrumentId: string; mode: string }[] }[] = []
    await install(page, chain())
    await installLegs(page, puts)
    await page.goto('/option-panel/ag2701')
    const mode = page.getByTestId('leg-mode-ag2701P10800')
    await mode.click()
    await expect(page.getByRole('menu')).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.getByRole('menu')).toHaveCount(0)
    expect(puts).toHaveLength(0)
    await mode.click()
    await page.getByRole('menuitem', { name: '只平' }).click()
    await expect.poll(() => puts.length).toBe(1)
    expect(puts[0].changes[0]).toMatchObject({ instrumentId: 'ag2701P10800', mode: 'CLOSE_ONLY' })
    await expect(mode).toBeDisabled()
  })

  test('the row button stops a contract, records the reason and waits for the receipt', async ({ page }) => {
    const puts: { reason: string; changes: { instrumentId: string; mode: string }[] }[] = []
    await install(page, chain())
    await installLegs(page, puts)
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('leg-toggle-ag2701P10800')).toBeVisible({ timeout: 30_000 })
    await page.getByTestId('leg-toggle-ag2701P10800').click()
    await expect.poll(() => puts.length).toBe(1)
    expect(puts[0].reason).toBe('盘中人工调整')
    expect(puts[0].changes).toEqual([{ instrumentId: 'ag2701P10800', mode: 'HALT', maxLots: null, lotQty: null, thetaMult: 1 }])
    // locked until the strategy confirms revision 4
    await expect(page.getByTestId('leg-pending-ag2701P10800')).toContainText('待生效')
    await expect(page.getByTestId('leg-mode-ag2701P10800')).toBeDisabled()
  })

  test('positions stand on both sides of the strike, long red and short green, with the chain PnL', async ({ page }) => {
    await install(page, chain())
    await installLegs(page, [])
    await page.goto('/option-panel/ag2701')
    const long = page.getByTestId('position-ag2701C10900')
    await expect(long).toHaveText('+2', { timeout: 30_000 })
    await expect(long).toHaveCSS('color', 'rgb(214, 69, 69)')
    const short = page.getByTestId('position-ag2701P11000')
    await expect(short).toHaveText('-1')
    await expect(short).toHaveCSS('color', 'rgb(46, 158, 107)')
    await expect(page.getByTestId('position-ag2701P10900')).toHaveText('')
    // the cells touching the strike: the call's position before it, the put's after it
    const neighbours = await page.getByTestId('strike-10900').evaluate((el) => {
      const cell = el.closest('td')!
      return [cell.previousElementSibling, cell.nextElementSibling].map((item) => item?.getAttribute('data-testid'))
    })
    expect(neighbours).toEqual(['position-ag2701C10900', 'position-ag2701P10900'])
    // header and body have the same number of columns
    const columns = await page.getByTestId('panel-table-scroll').evaluate((el) =>
      [...el.querySelectorAll('tr')].slice(0, 3).map((row) => [...row.children]
        .reduce((sum, cell) => sum + (cell as HTMLTableCellElement).colSpan, 0)))
    expect(new Set(columns).size, columns.join()).toBe(1)
    await expect(page.getByTestId('chain-pnl')).toContainText('+1234')
    await expect(page.getByTestId('chain-pnl')).toContainText('中间价口径 +1100')
    await expect(page.getByTestId('chain-pnl')).toContainText('1 个合约没有即时 C')
  })

  test('the fills tab lists this session and leaves the adjustment draft alone', async ({ page }) => {
    await install(page, chain())
    await installLegs(page, [])
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('tab-trades')).toContainText('成交 2', { timeout: 30_000 })
    await expect(page.getByRole('tab').first()).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByTestId('session-trades')).toContainText('平今')
    await expect(page.getByTestId('session-trades')).toContainText('22.15%')
    await expect(page.getByTestId('panel-table-scroll')).toContainText('我买 800')
    await expect(page.getByTestId('panel-table-scroll')).not.toContainText('我卖 820')
    await expect(page.locator('.month-monitor')).toContainText('拒单 超限')
    await expect(page.locator('.month-monitor')).toContainText('可报价')
    if (process.env.QL_CAPTURE) await page.screenshot({ path: process.env.QL_CAPTURE })
    await page.getByTestId('offset-10900').fill('0.5')
    await page.getByTestId('offset-10900').press('Enter')
    await page.getByTestId('tab-trades').click()
    const table = page.getByTestId('session-trades')
    await expect(table).toContainText('09:31:45')
    await expect(table).toContainText('ag2701C10900')
    await expect(page.getByText('本 session 自 12/21 08:45 起')).toBeVisible()
    await page.getByTestId('tab-adjust').click()
    await expect(page.getByTestId('offset-10900')).toHaveValue('0.50')
  })

  test('the stress tab sends the sliders to the strategy and shows its answer', async ({ page }, info) => {
    await install(page, chain())
    await installLegs(page, [])
    const sent: Record<string, unknown>[] = []
    await page.route('**/api/v1/strategies/volrev-ag/stress', (route) => {
      sent.push(route.request().postDataJSON())
      if (sent.length > 1) {
        return route.fulfill({ status: 503, contentType: 'application/json',
          body: JSON.stringify({ message: '策略 volrev-ag 不在线，压力测试由策略进程计算' }) })
      }
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        requestId: 'r', chainId: 'ag2701', asOf: 1, curveAt: 1, forwardNow: 10937.5, forwardStress: 10937.5,
        pnlChange: -2650.4, error: '', rows: [
          { instrumentId: 'ag2701C10900', call: true, strike: 10900, position: 2, ivNow: 0.4, ivStress: 0.41,
            priceNow: 800, priceStress: 812.5, pnlChange: 375, clamped: false },
          { instrumentId: 'ag2701', call: null, strike: null, position: -1, ivNow: null, ivStress: null,
            priceNow: 10937.5, priceStress: 10937.5, pnlChange: 0, clamped: false }] }) })
    })
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('tab-trades')).toContainText('成交 2', { timeout: 30_000 })
    await page.getByTestId('tab-stress').click()
    await expect(page.getByTestId('stress-chart')).toContainText('C +2')
    await expect(page.getByTestId('stress-chart')).toContainText('P -1')
    const atm = page.getByTestId('stress-atm').locator('input')
    await atm.focus()
    for (let i = 0; i < 2; i++) await atm.press('ArrowRight')
    await page.getByTestId('stress-run').click()
    await expect(page.getByTestId('stress-total')).toHaveText('-2650')
    await expect(page.getByTestId('stress-result')).toContainText('40.0→41.0')
    expect(sent[0]).toEqual({ chainId: 'ag2701', forwardPct: 0, atm: 1, skew: 0, curvature: 0, stickyStrike: false })
    if (info.project.name.includes('1920')) await page.screenshot({ path: info.outputPath('stress.png') })
    await atm.press('ArrowRight')
    await expect(page.getByTestId('stress-result')).toContainText('参数已改')
    // a strategy that is not there is an error, not an old number
    await page.getByTestId('stress-run').click()
    await expect(page.getByText('不在线')).toBeVisible()
    await expect(page.getByTestId('stress-total')).toHaveCount(0)
  })

  test('the T table with controls does not widen the page at 1920', async ({ page }, info) => {
    test.skip(info.project.name !== 'web-dark-1920x1080', 'layout checked at 1920x1080')
    await install(page, chain())
    await installLegs(page, [])
    await page.goto('/option-panel/ag2701')
    await expect(page.getByTestId('leg-toolbar')).toContainText('volrev-ag', { timeout: 30_000 })
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
    expect(overflow).toBeLessThanOrEqual(1)
  })
})

const ONLINE = { online: true, serviceId: 'centre-pc117', lastSeenAt: new Date().toISOString() }

type Stage = 'RECEIVED' | 'APPLIED' | 'STRATEGY_APPLIED' | 'EXPIRED' | 'REPLACED' | 'SUPERSEDED' | 'TIMEOUT'

/** A confirmed version as the control plane serves it, with the receipts it has so far. */
function version(revision: number, offsets: Record<string, number>, stages: Stage[] = ['RECEIVED', 'APPLIED'],
                 operator = 'test_admin') {
  const now = new Date().toISOString()
  return {
    chainId: 'ag2701', revision, offsets, batch: null, expiryKind: 'PERIOD', expiryDay: null,
    reason: '翼部拟合偏低', operator, requestId: `r${revision}`, baseRevision: revision - 1,
    submittedAt: now,
    events: stages.map((stage) => ({ stage, source: stage === 'STRATEGY_APPLIED' ? 'volrev-ag' : 'centre-pc117',
      frameSeq: 42, frameTime: now, detail: null, at: now })),
  }
}

/** A frame whose centre carries +1 vol at 11000, as the centre service publishes it. */
function adjustedChain() {
  const snapshot = chain()
  const centre = snapshot.center as ReturnType<typeof centerCurve> & Record<string, unknown>
  const strikes = centre.strikes as number[]
  const raw = centre.center as number[]
  const bump = (strike: number) => {
    if (strike <= 10_900 || strike >= 11_200) return 0
    const lo = strike <= 11_000 ? 10_900 : 11_000
    const hi = strike <= 11_000 ? 11_000 : 11_200
    const w = Math.log(strike / lo) / Math.log(hi / lo)
    return 0.01 * (strike <= 11_000 ? w : 1 - w)
  }
  snapshot.center = {
    ...centre,
    adjustRevision: 2,
    centerRaw: raw,
    center: raw.map((vol, index) => vol + bump(strikes[index])),
    adjustStrikes: [10_900, 11_000, 11_200],
    adjustOffsets: [0, 0.01, 0],
  } as typeof snapshot.center
  snapshot.options = snapshot.options.map((row) => row.strike === 11_000
    ? { ...row, centerVol: (row.centerVol ?? 0) + 0.01 } : row)
  return snapshot
}

type AdjustOptions = {
  strategies?: { strategyId: string; revision: number; reportedAt: string | null }[]
  service?: { online: boolean; serviceId: string | null; lastSeenAt: string | null }
  /** The first PUT finds this version confirmed meanwhile by someone else: 409. */
  confirmedMeanwhile?: ReturnType<typeof version>
}

async function installAdjust(page: Page, current: ReturnType<typeof version> | null,
                             history: ReturnType<typeof version>[], puts: unknown[], options: AdjustOptions = {}) {
  let served = current
  let meanwhile = options.confirmedMeanwhile
  await page.route('**/api/v1/option-panel/centre-adjustments/ag2701**', (route) => {
    const request = route.request()
    if (request.url().includes('/history')) {
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(history) })
    }
    if (request.url().includes('/values')) {
      const now = new Date().toISOString()
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([
        { kind: 'FIRST', frameSeq: 42, frameTime: now, strike: 11_000, forward: FORWARD, centreRaw: 0.2312,
          offset: 0.01, centreAdjusted: 0.2412, thetaC: 0.0123 },
      ]) })
    }
    if (request.method() === 'PUT') {
      const body = request.postDataJSON()
      puts.push(body)
      if (meanwhile) {
        served = meanwhile
        meanwhile = undefined
        return route.fulfill({ status: 409, contentType: 'application/json',
          body: JSON.stringify({ message: `revision ${served.revision} was confirmed meanwhile` }) })
      }
      served = { ...version((served?.revision ?? 0) + 1, body.offsets, []), expiryKind: body.expiryKind,
        expiryDay: body.expiryDay, reason: body.reason }
      return route.fulfill({ status: 200, contentType: 'application/json',
        body: JSON.stringify({ chainId: 'ag2701', revision: served.revision, strikes: 1 }) })
    }
    return route.fulfill({ status: 200, contentType: 'application/json',
      body: JSON.stringify({ chainId: 'ag2701', current: served, strategies: options.strategies ?? [],
        service: options.service ?? ONLINE }) })
  })
}

test.describe('option panel centre adjustments', () => {
  test('an adjusted frame shows the fitted centre beside it and the offset at its strike', async ({ page }) => {
    await install(page, adjustedChain())
    await installAdjust(page, version(2, { 11000: 0.01 }, ['RECEIVED', 'APPLIED', 'STRATEGY_APPLIED']),
      [version(2, { 11000: 0.01 }), version(1, {}, ['RECEIVED', 'APPLIED', 'REPLACED'])], [],
      { strategies: [{ strategyId: 'volrev-ag', revision: 2, reportedAt: null }] })
    await page.goto('/option-panel/ag2701?tab=adjust')
    // in force only once every running strategy prices with it
    await expect(page.getByTestId('adjust-status')).toContainText('微调 1 处 · rev 2 · 已生效', { timeout: 30_000 })
    await expect(page.getByTestId('adjust-frame-revision')).toContainText('交易中枢：第 2 版')
    await expect(page.getByTestId('centre-service')).toContainText('中枢服务在线 · centre-pc117')
    await expect(page.getByTestId('iv-scatter')).toContainText('原始中枢')
    await expect(page.getByTestId('iv-scatter')).toContainText('中枢（含微调）')
    await expect(page.getByTestId('centre-11000')).toContainText('（+1.0）')
    await expect(page.getByTestId('offset-11000')).toHaveValue('1.00')
    await expect(page.getByTestId('centre-10900')).not.toContainText('（')
    await expect(page.getByTestId('adjust-history')).toContainText('翼部拟合偏低')
  })

  test('a batch shift is previewed in amber, crosses re-judged, and confirmed twice above one vol', async ({ page }) => {
    const puts: { baseRevision: number; offsets: Record<string, number>; batch: Record<string, number>;
      expiryKind: string; expiryDay: string | null; reason: string }[] = []
    await install(page, chain())
    await installAdjust(page, null, [], puts)
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('adjust-status')).toContainText('无微调', { timeout: 30_000 })
    await page.getByTestId('strike-10900').click()
    await page.getByTestId('strike-11000').click({ modifiers: ['Shift'] })
    await expect(page.getByTestId('adjust-selection')).toContainText('选中 10900–11000（2 档）')
    // nothing crosses the published centre
    await expect(page.getByTestId('iv-ask-ag2701C11000')).not.toHaveAttribute('data-cross', 'buy')
    const atm = page.getByTestId('adjust-atm').locator('input')
    await atm.focus()
    await page.keyboard.press('End')
    await expect(page.getByTestId('adjust-summary')).toContainText('预览改动 2 档')
    await expect(page.getByTestId('iv-scatter')).toContainText('预览（未生效）')
    // +3 vol lifts the centre above the asks of the selected strikes only: buy signals in the preview
    await expect(page.getByTestId('iv-ask-ag2701C11000')).toHaveAttribute('data-cross', 'buy')
    await expect(page.getByTestId('iv-ask-ag2701P10900')).toHaveAttribute('data-cross', 'buy')
    await expect(page.getByTestId('iv-ask-ag2701C11200')).not.toHaveAttribute('data-cross', 'buy')
    await expect(page.getByTestId('centre-11000')).toContainText('（+3.0）')
    // nothing is stored before confirming, and a reason is required
    await page.getByTestId('adjust-apply').click()
    await expect(page.getByTestId('centre-adjust')).toContainText('请填写原因')
    expect(puts).toHaveLength(0)
    await page.getByTestId('adjust-reason').fill('平值附近拟合偏低')
    await page.getByTestId('adjust-apply').click()
    await expect(page.getByTestId('adjust-confirm-table')).toContainText('+3.00')
    await expect(page.getByTestId('adjust-confirm')).toBeDisabled()
    await page.getByTestId('adjust-twice').check()
    await page.getByTestId('adjust-confirm').click()
    await expect.poll(() => puts.length).toBe(1)
    expect(puts[0]).toMatchObject({ baseRevision: 0, offsets: { 10900: 0.03, 11000: 0.03 },
      expiryKind: 'DAY_CLOSE', expiryDay: '2026-12-08', reason: '平值附近拟合偏低' })
    expect(puts[0].batch).toMatchObject({ atm: 3, skew: 0, curvature: 0, forward: FORWARD, from: 10_900, to: 11_000 })
    // stored, not in force before the centre service says so
    await expect(page.getByTestId('adjust-status')).toContainText('rev 1 · 未生效 · 等待中枢服务接收')
    await expect(page.getByTestId('adjust-summary')).toHaveCount(0)
  })

  test('a typed offset, a reset and an earlier version are all previews until confirmed', async ({ page }) => {
    const puts: { offsets: Record<string, number>; expiryKind: string }[] = []
    await install(page, adjustedChain())
    await installAdjust(page, version(2, { 11000: 0.01 }), [version(2, { 11000: 0.01 }), version(1, { 10800: -0.005 })], puts)
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('adjust-status')).toContainText('rev 2', { timeout: 30_000 })
    await page.getByTestId('offset-11200').fill('0.5')
    await page.getByTestId('offset-11200').press('Enter')
    await expect(page.getByTestId('centre-11200')).toContainText('（+0.5）')
    await expect(page.getByTestId('adjust-summary')).toContainText('预览改动 1 档')
    await page.getByTestId('adjust-cancel').click()
    await expect(page.getByTestId('centre-11200')).not.toContainText('（')

    await page.getByTestId('adjust-reset-all').click()
    await expect(page.getByTestId('centre-11000')).not.toContainText('（')
    await expect(page.getByTestId('adjust-summary')).toContainText('预览改动 1 档')
    await page.getByTestId('adjust-cancel').click()

    await page.getByTestId('adjust-restore-1').click()
    await expect(page.getByTestId('centre-10800')).toContainText('（-0.5）')
    await expect(page.getByTestId('centre-11000')).not.toContainText('（')
    await page.getByTestId('adjust-reason').fill('回到 rev 1')
    await page.getByTestId('adjust-expiry').click()
    await page.getByRole('option', { name: '本期有效（到期自动结束）' }).click()
    await page.getByTestId('adjust-apply').click()
    await page.getByTestId('adjust-confirm').click()
    await expect.poll(() => puts.length).toBe(1)
    expect(puts[0]).toMatchObject({ offsets: { 10800: -0.005 }, expiryKind: 'PERIOD' })
  })

  test('a version is in force only on receipts: offline, published, waiting for a strategy', async ({ page }) => {
    await install(page, chain())
    const away = new Date(Date.now() - 12_000).toISOString()
    await installAdjust(page, version(3, { 11000: 0.01 }, []), [version(3, { 11000: 0.01 }, ['TIMEOUT']),
      version(2, { 11000: 0.01 }, ['SUPERSEDED']), version(1, { 11000: 0.005 }, ['RECEIVED', 'APPLIED',
        'STRATEGY_APPLIED', 'EXPIRED'])], [],
      { service: { online: false, serviceId: 'centre-pc117', lastSeenAt: away } })
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('adjust-status')).toContainText('rev 3 · 未生效 · 中枢服务离线', { timeout: 30_000 })
    await expect(page.getByTestId('adjust-status')).toHaveAttribute('data-tone', 'bad')
    await expect(page.getByTestId('centre-service')).toContainText('中枢服务离线')
    await expect(page.getByTestId('centre-service')).toHaveAttribute('data-online', 'false')
    await expect(page.getByTestId('adjust-frame-revision')).toContainText('交易中枢：无微调')
    await expect(page.getByTestId('adjust-history-status-3')).toContainText('超时未生效')
    await expect(page.getByTestId('adjust-history-status-2')).toContainText('被取代·未生效')
    await expect(page.getByTestId('adjust-history-status-1')).toContainText('已到期（1 个策略用上）')
    // what the centre service priced revision 1 with
    await page.getByTestId('adjust-values-1').click()
    await expect(page.getByTestId('adjust-values-table-1')).toContainText('24.12')
    await expect(page.getByTestId('adjust-values-table-1')).toContainText('±1.23')

    // offline: a confirmation is still stored, and says it waits for the service
    await page.getByTestId('offset-11200').fill('0.5')
    await page.getByTestId('offset-11200').press('Enter')
    await page.getByTestId('adjust-reason').fill('离线时提交')
    await page.getByTestId('adjust-apply').click()
    await expect(page.getByTestId('adjust-offline-warning')).toContainText('需等它重连才生效')
  })

  test('published but a strategy is behind: waiting for it by name', async ({ page }) => {
    await install(page, adjustedChain())
    await installAdjust(page, version(2, { 11000: 0.01 }, ['RECEIVED', 'APPLIED']), [], [],
      { strategies: [{ strategyId: 'volrev-ag', revision: 1, reportedAt: null }] })
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('adjust-status')).toContainText('rev 2 · 已发布 · 等待策略确认（volrev-ag）',
      { timeout: 30_000 })
  })

  test('a draft on a version someone else replaced cannot be confirmed until redone', async ({ page }) => {
    const puts: { baseRevision: number; offsets: Record<string, number> }[] = []
    await install(page, adjustedChain())
    await installAdjust(page, version(2, { 11000: 0.01 }), [], puts,
      { confirmedMeanwhile: version(3, { 11000: 0.02 }, [], 'trader_b') })
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('adjust-status')).toContainText('rev 2', { timeout: 30_000 })
    await page.getByTestId('offset-11200').fill('0.5')
    await page.getByTestId('offset-11200').press('Enter')
    await page.getByTestId('adjust-reason').fill('翼部')
    await page.getByTestId('adjust-apply').click()
    await page.getByTestId('adjust-confirm').click()
    await expect.poll(() => puts.length).toBe(1)
    expect(puts[0].baseRevision).toBe(2)
    await page.getByRole('button', { name: '返回' }).click()
    // the stale draft is never sent again as it is
    await expect(page.getByTestId('adjust-conflict')).toContainText('trader_b 已改为第 3 版，你的预览基于第 2 版')
    await expect(page.getByTestId('adjust-apply')).toBeDisabled()
    await page.getByTestId('adjust-rebase').click()
    await expect(page.getByTestId('adjust-conflict')).toHaveCount(0)
    await page.getByTestId('offset-11200').fill('0.5')
    await page.getByTestId('offset-11200').press('Enter')
    await expect(page.getByTestId('centre-11000')).toContainText('（+2.0）')
    await page.getByTestId('adjust-apply').click()
    await page.getByTestId('adjust-twice').check()
    await page.getByTestId('adjust-confirm').click()
    await expect.poll(() => puts.length).toBe(2)
    expect(puts[1]).toMatchObject({ baseRevision: 3, offsets: { 11000: 0.02, 11200: 0.005 } })
  })

  test('the chart, the adjustment column and the side cards fit 1920 without scrolling sideways', async ({ page }, info) => {
    test.skip(info.project.name !== 'web-dark-1920x1080', 'layout checked at 1920x1080')
    await install(page, adjustedChain())
    await installAdjust(page, version(2, { 11000: 0.01 }), [version(2, { 11000: 0.01 })], [])
    await installLegs(page, [])
    await page.goto('/option-panel/ag2701?tab=adjust')
    await expect(page.getByTestId('leg-toolbar')).toContainText('volrev-ag', { timeout: 30_000 })
    await expect(page.getByTestId('centre-adjust')).toBeVisible()
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
    expect(overflow).toBeLessThanOrEqual(1)
    const chart = await page.getByTestId('iv-scatter').boundingBox()
    const card = await page.getByTestId('centre-adjust').boundingBox()
    // side by side: the card to the right of the chart
    expect(card!.x).toBeGreaterThan(chart!.x + chart!.width - 1)
  })
})


test('fill notice enriches the same trade and targets its strategy and strike', async ({ page }) => {
  await install(page, chain())
  await installLegs(page, [])
  let publish: (event: object) => void = () => {}
  let drop: () => Promise<void> = async () => {}
  await page.routeWebSocket(/ws\/market/, socket => {
    publish = event => socket.send(JSON.stringify(event))
    drop = () => socket.close()
  })
  const items: object[] = []
  let reads = 0
  await page.route('**/api/v1/trades/page**', route => {
    reads++
    return route.fulfill({ json: { items, total: items.length } })
  })
  await page.goto('/option-panel/ag2701')
  await expect(page.getByTestId('tab-trades')).toHaveAttribute('aria-selected', 'true', { timeout: 30000 })
  await expect.poll(() => reads).toBeGreaterThan(0)
  const trade = { trade_id: 't1', account_id: 'SIMVENUE-001', client_order_id: 1, strategy_id: 'volrev-ag',
    instrument_id: 'ag2701C10900', side: 'BUY', price: 805, qty: 2, offset_flag: 'CLOSE_TODAY',
    created_at: '2026-12-21 09:31:45' }
  items.push(trade)
  publish({ type: 'strategy-view', reason: 'trade' })
  const notice = page.getByTestId('trade-alert')
  await expect(notice).toContainText('平今')
  await expect(notice).toContainText('成交时 IV')
  items[0] = { ...trade, fill_iv: 0.2215 }
  publish({ type: 'fill_iv', strategyId: 'volrev-ag' })
  await expect(notice).toContainText('22.15%')
  await notice.getByText('去调中枢').click()
  await expect(page.getByTestId('tab-adjust')).toHaveAttribute('aria-selected', 'true')
  await expect(page).toHaveURL(/instrument=ag2701C10900&strategy=volrev-ag/)
  await expect(notice).toHaveCount(0)

  // a second fill of the same contract leads to the address already shown
  await page.getByTestId('tab-trades').click()
  items.unshift({ ...trade, trade_id: 't2', client_order_id: 2 })
  // the fill happened while the socket was down: reconnecting alone must show it
  await drop()
  await expect(notice).toBeVisible({ timeout: 10000 })
  await notice.getByText('去调中枢').click()
  await expect(page.getByTestId('tab-adjust')).toHaveAttribute('aria-selected', 'true')
})

test('broker test monitoring has its own page and stays out of the daily shell', async ({ page }) => {
  await install(page, chain())
  let publish: (event: object) => void = () => {}
  await page.routeWebSocket(/ws\/market/, socket => { publish = event => socket.send(JSON.stringify(event)) })
  const rule = { metric: 'ORDER_COUNT', threshold: 5, windowSeconds: 60, enabled: true, count: 0, breached: false,
    updatedAt: Date.parse('2026-12-21T09:00:00+08:00') }
  let status: object = { enabled: false, accountId: null, rules: [] }
  const alerts: object[] = []
  await page.route('**/api/v1/broker-test', route => route.fulfill({ json: status }))
  await page.route('**/api/v1/broker-test/alerts', route => route.fulfill({ json: alerts }))
  await page.goto('/broker-test')
  await expect(page.getByTestId('broker-test-page')).toContainText('未启用', { timeout: 30000 })
  await expect(page.getByRole('link', { name: 'Broker 测试监控' })).toHaveCount(0)
  status = { enabled: true, accountId: 'TEST-GUOSHENG', rules: [rule] }
  await page.reload()
  await expect(page.getByRole('link', { name: 'Broker 测试监控' })).toBeVisible({ timeout: 30000 })
  alerts.push({ id: 1, metric: 'ORDER_COUNT', threshold: 5, windowSeconds: 60, firedCount: 6, peakCount: 6,
    firedAt: Date.parse('2026-12-21T09:31:45+08:00') })
  publish({ type: 'broker_test', ...status, rules: [{ ...rule, count: 6, breached: true }], fired: ['ORDER_COUNT'] })
  await expect(page.getByTestId('broker-test-warning-ORDER_COUNT')).toContainText('60 秒内 6 笔 ≥ 阈值 5 笔')
  await expect(page.getByTestId('broker-test-history')).toContainText('预警中')
})

test('150 strikes window, pin the editor, reveal remote exposures and filter', async ({ page }) => {
  const strikes = Array.from({ length: 150 }, (_, i) => 3500 + i * 100)
  const snapshot = chain(strikes)
  snapshot.options[0].crossed = true
  await install(page, snapshot)
  await installLegs(page, [])
  await page.goto('/option-panel/ag2701')
  const box = page.getByTestId('panel-table-scroll')
  const tools = page.getByTestId('strike-filters')
  const editor = page.getByTestId('offset-10900')
  await expect(editor).toBeInViewport({ timeout: 30000 })
  await expect(page.getByTestId('leg-toolbar')).toContainText('volrev-ag')
  await editor.fill('0.77')
  await box.evaluate(el => { el.scrollTop = el.scrollHeight })
  await expect(page.getByTestId('strike-3500')).toBeInViewport()
  await expect(editor).toBeFocused()
  await expect(editor).toHaveValue('0.77')
  expect(await box.locator('tbody tr[data-index]').count()).toBeLessThan(35)
  await expect(tools).toContainText('范围外关注')
  await tools.getByText('回到 ATM').click()
  await expect(editor).toBeInViewport()
  await expect(editor).toHaveValue('0.77')
  for (const [name, count] of [['持仓', 2], ['挂单', 1], ['异常', 2], ['ATM±10', 21], ['全部', 150]] as const) {
    await tools.getByText(name, { exact: true }).click()
    await expect(box.locator('table')).toHaveAttribute('aria-rowcount', String(count + 2))
  }
})

test('curve updates retain the SVG and remove unavailable series', async ({ page }) => {
  await install(page, chain())
  let push: (message: string) => void = () => {}
  await page.routeWebSocket(/ws\/market/, socket => { push = message => socket.send(message) })
  await page.goto('/option-panel/ag2701')
  const host = page.getByTestId('iv-scatter-canvas')
  const teal = host.locator('path[stroke="#0f766e"]')
  await expect(teal.first()).toBeAttached({ timeout: 30000 })
  const original = await host.locator('svg').elementHandle()
  for (const normal of [false, true]) {
    push(JSON.stringify(chain(STRIKES, normal)))
    await expect.poll(() => teal.count()).toBe(normal ? 1 : 0)
    expect(await original!.evaluate(el => el.isConnected)).toBe(true)
  }
  await host.evaluate(node => { node.style.display = 'none' })
  const gated = chain(STRIKES, false)
  push(JSON.stringify(gated))
  await expect(page.getByTestId('iv-fit-chip')).toContainText('仅骨架')
  await expect(teal).toHaveCount(1)
  await host.evaluate(node => { node.style.display = '' })
  await expect(teal).toHaveCount(0)
  await page.setViewportSize({ width: 1600, height: 900 })
  await expect.poll(() => host.evaluate(el => Math.abs(el.clientWidth - Number(el.querySelector('svg')?.getAttribute('width'))))).toBeLessThan(2)
})
