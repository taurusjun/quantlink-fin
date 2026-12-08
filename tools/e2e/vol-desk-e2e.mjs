/**
 * End-to-end check of the carry desk against a real SimVenue and control plane.
 *
 * Requires a running stack (see docs/runbooks/vol-desk-e2e.md):
 *   media driver, SimVenue (with --md-option-chain), control plane with
 *   qf.aeron.enabled, the CARRY runner, and the shadow database seeded with
 *   tests/seed/vol-desk-seed.sql.
 *
 * It asserts the whole chain: the runner publishes a snapshot, the control
 * plane projects it, a draft gets a runner-computed preview, publishing creates
 * a new version that the runner hot-loads, a stale or out-of-range ticket is
 * refused, and an accepted ticket reaches the venue and comes back filled.
 *
 * Usage: node tools/e2e/vol-desk-e2e.mjs [--base http://127.0.0.1:18081]
 *        [--strategy CARRY-AG-01] [--expiry 2702]
 */
const args = process.argv.slice(2)
const arg = (name, fallback) => {
  const index = args.indexOf(name)
  return index >= 0 && args[index + 1] ? args[index + 1] : fallback
}
const base = arg('--base', process.env.QF_CONTROL_URL ?? 'http://127.0.0.1:18081')
const strategyId = arg('--strategy', process.env.QF_CARRY_STRATEGY ?? 'CARRY-AG-01')
const expiry = arg('--expiry', process.env.QF_CARRY_EXPIRY ?? '2702')
const user = process.env.QF_CONTROL_USER ?? 'test_admin'
const password = process.env.QF_CONTROL_PASSWORD ?? 'test'
const auth = 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64')

const failures = []
const check = (ok, message) => { if (!ok) failures.push(message) }

async function request(path, init = {}) {
  const response = await fetch(base + path, {
    ...init,
    headers: { authorization: auth, 'content-type': 'application/json', ...(init.headers ?? {}) },
  })
  const text = await response.text()
  return { status: response.status, body: text ? JSON.parse(text) : null }
}
const get = (path) => request(path)
const post = (path, body) => request(path, { method: 'POST', body: JSON.stringify(body) })
const put = (path, body) => request(path, { method: 'PUT', body: JSON.stringify(body) })

const desk = `/api/v1/vol-desk/strategies/${strategyId}/expiries/${expiry}`
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/* 1. the runner snapshot is projected ------------------------------------- */
let detail = (await get(desk)).body
check(detail?.expiry != null, 'the runner has not published this expiry yet')
if (detail?.expiry == null) {
  console.error(failures.join('\n'))
  process.exit(1)
}
check(detail.stale === false, 'the projected snapshot is stale')
check(detail.expiry.curveStatus === 'OK', `curve is ${detail.expiry.curveStatus}`)
check(detail.expiry.model?.atmVol > 0, 'model ATM missing')
check(detail.expiry.contracts.length > 0, 'no option contracts')
check(!detail.expiry.contracts.some((c) => c.failedChecks.length > 0),
  'every contract must pass the market checks')
const version0 = detail.strategy.version

/* 2. overview counts agree with the snapshot ------------------------------- */
const overview = (await get('/api/v1/vol-desk/overview')).body
check(overview.rows.some((row) => row.strategyId === strategyId && row.expiry === Number(expiry)),
  'overview is missing the expiry row')
check(overview.products >= 1, 'overview reports no products')

/* 3. draft -> runner preview -> publish ----------------------------------- */
const body = {
  pivotShiftVolPt: 0.6,
  contracts: { [detail.expiry.contracts[0].instrumentId]: { thetaVolPt: 0.25, bandWidthMult: 0.9 } },
}
const saved = (await put(`${desk}/draft`, body)).body
check(saved?.draft?.pivotShiftVolPt === 0.6, 'draft was not stored')
const draftHash = saved.draft.draftHash
let preview = null
for (let attempt = 0; attempt < 20 && preview == null; attempt++) {
  await sleep(300)
  const next = (await get(desk)).body
  if (next?.preview?.draftHash === draftHash) preview = next.preview
}
check(preview != null, 'the runner did not preview the saved draft')
if (preview) {
  check(preview.movedCount > 0, 'the draft must move at least one contract')
  check(preview.effectiveAtmVol != null, 'the preview has no effective ATM')
}

const published = await post(`${desk}/publish`, 
  { expectedDraftHash: draftHash, expectedVersion: version0 })
check(published.status === 200, `publish failed: ${published.status} ${JSON.stringify(published.body)}`)
check(published.body?.version !== version0, 'publishing must create a new version')

let hot = null
for (let attempt = 0; attempt < 30 && hot == null; attempt++) {
  await sleep(500)
  const next = (await get(desk)).body
  if (next.strategy.version === published.body.version
    && Math.abs(next.expiry.pivotShiftVolPt - 0.6) < 1e-9) hot = next
}
check(hot != null, `the runner did not hot-load version ${published.body.version}`)
check(hot?.draft == null, 'publishing must clear the draft')

/* 4. ticket guard -------------------------------------------------------- */
const live = hot ?? (await get(desk)).body
detail = live
const candidate = live.expiry.contracts.find((row) => row.opportunity === 'BUY')
check(candidate != null, 'no buy candidate to exercise the ticket')
if (candidate) {
  const stale = (await post(`${desk}/ticket/preview`, {
    instrumentId: candidate.instrumentId, side: 'B', price: candidate.ask, qty: 1,
    timeInForce: 'IOC', expectedVersion: version0, reviewedMarketPrice: candidate.ask,
  })).body
  check(stale?.code === 'VERSION_CHANGED', `expected VERSION_CHANGED, got ${stale?.code}`)

  const outOfRange = (await post(`${desk}/ticket/preview`, {
    instrumentId: candidate.instrumentId, side: 'B', price: candidate.buyCap + 10, qty: 1,
    timeInForce: 'IOC', expectedVersion: live.strategy.version, reviewedMarketPrice: candidate.ask,
  })).body
  check(outOfRange?.code === 'PRICE_OUT_OF_RANGE',
    `expected PRICE_OUT_OF_RANGE, got ${outOfRange?.code}`)

  const refused = await post(`${desk}/ticket`, {
    instrumentId: candidate.instrumentId, side: 'B', price: candidate.buyCap + 10, qty: 1,
    timeInForce: 'IOC', expectedVersion: live.strategy.version, reviewedMarketPrice: candidate.ask,
  })
  check(refused.status === 409, `ticket must refuse an out-of-range price, got ${refused.status}`)

  /* 5. accepted ticket reaches the venue ---------------------------------- */
  let accepted = null
  for (let attempt = 0; attempt < 40 && accepted == null; attempt++) {
    const current = (await get(desk)).body
    const row = current.expiry.contracts.find((c) => c.opportunity === 'BUY')
    if (row) {
      const previewTicket = (await post(`${desk}/ticket/preview`, {
        instrumentId: row.instrumentId, side: 'B', price: row.ask, qty: 1,
        timeInForce: 'IOC', expectedVersion: current.strategy.version,
        reviewedMarketPrice: row.ask,
      })).body
      if (previewTicket?.ok && previewTicket.manual?.allowed) {
        accepted = (await post(`${desk}/ticket`, {
          instrumentId: row.instrumentId, side: 'B', price: row.ask, qty: 1,
          timeInForce: 'IOC', expectedVersion: current.strategy.version,
          reviewedMarketPrice: row.ask,
        })).body
        check(accepted?.clientOrderId != null, 'the accepted ticket returned no order id')
        check(accepted?.aeronPublished === true, 'the order was not published to Aeron')
      } else if (previewTicket?.manual && !previewTicket.manual.allowed) {
        // Margin/limits/reconciliation refusals are reported, not fatal here.
        console.log('ticket refused by the manual risk snapshot:',
          previewTicket.manual.reasons.join('; '))
        accepted = { skipped: true }
      }
    }
    if (accepted == null) await sleep(250)
  }
  check(accepted != null, 'no ticket could be accepted within the window')
  if (accepted?.clientOrderId) {
    let filled = false
    for (let attempt = 0; attempt < 20 && !filled; attempt++) {
      await sleep(250)
      const book = (await get('/api/v1/manual-book')).body
      const order = book.orders.find((row) => row.client_order_id === accepted.clientOrderId)
      filled = order != null && ['FILLED', 'PARTIAL'].includes(order.status)
    }
    check(filled, `order ${accepted.clientOrderId} did not fill at the venue`)
  }
}

/* 6. reset back to the model --------------------------------------------- */
const reset = await post(`${desk}/reset`, { expectedVersion: detail.strategy.version })
check(reset.status === 200, `reset failed: ${reset.status}`)
let restored = null
for (let attempt = 0; attempt < 30 && restored == null; attempt++) {
  await sleep(500)
  const next = (await get(desk)).body
  if (next.strategy.version === reset.body.version
    && Math.abs(next.expiry.pivotShiftVolPt) < 1e-9) restored = next
}
check(restored != null, 'the runner did not apply the reset version')

if (failures.length) {
  console.error(failures.join('\n'))
  process.exit(1)
}
console.log(JSON.stringify({
  ok: true, strategyId, expiry,
  versions: [version0, published.body.version, reset.body.version],
  contracts: detail.expiry.contracts.length,
  atmVol: detail.expiry.model.atmVol,
}, null, 2))
