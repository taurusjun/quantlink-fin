#!/usr/bin/env bash
# Run an E2E command against a disposable PostgreSQL database in test namespace.
#
# Usage:
#   tools/e2e/isolated-db.sh <command> [args...]
#
# The control-plane is started on QF_E2E_PORT (default 18082), with a temp
# QF_CONFIG_ROOT/QF_DATA_ROOT/QF_LOG_ROOT/QF_OPT_ROOT/QF_BACKUP_ROOT and a
# quantlink_fin_test_* PostgreSQL/ClickHouse database. Everything is dropped on exit.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

if [[ $# -eq 0 ]]; then
  echo "usage: $0 <command> [args...]" >&2
  exit 2
fi

RUN_ID="$(date +%s)_$$"
DB="quantlink_fin_test_$RUN_ID"
PORT="${QF_E2E_PORT:-18082}"
JAR="backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar"
TEST_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/qf-e2e-$RUN_ID-XXXXXX")"
LOG="$TEST_ROOT/log/e2e-control.log"
PID=""
PG_ADMIN=()
DB_ROLE="$(whoami)"
DB_PASS=""
if [[ "$(id -u)" == "0" ]] && command -v sudo >/dev/null 2>&1 && sudo -n -u postgres true >/dev/null 2>&1; then
  PG_ADMIN=(sudo -n -u postgres)
  DB_ROLE="qf_test_${RUN_ID//_/}"
  DB_PASS="qf_test_pw_${RUN_ID}"
fi

mkdir -p "$TEST_ROOT/etc" "$TEST_ROOT/lib" "$TEST_ROOT/log" "$TEST_ROOT/opt" "$TEST_ROOT/backup"
export QF_DEPLOY_ENV=test
export QF_CONFIG_ROOT="$TEST_ROOT/etc"
export QF_DATA_ROOT="$TEST_ROOT/lib"
export QF_LOG_ROOT="$TEST_ROOT/log"
export QF_OPT_ROOT="$TEST_ROOT/opt"
export QF_BACKUP_ROOT="$TEST_ROOT/backup"
export LOG_DIR="$TEST_ROOT/log"

cleanup() {
  if [[ -n "$PID" ]] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  if [[ ${#PG_ADMIN[@]} -gt 0 ]]; then
    "${PG_ADMIN[@]}" dropdb --if-exists "$DB" >/dev/null 2>&1 || true
    "${PG_ADMIN[@]}" psql -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS \"$DB_ROLE\";" >/dev/null 2>&1 || true
  else
    dropdb --if-exists "$DB" >/dev/null 2>&1 || true
  fi
  rm -rf "$TEST_ROOT"
}
trap cleanup EXIT INT TERM

if [[ ! -f "$JAR" ]]; then
  echo "missing $JAR; run ./gradlew :backend:control-plane:bootJar" >&2
  exit 2
fi

if [[ ${#PG_ADMIN[@]} -gt 0 ]]; then
  "${PG_ADMIN[@]}" psql -v ON_ERROR_STOP=1 \
    -c "CREATE ROLE \"$DB_ROLE\" LOGIN PASSWORD '$DB_PASS';" >/dev/null
  "${PG_ADMIN[@]}" createdb -O "$DB_ROLE" "$DB"
else
  dropdb --if-exists "$DB" >/dev/null 2>&1 || true
  createdb "$DB"
fi
export PGHOST=127.0.0.1 PGPORT=5432 PGUSER="$DB_ROLE" PGPASSWORD="$DB_PASS"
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
QF_PG_USER="$DB_ROLE" QF_PG_PASSWORD="$DB_PASS" \
QF_CLICKHOUSE_DB="quantlink_fin_test_$RUN_ID" \
QF_CLICKHOUSE_USER="${QF_CLICKHOUSE_USER:-default}" \
QF_TELEMETRY_ENABLED=false \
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
    cat "$LOG" >&2 || true
    exit 1
  fi
  sleep 1
done
if ! curl -sf "http://127.0.0.1:$PORT/api/v1/health" >/dev/null; then
  echo "control-plane not ready; see $LOG" >&2
  cat "$LOG" >&2 || true
  exit 1
fi

echo "isolated DB: $DB"
echo "control-plane: http://127.0.0.1:$PORT (pid=$PID)"
QF_BASE_URL="http://127.0.0.1:$PORT" "$@"
