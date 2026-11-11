#!/bin/bash
# Restart CTP RuntimeAgents only on a trading day, using the control-plane
# trading calendar (same trading_days.txt as quantlink-trading).
set -u
STATUS="$(curl -sk -u test_admin:test --max-time 10 \
  http://127.0.0.1:18081/api/v1/calendar/status 2>/dev/null || true)"
if echo "$STATUS" | grep -q '"todayTradingDay":true'; then
  HOUR="$(date +%H)"
  # SimShengli is day-only (PRODUCTION_MODE=0, 仅日盘); restarting it at night
  # burns three failed CTP logins and leaves the ORS HALTED. SimNow supports
  # night, so the 20:45 timer only needs to restart SimNow.
  if [ "$HOUR" -ge 18 ] || [ "$HOUR" -lt 3 ]; then
    logger -t quantlink-fin-trading-start "night session: starting SimNow agent"
    systemctl restart quantlink-fin-runtime-agent-simnow
  else
    logger -t quantlink-fin-trading-start "day session: starting CTP agents"
    systemctl restart quantlink-fin-runtime-agent-simnow quantlink-fin-runtime-agent-shengli
  fi
else
  logger -t quantlink-fin-trading-start "non-trading day, skip CTP agent start"
fi
