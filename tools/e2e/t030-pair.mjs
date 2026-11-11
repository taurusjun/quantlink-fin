import assert from 'node:assert/strict'

// The SHADOW control plane uses a self-signed certificate.
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0'

// SimVenue is the isolated test venue: strategies here never touch SimNow or
// SimShengli data. The script still cleans up after itself so repeated
// regression runs do not accumulate PAIR-SIMVENUE-* strategies.
const baseURL = process.env.QF_BASE_URL ?? 'https://101.43.54.190:8443'
const user = process.env.QF_USER ?? 'test_admin'
const pass = process.env.QF_PASS ?? 'test'
const auth = `Basic ${Buffer.from(`${user}:${pass}`).toString('base64')}`

async function api(path, options = {}) {
  const response = await fetch(`${baseURL}${path}`, {
    ...options,
    headers: {
      Authorization: auth,
      'Content-Type': 'application/json',
      ...(options.headers ?? {}),
    },
  })
  const text = await response.text()
  let body = null
  try { body = text ? JSON.parse(text) : null } catch { body = text }
  return { status: response.status, body, text }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

const stamp = Date.now().toString(36).toUpperCase()
const strategyId = `PAIR-SIMVENUE-${stamp}`
const copyName = `PAIR-COPY-${stamp}`
const initialConfig = {
  underlying: 'ag2612',
  leg1: 'ag2612',
  leg2: 'ag2706',
  displayName: `Pair E2E ${stamp}`,
  mode: 'SHADOW',
}

const result = {
  strategyId,
  copyStrategyId: null,
  checks: {},
}

/** Delete a strategy, stopping its deployment first if the guard refuses. */
async function deleteStrategy(id) {
  if (!id) return
  for (let attempt = 0; attempt < 12; attempt++) {
    const deleted = await api(`/api/v1/strategy-center/strategies/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
    if (deleted.status === 200) return
    if (deleted.status === 404) return
    if (deleted.status !== 409) {
      console.error(`cleanup ${id}: ${deleted.status} ${deleted.text}`)
      return
    }
    const overview = await api('/api/v1/strategy-center/overview')
    const row = overview.body?.strategies?.find((item) => item.id === id)
    if (row?.deploymentId) {
      await api(`/api/v1/strategy-deployments/${row.deploymentId}/stop`, {
        method: 'POST',
        body: '{}',
      })
    }
    await sleep(1500)
  }
  console.error(`cleanup ${id}: gave up after 12 attempts`)
}

async function cleanup() {
  await deleteStrategy(result.copyStrategyId)
  await deleteStrategy(strategyId)
}

try {
  const created = await api('/api/v1/strategies', {
    method: 'POST',
    body: JSON.stringify({
      name: strategyId,
      strategyType: 'futures_pair',
      status: 'DRAFT',
      version: 'v0.1.0',
      configJson: JSON.stringify(initialConfig),
    }),
  })
  assert.equal(created.status, 200, `create: ${created.status} ${created.text}`)

  const pairSaved = await api(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
    method: 'PUT',
    body: JSON.stringify({
      leg1: 'ag2612', leg2: 'ag2706', priceRatio: 1, tickSize: 1,
      entrySpread: 0.2, exitSpread: 0.1, maxPairPosition: 2,
    }),
  })
  assert.equal(pairSaved.status, 200, `pair-config: ${pairSaved.status} ${pairSaved.text}`)
  result.checks.pairConfigSaved = pairSaved.body.leg1 === 'ag2612'
    && pairSaved.body.leg2 === 'ag2706'

  const indicatorSpecs = [
    ['PAIR_SPREAD', '价差', ''],
    ['PAIR_ZSCORE', '价差 Z-Score', ''],
    ['PAIR_HEDGE_LATENCY', '对冲延迟', 'ms'],
  ]
  for (const [type, name, unit] of indicatorSpecs) {
    const indicator = await api('/api/v1/indicators', {
      method: 'POST',
      body: JSON.stringify({
        id: `${strategyId}-${type}`,
        name: `${strategyId} · ${name}`,
        indicatorType: type,
        symbol: 'ag2612/ag2706',
        strategyId,
        timeframe: '1m',
        paramsJson: '{"window":20}',
        unit,
        warningThreshold: type === 'PAIR_ZSCORE' ? 2 : 0,
        criticalThreshold: type === 'PAIR_ZSCORE' ? 3 : 0,
        enabled: true,
      }),
    })
    assert.equal(indicator.status, 200, `indicator ${type}: ${indicator.status} ${indicator.text}`)
  }

  const detail = await api(`/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
  assert.equal(detail.status, 200, `detail: ${detail.status} ${detail.text}`)
  result.checks.targetShowsBothLegs = String(detail.body.strategy.target).includes('ag2612')
    && String(detail.body.strategy.target).includes('ag2706')
  result.checks.detailHasPairConfig = detail.body.pairConfig?.leg1 === 'ag2612'
    && detail.body.pairConfig?.leg2 === 'ag2706'
  result.checks.detailHasIndicators = detail.body.indicators?.length === 3
  assert.equal(result.checks.targetShowsBothLegs, true, 'target must show both legs')
  assert.equal(result.checks.detailHasPairConfig, true, 'detail must include pairConfig')
  assert.equal(result.checks.detailHasIndicators, true, 'detail must include 3 indicators')

  const bound = await api('/api/v1/agents/agent-simvenue-01/strategies', {
    method: 'POST',
    body: JSON.stringify({
      strategyId,
      version: 'v0.1.0',
      orsId: 'ors-simvenue-001',
      processKey: strategyId.toLowerCase(),
    }),
  })
  assert.equal(bound.status, 200, `bind: ${bound.status} ${bound.text}`)

  const deployed = await api('/api/v1/strategy-deployments', {
    method: 'POST',
    body: JSON.stringify({
      strategyId,
      version: 'v0.1.0',
      mode: 'SHADOW',
      orsId: 'ors-simvenue-001',
    }),
  })
  assert.equal(deployed.status, 200, `deploy: ${deployed.status} ${deployed.text}`)

  const overview = await api('/api/v1/strategy-center/overview')
  assert.equal(overview.status, 200, `overview: ${overview.status}`)
  const sourceView = overview.body.strategies.find((row) => row.id === strategyId)
  result.checks.overviewShowsRulesAndAccount = sourceView?.counterpartyId === 'SIMVENUE'
    && sourceView?.accountId === 'SIMVENUE-001'
  result.checks.overviewShowsPairTarget = String(sourceView?.target).includes('ag2612')
    && String(sourceView?.target).includes('ag2706')
  result.checks.agentAndOrsAreSeparate = Boolean(sourceView?.agentId && sourceView?.orsId)
  assert.equal(result.checks.overviewShowsRulesAndAccount, true,
    'overview must expose rule/account')
  assert.equal(result.checks.overviewShowsPairTarget, true, 'overview must show pair target')

  const closeAttempt = await api('/api/v1/strategy/orders', {
    method: 'POST',
    body: JSON.stringify({
      strategyId,
      orsId: 'ors-simvenue-001',
      accountId: 'SIMVENUE-001',
      instrumentId: 'ag2612',
      side: 'S',
      price: 1,
      qty: 1,
      offset: 'CLOSE',
      timeInForce: 'DAY',
      signal: 'T030_PAIR_TEST',
    }),
  })
  result.checks.closeWithoutAttributionRejected = closeAttempt.status === 422
  assert.equal(result.checks.closeWithoutAttributionRejected, true,
    `pair close without attribution must be rejected: ${closeAttempt.status} ${closeAttempt.text}`)

  const copied = await api(
    `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}/fork`,
    { method: 'POST', body: JSON.stringify({ name: copyName }) },
  )
  assert.equal(copied.status, 200, `fork: ${copied.status} ${copied.text}`)
  result.copyStrategyId = copied.body.strategyId

  const copyDetail = await api(
    `/api/v1/strategy-center/strategies/${encodeURIComponent(result.copyStrategyId)}`)
  assert.equal(copyDetail.status, 200, `copy detail: ${copyDetail.status} ${copyDetail.text}`)
  result.checks.copyHasPairConfig = copyDetail.body.pairConfig?.leg1 === 'ag2612'
    && copyDetail.body.pairConfig?.leg2 === 'ag2706'
  result.checks.copyHasIndicators = copyDetail.body.indicators?.length === 3
  result.checks.copyHasNoPositions = copyDetail.body.positions?.length === 0
  result.checks.copyIsUnbound = !copyDetail.body.strategy.accountId
    && !copyDetail.body.strategy.agentId && !copyDetail.body.strategy.orsId
  result.checks.copyHasParent = copyDetail.body.strategy.parentStrategyId === strategyId
  assert.equal(result.checks.copyHasPairConfig, true, 'fork must copy pair config')
  assert.equal(result.checks.copyHasIndicators, true, 'fork must copy indicators')
  assert.equal(result.checks.copyHasNoPositions, true, 'fork must not copy positions')
  assert.equal(result.checks.copyIsUnbound, true, 'fork must not copy binding')
  assert.equal(result.checks.copyHasParent, true, 'fork must keep lineage')

  console.log(JSON.stringify(result, null, 2))
} catch (error) {
  console.error(error)
  process.exitCode = 1
} finally {
  await cleanup()
}
