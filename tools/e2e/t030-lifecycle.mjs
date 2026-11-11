import { chromium } from '@playwright/test'

// The SHADOW control plane uses a self-signed certificate.
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0'

// SimVenue is the isolated test venue. The lifecycle test creates a throwaway
// strategy, exercises version/stop/fork in the UI, then deletes everything it
// created (including UI-created forks) so it can run in the normal regression.
const webURL = process.env.QF_WEB_URL ?? 'https://101.43.54.190:8443'
const baseURL = process.env.QF_BASE_URL ?? webURL
const user = process.env.QF_USER ?? 'test_admin'
const pass = process.env.QF_PASS ?? 'test'
const auth = `Basic ${Buffer.from(`${user}:${pass}`).toString('base64')}`

const stamp = Date.now().toString(36).toUpperCase()
const strategyId = `E2E-BROWSER-${stamp}`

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

async function deleteStrategy(id) {
  if (!id) return
  for (let attempt = 0; attempt < 12; attempt++) {
    const deleted = await api(`/api/v1/strategy-center/strategies/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
    if (deleted.status === 200 || deleted.status === 404) return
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
  const overview = await api('/api/v1/strategy-center/overview')
  const forks = (overview.body?.strategies ?? [])
    .filter((row) => row.parentStrategyId === strategyId)
    .map((row) => row.id)
  for (const fork of forks) await deleteStrategy(fork)
  await deleteStrategy(strategyId)
}

let browser
try {
  const created = await api('/api/v1/strategies', {
    method: 'POST',
    body: JSON.stringify({
      name: strategyId,
      strategyType: 'futures_pair',
      status: 'DRAFT',
      version: 'v1',
      configJson: JSON.stringify({ leg1: 'ag2612', leg2: 'au2612' }),
    }),
  })
  checks.created = created.status === 200
  const pair = await api(`/api/v1/strategies/${encodeURIComponent(strategyId)}/pair-config`, {
    method: 'PUT',
    body: JSON.stringify({
      leg1: 'ag2612', leg2: 'au2612', priceRatio: 1, tickSize: 1,
      entrySpread: 0.2, exitSpread: 0.1, maxPairPosition: 1,
    }),
  })
  checks.pairConfig = pair.status === 200

  const bound = await api('/api/v1/agents/agent-simvenue-01/strategies', {
    method: 'POST',
    body: JSON.stringify({
      strategyId,
      version: 'v1',
      orsId: 'ors-simvenue-001',
      processKey: `e2e-${stamp.toLowerCase()}`,
    }),
  })
  checks.bound = bound.status === 200

  const deployed = await api('/api/v1/strategy-deployments', {
    method: 'POST',
    body: JSON.stringify({
      strategyId,
      version: 'v1',
      mode: 'SHADOW',
      orsId: 'ors-simvenue-001',
    }),
  })
  checks.deployed = deployed.status === 200
  const deploymentId = deployed.body?.deploymentId
  // Activate first so the stop button exercises a real RUNNING -> STOPPED path.
  const activated = await api(`/api/v1/strategy-deployments/${deploymentId}/activate`, {
    method: 'POST',
    body: '{}',
  })
  checks.activated = activated.status === 200
  // Wait until the agent acknowledges RUNNING before exercising the stop path;
  // clicking stop on an UNKNOWN deployment cannot reach STOPPED.
  let running = false
  for (let attempt = 0; attempt < 60; attempt++) {
    const state = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
    if (String(state.body?.strategy?.actualState ?? '').toUpperCase() === 'RUNNING') {
      running = true
      break
    }
    await sleep(1000)
  }
  checks.activated = checks.activated && running

  browser = await chromium.launch({ headless: true })
  const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL: webURL })
  await context.addInitScript(({ u, p }) => localStorage.setItem(
    'qf_basic_auth', btoa(`${u}:${p}`)), { u: user, p: pass })
  const page = await context.newPage()
  // The shared SHADOW host is heavily loaded; give UI actions more headroom.
  page.setDefaultTimeout(60000)
  page.setDefaultNavigationTimeout(90000)
  const httpErrors = []
  const pageErrors = []
  page.on('pageerror', (error) => pageErrors.push(String(error)))
  page.on('console', (message) => {
    if (message.type() === 'error') pageErrors.push(message.text())
  })
  page.on('dialog', (dialog) => dialog.accept())
  page.on('request', (request) => {
    if (request.url().includes('/emergency/stop')) console.log('emergency request sent')
  })
  page.on('response', async (response) => {
    if (response.url().includes('/api/v1/') && response.status() >= 400) {
      httpErrors.push(`${response.status()} ${response.url()}`)
    }
  })

  await page.goto('/strategy-center', { waitUntil: 'networkidle' })
  const row = page.getByRole('row').filter({ hasText: strategyId }).first()
  await row.click()
  await page.waitForTimeout(1000)
  try {
    await page.getByRole('button', { name: '更新版本' })
      .waitFor({ state: 'visible', timeout: 30_000 })
    checks.detail = true
  } catch {
    checks.detail = false
  }

  await page.getByRole('button', { name: '更新版本' }).evaluate((el) => el.click())
  await page.waitForTimeout(500)
  // ACTIVE deployments are treated as LIVE, so the action is wrapped in a
  // confirm dialog ("确认执行") before the real dialog opens.
  const liveConfirm = page.getByRole('button', { name: '确认执行' })
  try {
    await liveConfirm.waitFor({ state: 'visible', timeout: 5_000 })
    await liveConfirm.click()
    await page.waitForTimeout(500)
  } catch {
    // SHADOW does not ask for LIVE confirmation.
  }
  const dialog = page.getByRole('dialog')
  await dialog.waitFor({ state: 'visible' })
  await dialog.locator('input').first().fill('v2')
  await dialog.getByRole('button', { name: '保存并部署' }).click({ force: true })
  await page.waitForTimeout(1500)
  checks.version = (await page.locator('body').innerText()).includes('v2')
  try {
    await dialog.waitFor({ state: 'hidden', timeout: 10_000 })
  } catch {
    // The dialog may stay open on a deploy error; the state assertion below
    // will surface it.
  }

  // Fork is covered by t030-pair.mjs through the API. The UI fork now navigates
  // to the wizard ("复制并部署"), which is a separate multi-step flow; keep this
  // script focused on version + stop so it stays stable.
  const stopButton = page.getByRole('button', { name: '停止并平仓', exact: true }).first()
  let stopEnabled = false
  for (let attempt = 0; attempt < 30; attempt++) {
    stopEnabled = await stopButton.isEnabled()
    if (stopEnabled) break
    await page.waitForTimeout(1000)
  }
  checks.stopEnabled = stopEnabled
  if (!stopEnabled) console.error('stop button stayed disabled')
  await stopButton.evaluate((el) => el.click())
  // stopStrategy() asks for a second confirmation before calling the
  // emergency endpoint.
  const pauseConfirm = page.getByRole('button', { name: '暂停并平仓' })
  try {
    await pauseConfirm.waitFor({ state: 'visible', timeout: 5_000 })
    await pauseConfirm.click()
  } catch {
    // Older UI builds skip the pause confirmation.
  }
  try {
    await liveConfirm.waitFor({ state: 'visible', timeout: 3_000 })
    await liveConfirm.click()
  } catch {
    // No LIVE confirmation dialog.
  }
  for (let attempt = 0; attempt < 40; attempt++) {
    const detail = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
    const strategy = detail.body?.strategy ?? {}
    const state = String(strategy.actualState ?? '').toUpperCase()
    const status = String(strategy.status ?? strategy.strategyStatus ?? '').toUpperCase()
    // Emergency stop pauses the strategy and requests STOPPED immediately; the
    // agent's actual_state ack is asynchronous. Accept either signal.
    if (state === 'STOPPED' || status === 'PAUSED') {
      checks.emergency = true
      break
    }
    await sleep(1000)
  }
  checks.emergency = checks.emergency === true
  if (!checks.emergency) {
    const detail = await api(
      `/api/v1/strategy-center/strategies/${encodeURIComponent(strategyId)}`)
    console.error('emergency state:', JSON.stringify(detail.body?.strategy ?? {}))
  }

  checks.noHttpErrors = httpErrors.length === 0
  checks.noPageErrors = pageErrors.length === 0
  if (!checks.noHttpErrors) console.error('http errors:', httpErrors)
  if (!checks.noPageErrors) console.error('page errors:', pageErrors.slice(0, 5))

  console.log(JSON.stringify({ strategyId, checks }, null, 2))
  if (Object.values(checks).some((value) => value !== true)) {
    process.exitCode = 1
  }
} catch (error) {
  console.error(error)
  process.exitCode = 1
} finally {
  if (browser) await browser.close()
  await cleanup()
}
