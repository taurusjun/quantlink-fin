#!/usr/bin/env bash
# Run an E2E command against a disposable PostgreSQL database.
#
# Usage:
#   tools/e2e/isolated-db.sh <command> [args...]
#
# The control-plane is started on QF_E2E_PORT (default 18082), schema/seed are
# loaded from tools/db, and the database is dropped on exit even on failure.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

if [[ $# -eq 0 ]]; then
  echo "usage: $0 <command> [args...]" >&2
  exit 2
fi

DB="quantlink_fin_e2e_$(date +%s)_$$"
PORT="${QF_E2E_PORT:-18082}"
JAR="backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar"
LOG="/tmp/qf-e2e-$DB.log"
PID=""

cleanup() {
  if [[ -n "$PID" ]] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  dropdb --if-exists "$DB" >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM

if [[ ! -f "$JAR" ]]; then
  echo "missing $JAR; run ./gradlew :backend:control-plane:bootJar" >&2
  exit 2
fi

dropdb --if-exists "$DB" >/dev/null 2>&1 || true
createdb "$DB"
psql -d "$DB" -v ON_ERROR_STOP=1 -f tools/db/schema-shadow.sql >/dev/null
bash tools/db/apply-v2-migrations.sh "$DB" >/dev/null
if [[ -f tests/seed/shadow-seed.sql ]]; then
  # The seed is optional and has legacy fixtures; a schema-only isolated DB is
  # still useful for tests that create their own strategies/orders.
  psql -d "$DB" -v ON_ERROR_STOP=1 -f tests/seed/shadow-seed.sql >/dev/null \
    || echo "warning: shadow seed failed; continuing with schema-only DB" >&2
fi

JAVA_BIN="java"
if [[ -n "${JAVA_HOME:-}" ]]; then JAVA_BIN="$JAVA_HOME/bin/java"; fi

QF_PG_URL="jdbc:postgresql://127.0.0.1:5432/$DB" \
QF_PG_USER="$(whoami)" QF_PG_PASSWORD="" \
QF_HTTP_PORT="$PORT" QF_MARKET_AUTO=false QF_AERON_ENABLED=false \
QF_RECON_GATE_ENABLED=false \
  "$JAVA_BIN" -jar "$JAR" >"$LOG" 2>&1 &
PID=$!

for _ in $(seq 1 60); do
  if curl -sf "http://127.0.0.1:$PORT/api/v1/health" >/dev/null; then
    break
  fi
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "control-plane exited; see $LOG" >&2
    exit 1
  fi
  sleep 1
done
if ! curl -sf "http://127.0.0.1:$PORT/api/v1/health" >/dev/null; then
  echo "control-plane not ready; see $LOG" >&2
  exit 1
fi

echo "isolated DB: $DB"
echo "control-plane: http://127.0.0.1:$PORT (pid=$PID)"
QF_BASE_URL="http://127.0.0.1:$PORT" "$@"
