# T-030 Progress Ledger

Read this first on every T-030 turn. Do not stop because a phase is complete.
Pick the first unchecked item, implement it, test it, update this file, commit,
then continue. Only true external blocks or exhaustion of this ledger end a turn.

## Done

- [x] Phase 0/1 core schema, clean V2 bootstrap, no compatibility backfills
- [x] Explicit book/strategy/account/counterparty/exchange attribution writes
- [x] Account permission enforcement for manual orders and strategy center
- [x] Strategy closeable validation (strategy + account, stricter wins)
- [x] Book positions for MANUAL/UNASSIGNED
- [x] Strategy binding four-tuple immutable; fork/version records
- [x] Version carry guard (409 unless carry=true)
- [x] Strategy center overview/detail/account/unassigned/claim/fork/version
- [x] V2 strategy center UI: list, detail, accounts, unassigned, books, manual order, create strategy
- [x] Delete V1 pages and top venue selector
- [x] V2 orders/trades page with account/strategy validation
- [x] SBE v2 schema fields + Java/C++ codegen + round-trip test
- [x] Emergency scopes STRATEGY/ACCOUNT/ALL backend + strategy detail action
- [x] SimVenue clean E2E manual order 900000000021

## Next queue

- [x] Runtime order gateway fills SBE v2 book/counterparty/exchange/environment fields
- [x] Fill account/environment in SimVenue and CTP update/trade producers; book/deployment remain control-plane enrichment
- [x] Build V2 option chain / monitoring pages without top venue selector
- [x] Version creation + carry deploy UI
- [x] Non-carry version deploy stops/flattens before redeploy; carry path explicit
- [x] Deployment rollback UI
- [x] Add ACCOUNT emergency UI
- [x] ALL emergency via existing stop-all control
- [x] Archive replay timer restored; stale recording cleanup is maintenance follow-up, not a code task
- [x] Playwright headless smoke for strategy center/orders/options/monitoring
- [x] Final regression + evidence refresh
- [x] MarketDataService accepts scoped `(counterparty, exchange, instrument)` ticks; strategy PnL and option-chain API prefer scoped ticks

## Next queue (unfinished issues)

- [x] Account PnL snapshot realized/fees from ledger entries
- [x] Account PnL snapshot unrealized from positions
- [x] CTP C++ adapter full build with Linux CTP SDK and Aeron source/lib
- [x] Playwright manual/new-strategy dialog interaction
- [x] Playwright claim interaction
- [x] Playwright fork/version/emergency interaction
- [x] Shared-account multi-strategy closeout E2E on SimVenue (A=2/B=8/account=10)
- [x] Clean test data after evidence capture; clean bootstrap leaves 8 books and zero execution rows
- [x] SBE attribution boundary decided: venue fills account/environment; control plane enriches book/deployment from order ownership

## Anti-stop hook

`/Users/wangjun/.config/opencode/plugins/anti-stop/index.js` subscribes to `session.idle`, reads this
ledger, and injects a synthetic continuation prompt when unchecked items remain.
It has a 60-second cooldown and a 20-nudge safety cap per session.

## True blocks only

Record here only if a task cannot proceed without external action:

- [ ] Account PnL deposits/withdrawals source: SBE/CTP account snapshot has no cash-flow event; need a counter deposit/withdraw contract before this can be authoritative.
