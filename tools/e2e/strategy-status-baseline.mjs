import assert from 'node:assert/strict'

const baseURL = process.env.QF_CONTROL_URL || 'https://101.43.54.190:8443'
const username = process.env.QF_CONTROL_USER || 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD || 'test'
const auth = 'Basic ' + Buffer.from(`${username}:${password}`).toString('base64')

async function api(path) {
  const response = await fetch(`${baseURL}${path}`, { headers: { Authorization: auth } })
  assert.equal(response.status, 200, `${path}: HTTP ${response.status}`)
  return response.json()
}

const overview = await api('/api/v1/strategy-center/overview')
const invariants = []
for (const strategy of overview.strategies) {
  const deployed = strategy.deploymentStatus === 'ACTIVE'
  invariants.push({
    id: strategy.id,
    deploymentId: strategy.deploymentId,
    deploymentStatus: strategy.deploymentStatus,
    actualState: strategy.actualState,
    runtimeInstanceId: strategy.runtimeInstanceId,
  })
  if (deployed) {
    assert.notEqual(strategy.deploymentId, null,
      `${strategy.id}: ACTIVE without strategy_deployments row`)
    assert.equal(strategy.actualState, 'RUNNING',
      `${strategy.id}: ACTIVE but agent actualState=${strategy.actualState}`)
    assert.ok(strategy.runtimeInstanceId,
      `${strategy.id}: ACTIVE without runtime_instances row`)
    assert.equal(strategy.runtimeInstanceStatus, 'UP',
      `${strategy.id}: ACTIVE but runtime instance is ${strategy.runtimeInstanceStatus}`)
  } else {
    assert.equal(strategy.deploymentId, null,
      `${strategy.id}: has deployment but reports ${strategy.deploymentStatus}`)
    assert.equal(strategy.deploymentStatus, 'UNDEPLOYED',
      `${strategy.id}: no deployment but deploymentStatus=${strategy.deploymentStatus}`)
    // Historical STOPPED runtime rows are audit data; they must not make the
    // strategy look deployed, but their presence is not an ACTIVE invariant.
  }
}

const detail = await api('/api/v1/strategy-center/strategies/TEST-STRAT-PAIR-01')
assert.equal(detail.strategy.deploymentStatus, 'ACTIVE')
assert.equal(detail.strategy.actualState, 'RUNNING')
assert.equal(detail.strategy.runtimeInstanceId, 'deploy-TEST-STRAT-PAIR-01')
assert.equal(detail.pnl.source, 'AGENT')
assert.ok(Array.isArray(detail.pnl.positions))

console.log(JSON.stringify({
  ok: true,
  count: invariants.length,
  strategies: invariants,
  detail: {
    deploymentId: detail.strategy.deploymentId,
    deploymentStatus: detail.strategy.deploymentStatus,
    actualState: detail.strategy.actualState,
    runtimeInstanceId: detail.strategy.runtimeInstanceId,
    pnlSource: detail.pnl.source,
  },
}, null, 2))
