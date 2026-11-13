import assert from 'node:assert/strict'

const baseURL = process.env.QF_CONTROL_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const strategyId = process.env.QF_PNL_STRATEGY || 'TEST-STRAT-PAIR-01'
const accountId = process.env.QF_PNL_ACCOUNT || 'SIMVENUE-001'
const orsId = process.env.QF_PNL_ORS || 'ors-simvenue-001'
const instrument = process.env.QF_PNL_INSTRUMENT || 'ag2612'
const auth = 'Basic ' + Buffer.from(`${username}:${password}`).toString('base64')
const cleanup = process.env.QF_PNL_CLEANUP === '1'

async function api(path, options = {}) {
  const response = await fetch(`${baseURL}${path}`, {
    ...options,
    headers: { Authorization: auth, 'Content-Type': 'application/json', ...(options.headers ?? {}) },
  })
  const text = await response.text()
  let body = null
  try { body = text ? JSON.parse(text) : null } catch { body = text }
  return { status: response.status, body }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

async function strategyDetail() {
  const result = await api(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
  assert.equal(result.status, 200, `strategy detail HTTP ${result.status}: ${JSON.stringify(result.body)}`)
  return result.body
}

async function quote() {
  const result = await api('/api/v1/market/ticks?counterpartyId=SIMVENUE&exchange=SHFE'
    + `&instrumentId=${encodeURIComponent(instrument)}`)
  assert.equal(result.status, 200, `quote HTTP ${result.status}`)
  return result.body
}

async function order(side, offset, price, qty) {
  const result = await api('/api/v1/strategy/orders', {
    method: 'POST',
    body: JSON.stringify({
      strategyId, orsId, accountId, instrumentId: instrument,
      side, price, qty, offset, timeInForce: 'DAY', signal: 'SIMVENUE_PNL_E2E',
    }),
  })
  return result
}

function agPosition(detail) {
  return (detail.pnl?.positions ?? []).find((row) => row.instrumentId === instrument) ?? null
}

function strategyNet(detail) {
  const row = (detail.positions ?? []).find((item) => item.instrument_id === instrument)
  return row ? Number(row.long_qty) - Number(row.short_qty) : 0
}

async function waitFor(description, predicate, timeoutMs = 15_000) {
  const deadline = Date.now() + timeoutMs
  let last = null
  while (Date.now() < deadline) {
    last = await strategyDetail()
    if (predicate(last)) return last
    await sleep(500)
  }
  assert.fail(`${description} timeout; last=${JSON.stringify({
    positions: last?.pnl?.positions,
    source: last?.pnl?.source,
    markSource: last?.pnl?.markSource,
    strategyPositions: last?.positions,
  })}`)
}

async function captureBaseline() {
  const tradingDay = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Shanghai' })
  const result = await api('/api/v1/position-snapshots/capture', {
    method: 'POST',
    body: JSON.stringify({ tradingDay, sessionType: 'DAY', source: 'MANUAL' }),
  })
  assert.equal(result.status, 200,
    `position snapshot HTTP ${result.status}: ${JSON.stringify(result.body)}`)
  return result.body
}

async function flatten() {
  for (let attempt = 0; attempt < 2; attempt++) {
    const detail = await strategyDetail()
    const net = strategyNet(detail)
    if (net === 0) return
    const tick = await quote()
    const side = net > 0 ? 'S' : 'B'
    const price = net > 0 ? Number(tick.bidPrice) - 20 : Number(tick.askPrice) + 20
    const result = await order(side, 'CLOSE', price, Math.abs(net))
    assert.equal(result.status, 200, `flatten HTTP ${result.status}: ${JSON.stringify(result.body)}`)
    await waitFor('flatten', (current) => strategyNet(current) === 0)
  }
}

let opened = false
try {
  const before = await strategyDetail()
  assert.equal(before.strategy.deploymentStatus, 'ACTIVE')
  assert.equal(before.strategy.actualState, 'RUNNING')
  assert.ok(before.strategy.runtimeInstanceId, 'running deployment must have runtime instance')
  if (strategyNet(before) === 0) {
    await flatten()
    await captureBaseline()
    await sleep(6_000)
    const tick = await quote()
    const openPrice = Number(tick.askPrice) + 20
    const open = await order('B', 'OPEN', openPrice, 1)
    assert.equal(open.status, 200, `open HTTP ${open.status}: ${JSON.stringify(open.body)}`)
    opened = true
  }

  const filled = await waitFor('SIMVENUE position + agent PnL', (detail) =>
    Boolean(agPosition(detail)) && detail.pnl?.source === 'AGENT',
    20_000)
  const position = agPosition(filled)
  assert.equal(filled.pnl.markSource, 'SCOPED_TICK', 'PnL must be marked by a scoped SIMVENUE tick')
  assert.equal(filled.pnl.stale, false, 'PnL must not be stale after fill')
  assert.ok(Number.isFinite(Number(filled.pnl.pnl)), 'PnL must be numeric')
  assert.ok(position, 'runtime PnL must contain the ag2612 leg position')

  const pnl1 = Number(filled.pnl.pnl)
  await sleep(5_000)
  const after = await strategyDetail()
  const pnl2 = Number(after.pnl.pnl)
  const position2 = agPosition(after)
  assert.equal(after.pnl.source, 'AGENT')
  assert.equal(after.pnl.markSource, 'SCOPED_TICK')
  assert.equal(after.pnl.stale, false)
  assert.ok(position2, 'position must remain after the mark refresh')
  assert.notEqual(pnl1, pnl2, 'PnL must change when the scoped mark changes')

  if (cleanup) {
    await flatten()
    opened = false
  }
  const flat = await strategyDetail()

  console.log(JSON.stringify({
    ok: true,
    strategyId,
    instrument,
    fill: { position },
    pnlSamples: [pnl1, pnl2],
    afterClose: {
      source: flat.pnl.source,
      markSource: flat.pnl.markSource,
      stale: flat.pnl.stale,
      positions: flat.pnl.positions,
      cleanup,
    },
  }, null, 2))
} finally {
  if (opened && cleanup) {
    try { await flatten() } catch (error) {
      console.error('cleanup failed:', error instanceof Error ? error.message : error)
    }
  }
}
