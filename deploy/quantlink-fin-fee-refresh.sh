#!/bin/bash
# Weekday post-close fee refresh from CTP, then import into instrument_fees.
set -u
STATUS="$(curl -sk -u test_admin:test --max-time 10 \
  http://127.0.0.1:18081/api/v1/calendar/status 2>/dev/null || true)"
if ! echo "$STATUS" | grep -q '"todayTradingDay":true'; then
  logger -t quantlink-fin-fee-refresh "non-trading day, skip"
  exit 0
fi
BIN=/root/quantlink-trading/deploy_cpp/bin/fee_refresh
CONFIG=/etc/quantlink-fin/ctp/ors_server_simnow.cfg
OUT=/tmp/quantlink-fee.csv
if [ ! -x "$BIN" ]; then
  logger -t quantlink-fin-fee-refresh "fee_refresh binary missing: $BIN"
  exit 1
fi
"$BIN" --config "$CONFIG" --out "$OUT" --timeout 600 >>/var/log/quantlink-fin/fee_refresh.log 2>&1 || {
  logger -t quantlink-fin-fee-refresh "fee_refresh failed"
  exit 1
}
python3 /opt/quantlink-fin/tools/fee/import_fee_csv.py --file "$OUT" --account TEST-001 \
  >>/var/log/quantlink-fin/fee_refresh.log 2>&1
