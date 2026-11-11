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
      strategyType: 'custom',
      status: 'DRAFT',
      version: 'v1',
      configJson: '{}',
    }),
  })
  checks.created = created.status === 200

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

  browser = await chromium.launch({ headless: true })
  const context = await browser.newContext({ ignoreHTTPSErrors: true, baseURL: webURL })
  await context.addInitScript(({ u, p }) => localStorage.setItem(
    'qf_basic_auth', btoa(`${u}:${p}`)), { u: user, p: pass })
  const page = await context.newPage()
  const httpErrors = []
  page.on('dialog', (dialog) => dialog.accept())
  page.on('response', async (response) => {
    if (response.url().includes('/api/v1/') && response.status() >= 400) {
      httpErrors.push(`${response.status()} ${response.url()}`)
    }
  })

  await page.goto('/strategy-center', { waitUntil: 'networkidle' })
  const row = page.getByRole('row').filter({ hasText: strategyId }).first()
  await row.click()
  await page.waitForTimeout(1000)
  checks.detail = (await page.locator('body').innerText()).includes('规则 / 账户')

  await page.getByRole('button', { name: '更新版本' }).evaluate((el) => el.click())
  await page.waitForTimeout(500)
  const dialog = page.getByRole('dialog')
  await dialog.waitFor({ state: 'visible' })
  await dialog.locator('input').first().fill('v2')
  await dialog.getByRole('button', { name: '保存并部署' }).click({ force: true })
  await page.waitForTimeout(1500)
  checks.version = (await page.locator('body').innerText()).includes('v2')

  await page.getByRole('button', { name: '停止并平仓' }).evaluate((el) => el.click())
  await page.waitForTimeout(1500)
  checks.emergency = (await page.locator('body').innerText()).includes('已执行停止/撤单/平仓')

  await page.getByRole('button', { name: '复制策略' }).evaluate((el) => el.click())
  await page.waitForTimeout(500)
  const copyDialog = page.getByRole('dialog')
  await copyDialog.locator('input').first().fill(`E2E-FORK-${stamp}`)
  await copyDialog.getByRole('button', { name: '复制' }).click({ force: true })
  await page.waitForTimeout(2000)
  checks.forked = (await page.locator('body').innerText()).includes('已复制为')

  checks.noHttpErrors = httpErrors.length === 0
  if (!checks.noHttpErrors) console.error('http errors:', httpErrors)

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
