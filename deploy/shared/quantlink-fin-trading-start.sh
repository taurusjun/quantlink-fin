#!/bin/bash
# Start CTP RuntimeAgents only on a trading day, using the control-plane
# trading calendar (same trading_days.txt as quantlink-trading).
#
# systemd is prohibited. Set QF_AGENT_START_CMD to a non-systemd launcher that
# accepts one argument: "simnow" or "guosheng". Example cron line:
#   QF_AGENT_START_CMD=${QF_OPT_ROOT}/bin/start-runtime-agent \
#     ${QF_OPT_ROOT}/deploy/quantlink-fin-trading-start.sh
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
STATUS="$(curl -sk -u test_admin:test --max-time 10 \
  ${CONTROL_PLANE_URL}/api/v1/calendar/status 2>/dev/null || true)"

start_agent() {
  local agent="$1"
  if [ -z "${QF_AGENT_START_CMD:-}" ]; then
    logger -t quantlink-fin-trading-start \
      "systemd disabled; QF_AGENT_START_CMD not set; skip $agent"
    return 1
  fi
  logger -t quantlink-fin-trading-start \
    "starting $agent via $QF_AGENT_START_CMD"
  "$QF_AGENT_START_CMD" "$agent"
}

if echo "$STATUS" | grep -q '"todayTradingDay":true'; then
  HOUR="$(date +%H)"
  # SimGuosheng is day-only (PRODUCTION_MODE=0, 仅日盘); restarting it at night
  # burns three failed CTP logins and leaves the ORS HALTED. SimNow supports
  # night, so the 20:45 run only needs to start SimNow.
  if [ "$HOUR" -ge 18 ] || [ "$HOUR" -lt 3 ]; then
    logger -t quantlink-fin-trading-start "night session: starting SimNow agent"
    start_agent simnow
  else
    logger -t quantlink-fin-trading-start "day session: starting CTP agents"
    start_agent simnow
    start_agent guosheng
  fi
else
  logger -t quantlink-fin-trading-start "non-trading day, skip CTP agent start"
fi
