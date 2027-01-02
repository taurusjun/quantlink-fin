#!/bin/bash
# Import fee/margin snapshots produced by the already logged-in CTP adapter.
# The timer must never open a second CTP login: a second login kicks the Agent
# trader session. Day run: 15:05. Night run: 02:35 on the calendar day after
# the night session; the previous calendar day owns that night session.
set -u
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ "$(basename "$SCRIPT_DIR")" == "shared" ]]; then
  ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
else
  ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
fi
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
qf_env_init "$QF_DEPLOY_ENV"
CONTROL_PLANE_URL="${QF_CONTROL_PLANE_URL:-http://127.0.0.1:${QF_HTTP_PORT:-18081}}"

FEE_DIR="${QF_FEE_DIR:-${QF_DATA_ROOT}/fee}"
START_EPOCH="$(date +%s)"
FEE_IMPORT=${QF_OPT_ROOT}/tools/fee/import_fee_csv.py
MARGIN_IMPORT=${QF_OPT_ROOT}/tools/margin/import_margin_csv.py
LOG=${QF_LOG_ROOT}/fee_refresh.log

if [ "${HOUR:-$(date +%H)}" -lt 6 ]; then
  PREV="$(date -d yesterday +%F)"
  YM="$(date -d yesterday +%Y-%m)"
  MONTH_JSON="$(curl -sk -u test_admin:test --max-time 10 \
    "${CONTROL_PLANE_URL}/api/v1/calendar/month?year=${YM%-*}&month=${YM#*-}" 2>/dev/null || true)"
  NIGHT_TRADING="$(printf '%s' "$MONTH_JSON" | python3 -c '
import json,sys
try:
 d=json.load(sys.stdin)
 print("true" if any(x.get("date")==sys.argv[1] and x.get("trading") for x in d.get("days",[])) else "false")
except Exception:
 print("false")
' "$PREV" 2>/dev/null || echo false)"
  if [ "$NIGHT_TRADING" != "true" ]; then
    logger -t quantlink-fin-fee-refresh "non-trading night session ($PREV), skip"
    exit 0
  fi
else
  STATUS="$(curl -sk -u test_admin:test --max-time 10 \
    ${CONTROL_PLANE_URL}/api/v1/calendar/status 2>/dev/null || true)"
  if ! echo "$STATUS" | grep -q '"todayTradingDay":true'; then
    logger -t quantlink-fin-fee-refresh "non-trading day, skip"
    exit 0
  fi
fi

account_logged_in() {
  local account="$1"
  local topology
  topology="$(curl -sk -u test_admin:test --max-time 10 \
    ${CONTROL_PLANE_URL}/api/v1/execution/topology 2>/dev/null || true)"
  printf '%s' "$topology" | python3 -c '
import json,sys
try:
 d=json.load(sys.stdin)
 print("true" if any(o.get("account_id")==sys.argv[1] and o.get("login_status")=="LOGGED_IN"
                     for o in d.get("orsInstances",[])) else "false")
except Exception:
 print("false")
' "$account" 2>/dev/null || echo false
}

wait_fresh_file() {
  local file="$1"
  local i
  for i in $(seq 1 90); do
    if [ -s "$file" ]; then
      local mtime
      mtime="$(stat -c %Y "$file" 2>/dev/null || echo 0)"
      # SimNow and Guosheng write the two snapshots independently. A 3-minute
      # window prevents the second account from being rejected while still
      # refusing yesterday's stale files.
      if [ "$mtime" -ge "$((START_EPOCH - 180))" ]; then
        return 0
      fi
    fi
    sleep 2
  done
  return 1
}

refresh_account() {
  local name="$1"
  local account="$2"
  local fee_file="$FEE_DIR/$account-fees.csv"
  local margin_file="$FEE_DIR/$account-margins.csv"

  if [ "$(account_logged_in "$account")" != "true" ]; then
    logger -t quantlink-fin-fee-refresh "$name account has no logged-in CTP ORS; skip"
    printf '%s\n' "[fee-refresh] $name account has no logged-in CTP ORS; skip"
    return 0
  fi

  if ! wait_fresh_file "$fee_file"; then
    logger -t quantlink-fin-fee-refresh "$name fee snapshot missing/stale: $fee_file"
    printf '%s\n' "[fee-refresh] $name fee snapshot missing/stale: $fee_file"
    return 1
  fi
  python3 "$FEE_IMPORT" --file "$fee_file" --account "$account" >>"$LOG" 2>&1 || {
    logger -t quantlink-fin-fee-refresh "$name fee import failed"
    return 1
  }
  if ! wait_fresh_file "$margin_file"; then
    logger -t quantlink-fin-fee-refresh "$name margin snapshot missing/stale: $margin_file"
    printf '%s\n' "[fee-refresh] $name margin snapshot missing/stale: $margin_file"
    return 1
  fi
  if [ -x "$MARGIN_IMPORT" ]; then
    python3 "$MARGIN_IMPORT" --file "$margin_file" --account "$account" >>"$LOG" 2>&1 || {
      logger -t quantlink-fin-fee-refresh "$name margin import failed"
      return 1
    }
  fi
  logger -t quantlink-fin-fee-refresh "$name fee+margin imported for $account"
  printf '%s\n' "[fee-refresh] $name fee+margin imported for $account"
}

mkdir -p "$FEE_DIR"
failed=0
refresh_account simnow TEST-001 || failed=1
refresh_account guosheng TEST-GUOSHENG || failed=1
exit "$failed"
