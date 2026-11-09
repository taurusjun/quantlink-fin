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
- [ ] Fill SBE v2 fields in CTP/SimVenue update/trade producers and consume them
- [x] Build V2 option chain / monitoring pages without top venue selector
- [ ] Complete version update UI: create version, stop/flatten/carry, redeploy, rollback
- [ ] Add ACCOUNT/ALL emergency UI with explicit scope preview and confirmation
- [ ] Restore archive replay after clearing stale order recordings
- [ ] Playwright browser E2E for strategy center, manual order, claim, fork, emergency
- [ ] Final regression + evidence refresh

## True blocks only

Record here only if a task cannot proceed without external action:

- None.
