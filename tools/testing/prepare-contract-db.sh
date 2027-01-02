#!/usr/bin/env bash
# Creates (or recreates) the scratch database used by integration/contract tests.
#
# It applies the baseline schema plus the V2 migrations the strategy center and
# ledger read paths depend on, so tests exercise the real production schema
# instead of a hand-written subset.
#
# Usage:
#   tools/testing/prepare-contract-db.sh [dbname] [extra psql args]
# Example:
#   PGPASSWORD=quantlink tools/testing/prepare-contract-db.sh quantlink_fin_test_config \
#       -h 127.0.0.1 -p 5432 -U quantlink
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DB="${1:-qf_it_config_shadow}"
shift || true

case "$DB" in
  quantlink_fin_test_*) ;;
  *)
    echo "refusing to reset non-test database: $DB (name must start with quantlink_fin_test_)" >&2
    exit 2
    ;;
esac

psql -q -v ON_ERROR_STOP=1 "$@" -d postgres \
  -c "DROP DATABASE IF EXISTS \"$DB\"" \
  -c "CREATE DATABASE \"$DB\""

psql -q -v ON_ERROR_STOP=1 "$@" -d "$DB" -f "$ROOT/tools/db/schema-shadow.sql" >/dev/null
for name in \
  t046-strategy-center-v2-safe \
  t050-trade-dlq \
  t051-book-id-unify \
  t053-position-ledger \
  t054-fee-offset-model \
  t055-version-config-snapshot \
  t057-alert-reason-code \
  t062-vol-desk \
  t063-option-panel \
  t064-option-panel-center \
  t065-instrument-tick-required \
  t066-trade-id-per-day \
  t067-strategy-leg-controls t068-option-centre-adjustments; do
  psql -q -v ON_ERROR_STOP=1 "$@" -d "$DB" \
    -f "$ROOT/tools/db/migrate-$name.sql" >/dev/null
done
# the indicator catalog (doc 27): strategy_indicator_binding and friends
psql -q -v ON_ERROR_STOP=1 "$@" -d "$DB" -f "$ROOT/tools/db/schema-indicator-v2.sql" >/dev/null

echo "contract database ready: $DB"
