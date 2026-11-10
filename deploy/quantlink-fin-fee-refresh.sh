#!/bin/bash
# Post-close fee refresh from CTP, then import into instrument_fees.
# Day run: 15:05. Night run: 02:35 on the calendar day after the night session;
# the previous calendar day is the trading day that owns that night session.
set -u
HOUR="$(date +%H)"
if [ "$HOUR" -lt 6 ]; then
  PREV="$(date -d yesterday +%F)"
  YM="$(date -d yesterday +%Y-%m)"
  MONTH_JSON="$(curl -sk -u test_admin:test --max-time 10 \
    "http://127.0.0.1:18081/api/v1/calendar/month?year=${YM%-*}&month=${YM#*-}" 2>/dev/null || true)"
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
    http://127.0.0.1:18081/api/v1/calendar/status 2>/dev/null || true)"
  if ! echo "$STATUS" | grep -q '"todayTradingDay":true'; then
    logger -t quantlink-fin-fee-refresh "non-trading day, skip"
    exit 0
  fi
fi

# A second CTP login would kick the agent's live trader session. The agent
# owns account/position polling; never run a separate login while it is logged in.
ACTIVE_LOGINS="$(curl -sk -u test_admin:test --max-time 10 \
  http://127.0.0.1:18081/api/v1/execution/topology 2>/dev/null \
  | python3 -c 'import json,sys
try:
 d=json.load(sys.stdin)
 print(sum(1 for o in d.get("orsInstances",[]) if o.get("login_status")=="LOGGED_IN"))
except Exception:
 print(0)' 2>/dev/null || echo 0)"
if [ "${ACTIVE_LOGINS:-0}" -gt 0 ]; then
  logger -t quantlink-fin-fee-refresh "active CTP session logged in; skip separate login to avoid kick"
  exit 0
fi

BIN=/opt/quantlink-fin/bin/qf-fee-refresh
IMPORT=/opt/quantlink-fin/tools/fee/import_fee_csv.py
MARGIN_IMPORT=/opt/quantlink-fin/tools/margin/import_margin_csv.py
LOG=/var/log/quantlink-fin/fee_refresh.log
if [ ! -x "$BIN" ]; then
  logger -t quantlink-fin-fee-refresh "fee_refresh binary missing: $BIN"
  exit 1
fi
INSTRUMENT_ARGS="$(curl -sk -u test_admin:test --max-time 10 \
  http://127.0.0.1:18081/api/v1/instruments 2>/dev/null \
  | python3 -c 'import json,sys; print(" ".join("--instrument "+x["id"] for x in json.load(sys.stdin) if x.get("active")))' 2>/dev/null || true)"
if [ -z "$INSTRUMENT_ARGS" ]; then
  logger -t quantlink-fin-fee-refresh "no active instruments from control plane"
  exit 1
fi

failed=0
refresh_account() {
  local name="$1"
  local account="$2"
  local config="$3"
  local out="/tmp/quantlink-fee-${name}.csv"
  local margin_out="/tmp/quantlink-margin-${name}.csv"
  if [ ! -r "$config" ]; then
    logger -t quantlink-fin-fee-refresh "$name config missing: $config"
    return 1
  fi
  "$BIN" --config "$config" --out "$out" --margin-out "$margin_out" \
    --timeout 600 $INSTRUMENT_ARGS >>"$LOG" 2>&1 || {
    logger -t quantlink-fin-fee-refresh "$name fee_refresh failed"
    return 1
  }
  python3 "$IMPORT" --file "$out" --account "$account" >>"$LOG" 2>&1 || {
    logger -t quantlink-fin-fee-refresh "$name fee import failed"
    return 1
  }
  if [ -s "$margin_out" ] && [ -x "$MARGIN_IMPORT" ]; then
    python3 "$MARGIN_IMPORT" --file "$margin_out" --account "$account" >>"$LOG" 2>&1 || {
      logger -t quantlink-fin-fee-refresh "$name margin import failed"
      return 1
    }
  fi
  logger -t quantlink-fin-fee-refresh "$name fee+margin refresh imported for $account"
}

refresh_account simnow TEST-001 /etc/quantlink-fin/ctp/ors_server_simnow.cfg || failed=1
refresh_account shengli TEST-SHENGLI /etc/quantlink-fin/ctp/ors_server_shengli.cfg || failed=1

exit "$failed"
