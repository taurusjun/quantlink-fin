#!/usr/bin/env bash
# Reset the shadow database. Refuses any database name that does not end in _shadow.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

DB="${QF_PG_DB:-quantlink_fin_${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}}"
HOST="${QF_PG_HOST:-127.0.0.1}"
PORT="${QF_PG_PORT:-5432}"
USER="${QF_PG_USER:-$(whoami)}"

case "$DB" in
  *_shadow) ;;
  *)
    echo "refuse: QF_PG_DB must end with _shadow (got: $DB)"
    exit 1
    ;;
esac

dropdb --if-exists -h "$HOST" -p "$PORT" -U "$USER" "$DB"
createdb -h "$HOST" -p "$PORT" -U "$USER" "$DB"
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tools/db/schema-shadow.sql
# Seed accounts/venues before t046: it creates MANUAL books from accounts and
# backfills orders.book_id. Running t046 before the seed leaves NULL book ids.
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tests/seed/shadow-seed.sql
bash tools/db/apply-v2-migrations.sh "$DB" -h "$HOST" -p "$PORT" -U "$USER"
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tools/db/schema-indicator-v2.sql
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tools/db/indicator-history-partitions.sql
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tools/db/migrate-t060-venue-identity.sql
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tools/db/seed-t028-ors.sql

echo "shadow DB reset: $DB"
