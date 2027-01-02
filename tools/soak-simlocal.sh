#!/usr/bin/env bash
# Non-trading-hours SimLocal soak/fault smoke.
# usage: soak-simlocal.sh [seconds] [intervalSeconds]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
qf_env_init "$QF_DEPLOY_ENV"
DURATION="${1:-600}"
INTERVAL="${2:-10}"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$QF_LOG_ROOT/soak-${STAMP}.log"
mkdir -p "$QF_LOG_ROOT"
FAIL=0
SAMPLES=0
echo "soak start duration=${DURATION}s interval=${INTERVAL}s log=${LOG}" | tee -a "$LOG"
END=$((SECONDS + DURATION))
while [ $SECONDS -lt $END ]; do
  SAMPLES=$((SAMPLES + 1))
  NOW="$(date -Is)"
  ACTIVE="$(systemctl is-active "quantlink-fin-$QF_DEPLOY_ENV-control" "quantlink-fin-$QF_DEPLOY_ENV-runtime-agent-simnow7x24" "quantlink-fin-$QF_DEPLOY_ENV-runtime-agent-guosheng" "quantlink-fin-$QF_DEPLOY_ENV-aeron-driver" | tr '\n' ',' | sed 's/,$//')"
  RECON="$(curl -s -u test_admin:test ${QF_CONTROL_PLANE_URL:-http://127.0.0.1:${QF_HTTP_PORT:-18081}}/api/v1/reconciliation/consistency | python3 -c 'import sys,json;d=json.load(sys.stdin);print(str(d.get("passed")).lower()+":"+str(d.get("issueCount")))' 2>/dev/null || echo 'error:0')"
  ORDERS="$(PGPASSWORD="${QF_PG_PASSWORD:-}" psql -h 127.0.0.1 -U "${QF_PG_USER:-quantlink_$QF_DEPLOY_ENV}" -d "quantlink_fin_$QF_DEPLOY_ENV" -Atc 'select count(*) from orders' 2>/dev/null || echo 0)"
  METRIC="$(grep '\[metrics\]' $QF_LOG_ROOT/agent/sim-local-pair.log | tail -1 | sed 's/.*tickToDecisionP99Ns=\([0-9]*\).*decisionToOrderP99Ns=\([0-9]*\).*backpressure=\([0-9]*\).*/tickP99=\1 orderP99=\2 bp=\3/' || true)"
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
