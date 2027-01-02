#!/usr/bin/env bash
# Seed the existing shadow database.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

DB="${QF_PG_DB:-quantlink_fin_${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}}"
HOST="${QF_PG_HOST:-127.0.0.1}"
PORT="${QF_PG_PORT:-5432}"
USER="${QF_PG_USER:-$(whoami)}"

case "$DB" in
  *_shadow) ;;
  *) echo "refuse: QF_PG_DB must end with _shadow"; exit 1 ;;
esac

psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -f tests/seed/shadow-seed.sql
echo "shadow DB seeded: $DB"
