#!/usr/bin/env bash
# Archive disk and write-lag monitor. Writes failures into system_alerts so
# they are visible next to the rest of the control-plane alarms.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
qf_env_init "$QF_DEPLOY_ENV"

ARCHIVE_DIR="${ARCHIVE_DIR:-$QF_DATA_ROOT/archive}"
DB="${DB:-${QF_PG_DB:-quantlink_fin_$QF_DEPLOY_ENV}}"
DB_USER="${DB_USER:-${QF_PG_USER:-quantlink_$QF_DEPLOY_ENV}}"
DB_HOST="${DB_HOST:-127.0.0.1}"
MAX_USED_PERCENT="${MAX_USED_PERCENT:-85}"
MAX_LAG_SECONDS="${MAX_LAG_SECONDS:-300}"
RUNBOOK="/runbooks/archive"
case "$ARCHIVE_DIR" in
  "$QF_DATA_ROOT"|"$QF_DATA_ROOT"/*) ;;
  *) echo "ARCHIVE_DIR must be under $QF_DATA_ROOT: $ARCHIVE_DIR" >&2; exit 2 ;;
esac
[[ "$DB" == "quantlink_fin_$QF_DEPLOY_ENV" ]] || { echo "DB must be quantlink_fin_$QF_DEPLOY_ENV: $DB" >&2; exit 2; }
[[ "$DB_USER" == "quantlink_$QF_DEPLOY_ENV" ]] || { echo "DB_USER must be quantlink_$QF_DEPLOY_ENV: $DB_USER" >&2; exit 2; }

used="$(df -P "$ARCHIVE_DIR" | awk 'NR==2 {gsub("%", "", $5); print $5}')"
latest="$(find "$ARCHIVE_DIR" -maxdepth 1 -name '*.rec' -printf '%T@\n' 2>/dev/null | sort -n | tail -1)"
now="$(date +%s)"
lag=0
if [ -n "$latest" ]; then
  lag=$((now - ${latest%.*}))
fi

alert() {
  local name="$1" severity="$2" message="$3" value="$4"
  PGPASSWORD="${PGPASSWORD:-${QF_PG_PASSWORD:-}}" psql -h "$DB_HOST" -U "$DB_USER" -d "$DB" -v ON_ERROR_STOP=1 -q <<SQL
INSERT INTO system_alerts (name, severity, status, message, value, runbook_url, first_seen, last_seen)
VALUES ('$name', '$severity', 'NEW', '$message', $value, '$RUNBOOK', now(), now())
ON CONFLICT (name) DO UPDATE SET
  severity = EXCLUDED.severity,
  status = CASE WHEN system_alerts.status = 'RESOLVED' THEN 'NEW' ELSE system_alerts.status END,
  message = EXCLUDED.message,
  value = EXCLUDED.value,
  last_seen = now();
SQL
}

resolve() {
  local name="$1"
  PGPASSWORD="${PGPASSWORD:-${QF_PG_PASSWORD:-}}" psql -h "$DB_HOST" -U "$DB_USER" -d "$DB" -q -c \
    "UPDATE system_alerts SET status='RESOLVED', last_seen=now() WHERE name='$name' AND status <> 'RESOLVED';"
}

if [ "$used" -ge "$MAX_USED_PERCENT" ]; then
  alert "ARCHIVE_DISK_HIGH" "P1" "archive disk used ${used}% (limit ${MAX_USED_PERCENT}%)" "$used"
else
  resolve "ARCHIVE_DISK_HIGH"
fi

if [ "$lag" -gt "$MAX_LAG_SECONDS" ]; then
  alert "ARCHIVE_NOT_WRITING" "P1" "no recording write for ${lag}s (limit ${MAX_LAG_SECONDS}s)" "$lag"
else
  resolve "ARCHIVE_NOT_WRITING"
fi
