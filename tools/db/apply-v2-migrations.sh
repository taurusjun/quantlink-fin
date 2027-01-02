#!/usr/bin/env bash
# Applies the V2 migrations that schema-shadow.sql does not contain.
# schema-shadow.sql is the baseline; these add books/strategy_*/DLQ/ledger.
#
# Usage: apply-v2-migrations.sh <dbname> [extra psql args, e.g. -h host -p port -U user]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DB="${1:?database name required}"
shift || true
for name in \
  t046-strategy-center-v2-safe \
  t050-trade-dlq \
  t051-book-id-unify \
  t053-position-ledger \
  t062-vol-desk \
  t063-option-panel \
  option-fill-iv \
  t064-option-panel-center t065-instrument-tick-required \
  t066-trade-id-per-day t067-strategy-leg-controls t068-option-centre-adjustments \
  t069-audit-hash-escapes t070-strategy-chain-pnl t071-broker-test t072-simnow7x24; do
  psql -q -v ON_ERROR_STOP=1 "$@" -d "$DB" \
    -f "$ROOT/tools/db/migrate-$name.sql" >/dev/null
done
