import assert from 'node:assert/strict'
import { chromium } from '@playwright/test'

const baseURL = process.env.QF_WEB_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const routeWaitMs = Number(process.env.QF_WS_ROUTE_WAIT_MS || 1800)
const detailWaitMs = Number(process.env.QF_WS_DETAIL_WAIT_MS || 12000)

const routes = [
  '/',
  '/strategy-center',
  '/orders',
  '/options',
  '/monitor',
  '/alerts',
  '/system-alerts',
  '/audit',
  '/approvals',
  '/indicators',
  '/manual-book',
  '/accounting',
  '/scheduler',
  '/calendar',
  '/fees',
  '/venues',
  '/execution',
  '/common-config',
  '/meta',
]

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL })
await context.addInitScript(({ username, password }) => {
  localStorage.setItem('qf_basic_auth', btoa(`${username}:${password}`))
  window.__wsStats = {
    created: 0,
    active: 0,
    closed: 0,
    types: {},
    simVenueTicks: 0,
    simVenueInstruments: {},
    indicatorIds: {},
    errors: [],
  }
  const Original = window.WebSocket
  window.WebSocket = class extends Original {
    constructor(...args) {
      super(...args)
      window.__wsStats.created += 1
      window.__wsStats.active += 1
      this.addEventListener('close', () => {
        window.__wsStats.active -= 1
        window.__wsStats.closed += 1
      })
      this.addEventListener('message', (event) => {
        try {
          if (/\/ws\/market/.test(String(args[0]))) {
            const payload = JSON.parse(event.data)
            const type = payload.type ?? 'unknown'
            window.__wsStats.types[type] = (window.__wsStats.types[type] ?? 0) + 1
            if (type === 'tick' && payload.counterpartyId === 'SIMVENUE') {
              window.__wsStats.simVenueTicks += 1
              window.__wsStats.simVenueInstruments[payload.instrumentId] =
                (window.__wsStats.simVenueInstruments[payload.instrumentId] ?? 0) + 1
            }
            if (type === 'indicator' && payload.id) {
              window.__wsStats.indicatorIds[payload.id] =
                (window.__wsStats.indicatorIds[payload.id] ?? 0) + 1
            }
          }
        } catch (error) {
          window.__wsStats.errors.push(String(error))
        }
      })
    }
  }
}, { username, password })

const page = await context.newPage()
const results = []
try {
  for (const path of routes) {
    await page.goto(path, { waitUntil: 'domcontentloaded', timeout: 60_000 })
    await page.waitForTimeout(routeWaitMs)
    const stats = await page.evaluate(() => window.__wsStats)
    results.push({ path, ...stats })
    assert.equal(stats.active, 1, `${path}: expected exactly one active /ws/market, got ${stats.active}`)
    assert.equal(stats.errors.length, 0, `${path}: websocket JSON errors: ${stats.errors.join('; ')}`)
    assert.ok(stats.simVenueTicks > 0, `${path}: no SIMVENUE tick received over websocket`)
  }

  // Detail view needs strategy_pnl + indicator in addition to ticks.
  await page.goto('/strategy-center', { waitUntil: 'domcontentloaded', timeout: 60_000 })
  await page.getByRole('row').filter({ hasText: 'TEST-STRAT-PAIR-01' }).first().click()
  await page.waitForTimeout(detailWaitMs)
  const detail = await page.evaluate(() => window.__wsStats)
  results.push({ path: '/strategy-center#detail', ...detail })
  assert.equal(detail.active, 1, `detail: expected exactly one active /ws/market, got ${detail.active}`)
  for (const type of ['tick', 'indicator', 'strategy_pnl', 'account_position']) {
    assert.ok((detail.types[type] ?? 0) > 0, `detail: missing websocket type ${type}`)
  }
  assert.ok((detail.indicatorIds['ik1_28b49cmze399se5hrxgs8xmxcg'] ?? 0) > 0,
    'detail: SIMVENUE EMA13 ag2612 indicator was not pushed over websocket')
  assert.ok((detail.simVenueInstruments.ag2612 ?? 0) > 0,
    'detail: no SIMVENUE ag2612 tick over websocket')
} finally {
  await browser.close()
}

const summary = results.map((row) => ({
  path: row.path,
  sockets: { created: row.created, active: row.active, closed: row.closed },
  types: row.types,
  simVenueTicks: row.simVenueTicks,
  simVenueInstruments: row.simVenueInstruments,
}))
console.log(JSON.stringify({ ok: true, pages: summary.length, results: summary }, null, 2))
