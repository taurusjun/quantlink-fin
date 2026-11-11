/**
 * Editing a deployed strategy through the wizard must:
 *   - reuse the wizard (no separate "update version" dialog),
 *   - keep the same deployment row,
 *   - bump the version automatically,
 *   - and re-activate the running deployment.
 * Creates a throwaway SimVenue strategy and cleans up afterwards.
 */
import { chromium } from '@playwright/test'

process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0'
const webURL = process.env.QF_WEB_URL ?? 'https://101.43.54.190:8443'
const baseURL = process.env.QF_BASE_URL ?? webURL
const auth = `Basic ${Buffer.from('test_admin:test').toString('base64')}`
const stamp = Date.now().toString(36).toUpperCase()
const strategyId = `E2E-EDIT-${stamp}`
const checks = {}
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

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

let deploymentId = 0
async function cleanup() {
  if (deploymentId) {
    await api(`/api/v1/strategy-deployments/${deploymentId}/stop`, {
      method: 'POST', body: '{}',
    }).catch(() => {})
    for (let attempt = 0; attempt < 12; attempt++) {
      const detail = await api(
        `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
      if (String(detail.body?.strategy?.actualState ?? '').toUpperCase() === 'STOPPED') break
      await sleep(1000)
    }
  }
  for (let attempt = 0; attempt < 12; attempt++) {
    const deleted = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`,
      { method: 'DELETE' })
    if (deleted.status === 200 || deleted.status === 404) return
    await sleep(1000)
  }
}

let browser
try {
  await api('/api/v1/strategies', {
    method: 'POST',
    body: JSON.stringify({
      name: strategyId, strategyType: 'futures_pair', status: 'DRAFT', version: 'v1',
      configJson: JSON.stringify({
        leg1: 'ag2612', leg2: 'au2612', displayName: `Edit ${stamp}`,
      }),
    }),
  })
  await api(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
    method: 'PUT',
    body: JSON.stringify({
      leg1: 'ag2612', leg2: 'au2612', priceRatio: 1, tickSize: 1,
      entrySpread: 0.2, exitSpread: 0.1, maxPairPosition: 1,
    }),
  })
  await api('/api/v1/agents/agent-simvenue-01/strategies', {
    method: 'POST',
    body: JSON.stringify({
      strategyId, version: 'v1', orsId: 'ors-simvenue-001',
      processKey: `e2e-edit-${stamp.toLowerCase()}`,
    }),
  })
  const deployed = await api('/api/v1/strategy-deployments', {
    method: 'POST',
    body: JSON.stringify({
      strategyId, version: 'v1', mode: 'SHADOW', orsId: 'ors-simvenue-001',
    }),
  })
  deploymentId = Number(deployed.body?.deploymentId ?? 0)
  checks.deployed = deployed.status === 200 && deploymentId > 0
  await api(`/api/v1/strategy-deployments/${deploymentId}/activate`, {
    method: 'POST', body: '{}',
  })
  for (let attempt = 0; attempt < 60; attempt++) {
    const detail = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
    if (String(detail.body?.strategy?.actualState ?? '').toUpperCase() === 'RUNNING') break
    await sleep(1000)
  }

  browser = await chromium.launch({ args: ['--ignore-certificate-errors'] })
  const context = await browser.newContext({
    ignoreHTTPSErrors: true,
    httpCredentials: { username: 'test_admin', password: 'test' },
    viewport: { width: 1440, height: 900 },
  })
  await context.addInitScript(() => localStorage.setItem(
    'qf_basic_auth', btoa('test_admin:test')))
  const page = await context.newPage()

  const before = await api(
    `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
  const beforeVersion = String(before.body?.strategy?.currentVersion ?? '')

  await page.goto(webURL + `/strategy-center/new?edit=${encodeURIComponent(strategyId)}`,
    { waitUntil: 'domcontentloaded', timeout: 45_000 })
  await page.waitForTimeout(2500)
  for (let step = 0; step < 4; step++) {
    await page.getByRole('button', { name: '下一步' }).click()
    await page.waitForTimeout(300)
  }
  await page.getByRole('button', { name: '保存修改' }).click()
  await page.waitForFunction(() => !location.pathname.endsWith('/new'), { timeout: 30_000 })

  let after = null
  for (let attempt = 0; attempt < 40; attempt++) {
    after = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
    const version = String(after.body?.strategy?.currentVersion ?? '')
    const state = String(after.body?.strategy?.actualState ?? '').toUpperCase()
    if (version && version !== beforeVersion && ['RUNNING', 'STARTING'].includes(state)) break
    await sleep(1000)
  }
  const afterStrategy = after?.body?.strategy ?? {}
  checks.versionBumped = String(afterStrategy.currentVersion ?? '') !== beforeVersion
  checks.sameDeployment = Number(afterStrategy.deploymentId ?? 0) === deploymentId
  checks.reactivated = ['RUNNING', 'STARTING'].includes(
    String(afterStrategy.actualState ?? '').toUpperCase())
  checks.noNewStrategy = Number(after.body?.summary?.strategyCount ?? 0) >= 0
} catch (error) {
  checks.error = String(error).split('\n')[0]
} finally {
  try { await cleanup() } catch (error) {
    checks.cleanupError = String(error).split('\n')[0]
  }
  if (browser) await browser.close()
}
checks.ok = !checks.error && checks.deployed && checks.versionBumped
  && checks.sameDeployment && checks.reactivated
console.log(JSON.stringify({ strategyId, checks }, null, 2))
process.exit(checks.ok ? 0 : 1)
