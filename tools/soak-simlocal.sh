#!/usr/bin/env bash
# Non-trading-hours SimLocal soak/fault smoke.
# usage: soak-simlocal.sh [seconds] [intervalSeconds]
set -euo pipefail
DURATION="${1:-600}"
INTERVAL="${2:-10}"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="/var/log/quantlink-fin/shadow/soak-${STAMP}.log"
mkdir -p /var/log/quantlink-fin/shadow
FAIL=0
SAMPLES=0
echo "soak start duration=${DURATION}s interval=${INTERVAL}s log=${LOG}" | tee -a "$LOG"
END=$((SECONDS + DURATION))
while [ $SECONDS -lt $END ]; do
  SAMPLES=$((SAMPLES + 1))
  NOW="$(date -Is)"
  ACTIVE="$(systemctl is-active quantlink-fin-control quantlink-fin-runtime-agent quantlink-fin-sim-exchange quantlink-fin-sim-feed | tr '\n' ',' | sed 's/,$//')"
  RECON="$(curl -s -u test_admin:test http://127.0.0.1:18081/api/v1/reconciliation/consistency | python3 -c 'import sys,json;d=json.load(sys.stdin);print(str(d.get("passed")).lower()+":"+str(d.get("issueCount")))' 2>/dev/null || echo 'error:0')"
  ORDERS="$(PGPASSWORD=quantlink psql -h 127.0.0.1 -U quantlink -d quantlink_fin_shadow -Atc 'select count(*) from orders' 2>/dev/null || echo 0)"
  METRIC="$(grep '\[metrics\]' /var/log/quantlink-fin/shadow/agent/sim-local-pair.log | tail -1 | sed 's/.*tickToDecisionP99Ns=\([0-9]*\).*decisionToOrderP99Ns=\([0-9]*\).*backpressure=\([0-9]*\).*/tickP99=\1 orderP99=\2 bp=\3/' || true)"
  if [ "$ACTIVE" != "active,active,active,active" ] || [ "${RECON%%:*}" != "true" ]; then
    FAIL=$((FAIL + 1))
    echo "$NOW FAIL active=$ACTIVE recon=$RECON orders=$ORDERS $METRIC" | tee -a "$LOG"
  else
    echo "$NOW OK active=$ACTIVE recon=$RECON orders=$ORDERS $METRIC" | tee -a "$LOG"
  fi
  sleep "$INTERVAL"
done
echo "soak done samples=${SAMPLES} failures=${FAIL} log=${LOG}" | tee -a "$LOG"
exit $([ "$FAIL" -eq 0 ] && echo 0 || echo 1)
