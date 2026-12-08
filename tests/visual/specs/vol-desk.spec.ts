import { expect, test, type Page } from '@playwright/test'
import { inkRatio } from '../support/png-ink.mjs'

/**
 * Volatility desk (T-062) interaction and paint checks.
 *
 * The desk only reads `/api/v1/vol-desk/**` plus the runner's `carry_state`
 * event, so these tests install a deterministic snapshot of that contract and
 * then drive the real pages. Screenshots are written to the Playwright output
 * directory; the assertions read the DOM and the decoded pixels instead of the
 * preview image.
 */

const FORWARD = 14_000
const YEARS = 0.14
const RATE = 0.02
const STRIKES = [12_000, 12_500, 13_000, 13_500, 14_000, 14_500, 15_000, 15_500, 16_000]

const truth = (strike: number) => {
  const k = Math.log(strike / FORWARD)
  return 0.255 - 0.12 * k + 0.35 * k * k
}
const normCdf = (x: number) => {
  const t = 1 / (1 + 0.2316419 * Math.abs(x))
  const poly = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937
    + t * (-1.821255978 + t * 1.330274429))))
  const cdf = 1 - Math.exp(-0.5 * x * x) / Math.sqrt(2 * Math.PI) * poly
  return x >= 0 ? cdf : 1 - cdf
}
const bs = (forward: number, strike: number, years: number, vol: number, call: boolean) => {
  const sqrtT = Math.sqrt(years)
  const d1 = (Math.log(forward / strike) + 0.5 * vol * vol * years) / (vol * sqrtT)
  const d2 = d1 - vol * sqrtT
  const df = Math.exp(-RATE * years)
  return call
    ? df * (forward * normCdf(d1) - strike * normCdf(d2))
    : df * (strike * normCdf(-d2) - forward * normCdf(-d1))
}
const halfWidth = (ratio: number) => (1.2 + 0.7 * Math.min(1, Math.abs(Math.log(ratio)) / 0.15)) / 100
const grid = Array.from({ length: 41 }, (_, i) => Math.round((0.85 + i * 0.01) * 100) / 100)
const modelCurve = grid.map((ratio) => 0.255 - 0.12 * Math.log(ratio) + 0.35 * Math.log(ratio) ** 2)

function contract(strike: number, call: boolean, opportunity: 'BUY' | 'SELL' | null) {
  const vol = truth(strike) + 0.005
  const theo = bs(FORWARD, strike, YEARS, vol, call)
  const cap = bs(FORWARD, strike, YEARS, vol - halfWidth(strike / FORWARD), call)
  const floor = bs(FORWARD, strike, YEARS, vol + halfWidth(strike / FORWARD), call)
  const half = 0.5
  return {
    instrumentId: `ag2702${call ? 'C' : 'P'}${strike}`,
    code: `${call ? 'C' : 'P'}${strike}`,
    callPut: call ? 'C' : 'P',
    strike,
    k: Math.round(Math.log(strike / FORWARD) * 1e6) / 1e6,
    bid: opportunity === 'SELL' ? Math.round((floor + half) * 2) / 2
      : Math.round((theo - half) * 2) / 2,
    bidQty: 8,
    ask: opportunity === 'BUY' ? Math.round((cap - half) * 2) / 2
      : Math.round((theo + half) * 2) / 2,
    askQty: 5,
    ageMs: 120,
    bidIv: truth(strike),
    askIv: truth(strike) + 0.004,
    baseThetaVolPt: Math.round((truth(strike) - 0.255) * 1e4) / 100,
    thetaOverrideVolPt: strike === 14_000 && call ? 0.3 : 0,
    thetaVolPt: Math.round(((truth(strike) - 0.255) * 100
      + (strike === 14_000 && call ? 0.3 : 0)) * 1e4) / 1e4,
    bandWidthMult: strike === 14_000 && call ? 1.25 : 1,
    modelVol: truth(strike),
    effectiveVol: Math.round((truth(strike) + 0.005) * 1e6) / 1e6,
    theo: Math.round(theo * 100) / 100,
    buyCap: Math.round(cap * 2) / 2,
    sellFloor: Math.round(floor * 2) / 2,
    tickSize: 0.5,
    ourBid: strike === 14_000 && call ? Math.round(cap * 2) / 2 : null,
    ourBidQty: strike === 14_000 && call ? 1 : null,
    ourAsk: strike === 14_500 && !call ? Math.round(floor * 2) / 2 : null,
    ourAskQty: strike === 14_500 && !call ? 1 : null,
    netQty: strike === 14_000 && call ? 2 : strike === 14_000 && !call ? -1 : 0,
    delta: 0.5,
    opportunity,
    checks: ['QUOTE_FRESH', 'TWO_SIDED', 'SPREAD_OK', 'IV_VALID', 'CURVE_OK', 'BAND_OK'],
    failedChecks: [],
  }
}

const contracts = STRIKES.flatMap((strike) => [
  contract(strike, true, strike === 14_500 ? 'BUY' : null),
  contract(strike, false, strike === 13_500 ? 'SELL' : null),
])

const strategy = (product: string, productName: string) => ({
  id: `CARRY-${product}-01`,
  name: `${product} ${productName}波动率`,
  version: 'v18',
  currentVersion: 'v18',
  deploymentState: 'ACTIVE',
  accountId: 'SIMVENUE-001',
  orsId: 'ors-simvenue-001',
  product,
  productName,
  autoQuote: false,
})

const expirySnapshot = {
  expiry: 2702,
  underlyingId: 'ag2702',
  expiryDate: '2027-01-24',
  forwardMid: FORWARD,
  yearsToExpiry: YEARS,
  marketStatus: 'OK',
  curveStatus: 'OK',
  bandStatus: 'OK',
  openState: 'PENDING_CONFIRM',
  blockReasons: [],
  model: { status: 'OK', strikes: STRIKES.length, atmVol: 0.255, skew: -0.12, curvature: 0.35 },
  pivotShiftVolPt: 0.5,
  effectiveAtmVol: 0.26,
  band: { status: 'OK', halfWidthVolPt: 1.2, wingHalfWidthVolPt: 1.9 },
  gridK: grid,
  gridModel: modelCurve,
  gridEffective: modelCurve.map((vol) => vol + 0.005),
  gridBandLower: modelCurve.map((vol, i) => vol - halfWidth(grid[i])),
  gridBandUpper: modelCurve.map((vol, i) => vol + halfWidth(grid[i])),
  netDeltaLots: 0.4,
  buyOpportunities: 1,
  sellOpportunities: 1,
  contracts,
}

const rows = [
  { ...strategy('AG', '白银'), expiry: 2702, openState: 'PENDING_CONFIRM' },
  { ...strategy('AG', '白银'), expiry: 2703, openState: 'WATCHING' },
  { ...strategy('CU', '铜'), expiry: 2702, openState: 'BLOCKED' },
  { ...strategy('CU', '铜'), expiry: 2703, openState: 'WATCHING' },
  { ...strategy('AL', '铝'), expiry: 2702, openState: 'PENDING_CONFIRM' },
].map((row) => ({
  strategyId: row.id,
  product: row.product,
  productName: row.productName,
  version: row.version,
  deploymentState: row.deploymentState,
  stale: false,
  stateAgeMs: 620,
  expiry: row.expiry,
  underlyingId: `${row.product.toLowerCase()}${row.expiry}`,
  expiryDate: row.expiry === 2702 ? '2027-01-24' : '2027-02-24',
  curveStatus: 'OK',
  bandStatus: row.openState === 'BLOCKED' ? 'MISSING' : 'OK',
  openState: row.openState,
  blockReasons: row.openState === 'BLOCKED' ? ['BAND_MISSING'] : [],
  buyOpportunities: row.openState === 'BLOCKED' ? null
    : row.openState === 'PENDING_CONFIRM' ? 2 : 0,
  sellOpportunities: row.openState === 'BLOCKED' ? null
    : row.openState === 'PENDING_CONFIRM' ? 1 : 0,
  netDeltaLots: row.product === 'CU' ? -0.3 : 0.4,
}))

const state = {
  overview: {
    asOf: '2026-12-05T10:31:04+08:00',
    products: 3,
    productNames: ['白银', '铜', '铝'],
    expiries: 5,
    pendingOpportunities: 4,
    riskHints: 1,
    rows,
    opportunities: [
      { ...strategy('AG', '白银'), expiry: 2702, instrumentId: 'ag2702C14100', code: 'C14100',
        side: 'BUY', price: 122, qty: 5, limit: 124 },
      { ...strategy('AL', '铝'), expiry: 2702, instrumentId: 'al2702P20500', code: 'P20500',
        side: 'SELL', price: 153, qty: 4, limit: 150 },
    ],
    risks: [{ strategyId: 'CARRY-CU-01', product: 'CU', productName: '铜', expiry: 2702,
      blockReasons: ['BAND_MISSING'] }],
  },
  detail: {
    asOf: '2026-12-05T10:31:04+08:00',
    strategy: strategy('AG', '白银'),
    expiry: expirySnapshot,
    stale: false,
    ageMs: 620,
    draft: { expiry: 2702, draftHash: 'hash-draft-1', pivotShiftVolPt: 0.7,
      contracts: { ag2702C14000: { thetaVolPt: 0.3, bandWidthMult: 1.25 } },
      updatedBy: 'test_admin', updatedAt: '2026-12-05T10:29:00+08:00' },
    preview: null,
    knownInstruments: contracts.map((row) => row.instrumentId),
    blotter: {
      orders: [{ client_order_id: 900000101, instrument_id: 'ag2702C14000', side: 'B',
        offset_flag: 'OPEN', price: 122, qty: 1, filled_qty: 0, status: 'NEW',
        owner: 'STRATEGY', created_at: '2026-12-05 10:30:11' }],
      trades: [{ trade_id: 'TR-CARRY-1', client_order_id: 900000100,
        instrument_id: 'ag2702P13500', side: 'S', price: 128.5, qty: 1, fee: 0.05,
        created_at: '2026-12-05 10:22:40' }],
      positions: [
        { instrument_id: 'ag2702C14000', owner: 'STRATEGY', long_qty: 2, short_qty: 0,
          avg_price: 120 },
        { instrument_id: 'ag2702P14000', owner: 'STRATEGY', long_qty: 0, short_qty: 1,
          avg_price: 129 },
      ],
    },
  },
}

const calls = { draft: 0, publish: 0, reset: 0, preview: 0 }

async function installMocks(page: Page) {
  await page.route('**/api/v1/vol-desk/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({
      status, contentType: 'application/json', body: JSON.stringify(body),
    })
    if (path === '/api/v1/vol-desk/overview') return json(state.overview)
    if (path.endsWith('/ticket/preview')) {
      calls.preview++
      const ticket = JSON.parse(request.postData() ?? '{}')
      const contract = contracts.find((row) => row.instrumentId === ticket.instrumentId)!
      const limit = ticket.side === 'B' ? contract.buyCap : contract.sellFloor
      const outOfRange = ticket.side === 'B' ? ticket.price > limit : ticket.price < limit
      return json(outOfRange
        ? { ok: false, code: 'PRICE_OUT_OF_RANGE', message: `委托价超出策略限价 ${limit}` }
        : { ok: true, code: 'OK', message: '', opportunity: contract.opportunity, limit,
          marketPrice: ticket.side === 'B' ? contract.ask : contract.bid, marketQty: 5 })
    }
    if (path.endsWith('/ticket')) return json({ clientOrderId: 900000102, status: 'NEW' })
    if (path.endsWith('/draft') && method === 'PUT') {
      calls.draft++
      return json({ draft: state.detail.draft, preview: null })
    }
    if (path.endsWith('/draft') && method === 'DELETE') {
      state.detail.draft = null as never
      return json({ discarded: 1 })
    }
    if (path.endsWith('/publish')) {
      calls.publish++
      return json({ strategyId: 'CARRY-AG-01', expiry: 2702, version: 'v19', pivotShiftVolPt: 0.9 })
    }
    if (path.endsWith('/reset')) {
      calls.reset++
      return json({ strategyId: 'CARRY-AG-01', expiry: 2702, version: 'v19' })
    }
    if (path.includes('/strategies/CARRY-AG-01/expiries/2702')) return json(state.detail)
    return json({ message: `unmocked ${method} ${path}` }, 404)
  })
  await page.route('**/api/v1/me', (route) => route.fulfill({
    status: 200, contentType: 'application/json',
    body: JSON.stringify({ username: 'test_admin', role: 'ADMIN', canTrade: true }),
  }))
  await page.route('**/api/v1/ws-ticket', (route) => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify({ ticket: 'test' }),
  }))
}

const settle = async (page: Page) => {
  await page.waitForLoadState('load')
  await page.waitForTimeout(250)
}

test.describe('volatility desk', () => {
  test.beforeEach(async ({ page }) => {
    calls.draft = 0
    calls.publish = 0
    calls.reset = 0
    calls.preview = 0
    await page.addInitScript(() => {
      localStorage.setItem('qf_basic_auth', btoa('test_admin:test'))
    })
    await installMocks(page)
  })

  test('overview lists every product and expiry with painted rows', async ({ page }) => {
    await page.goto('/vol-desk')
    await expect(page.getByTestId('vol-desk-overview')).toBeVisible()
    await expect(page.getByTestId('vol-desk-matrix')).toBeVisible()
    await expect(page.getByTestId('vol-desk-row-AG-2702')).toBeVisible()
    await expect(page.getByTestId('vol-desk-row-CU-2702')).toBeVisible()
    await expect(page.getByTestId('vol-desk-risks')).toContainText('Band 缺失')
    await settle(page)

    // A blocked month shows a dash, never a zero.
    await expect(page.getByTestId('vol-desk-row-CU-2702')).toContainText('—')
    // Filters recompose the matrix without losing rows.
    await page.getByTestId('vol-desk-filter-blocked').click()
    await expect(page.locator('[data-testid^="vol-desk-row-"]')).toHaveCount(1)
    await page.getByTestId('vol-desk-state-filter').click()
    await expect(page.locator('[data-testid^="vol-desk-row-"]')).toHaveCount(5)

    const shot = test.info().outputPath('vol-desk-overview.png')
    await page.screenshot({ path: shot, fullPage: true })
    const matrix = await page.getByTestId('vol-desk-matrix').boundingBox()
    expect(matrix?.height ?? 0).toBeGreaterThanOrEqual(5 * 40)
    const ink = inkRatio(shot, {
      x0: Math.round(matrix!.x), y0: Math.round(matrix!.y),
      x1: Math.round(matrix!.x + matrix!.width), y1: Math.round(matrix!.y + matrix!.height),
    })
    expect(ink, `matrix ink=${ink}`).toBeGreaterThan(0.01)
  })

  test('expiry page shows the curve, the draft and the contract overrides', async ({ page }) => {
    await page.goto('/vol-desk/CARRY-AG-01/2702')
    await expect(page.getByTestId('vol-desk-expiry')).toBeVisible()
    await expect(page.getByTestId('vol-desk-curve')).toBeVisible()
    await expect(page.getByTestId('vol-desk-pivot')).toContainText('+0.50 vol pt')
    await expect(page.getByTestId('vol-desk-pivot-input')).toHaveValue('0.7')
    await expect(page.getByTestId('vol-desk-chain')).toContainText('1.25× 改')
    await expect(page.getByTestId('vol-desk-chain')).toContainText('C14500')
    await settle(page)

    const shot = test.info().outputPath('vol-desk-expiry.png')
    await page.screenshot({ path: shot, fullPage: true })
    const curve = await page.getByTestId('vol-desk-curve').boundingBox()
    const ink = inkRatio(shot, {
      x0: Math.round(curve!.x), y0: Math.round(curve!.y),
      x1: Math.round(curve!.x + curve!.width), y1: Math.round(curve!.y + curve!.height),
    })
    expect(ink, `curve ink=${ink}`).toBeGreaterThan(0.02)
    expect(await page.getByTestId('vol-desk-curve').locator('svg path').count())
      .toBeGreaterThan(4)
  })

  test('draft save, publish and model reset go through the API', async ({ page }) => {
    await page.goto('/vol-desk/CARRY-AG-01/2702')
    await page.getByTestId('vol-desk-pivot-input').fill('0.9')
    await page.getByRole('button', { name: '预览影响' }).click()
    await expect.poll(() => calls.draft).toBe(1)
    await expect(page.getByText('草稿未保存')).toHaveCount(0)

    await page.getByRole('button', { name: '发布草稿' }).click()
    await page.getByRole('button', { name: '发布', exact: true }).click()
    await expect.poll(() => calls.publish).toBe(1)

    await page.getByRole('button', { name: '恢复模型' }).click()
    await page.getByRole('button', { name: '恢复模型', exact: true }).last().click()
    await expect.poll(() => calls.reset).toBe(1)
  })

  test('the ticket refuses an out-of-range price and accepts a reviewed one', async ({ page }) => {
    await page.goto('/vol-desk/CARRY-AG-01/2702')
    await page.getByTestId('vol-desk-chain').getByText('C14500').click()
    await page.getByTestId('vol-desk-ticket-price').fill('999')
    await page.getByTestId('vol-desk-ticket-submit').click()
    await expect(page.getByRole('dialog')).toContainText('PRICE_OUT_OF_RANGE')
    await page.getByRole('button', { name: '知道了' }).click()

    await page.getByTestId('vol-desk-chain').getByText('C14500').click()
    await page.getByTestId('vol-desk-ticket-submit').click()
    await expect(page.getByText('复核通过')).toBeVisible()
    expect(calls.preview).toBeGreaterThanOrEqual(2)
  })

  test('neither page scrolls horizontally', async ({ page }) => {
    for (const path of ['/vol-desk', '/vol-desk/CARRY-AG-01/2702']) {
      await page.goto(path)
      await page.waitForTimeout(400)
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth - window.innerWidth)
      expect(overflow, `${path} widened the page`).toBeLessThanOrEqual(1)
    }
  })
})
