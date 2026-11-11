#!/bin/bash
# Restart CTP RuntimeAgents only on a trading day, using the control-plane
# trading calendar (same trading_days.txt as quantlink-trading).
set -u
STATUS="$(curl -sk -u test_admin:test --max-time 10 \
  http://127.0.0.1:18081/api/v1/calendar/status 2>/dev/null || true)"
if echo "$STATUS" | grep -q '"todayTradingDay":true'; then
  logger -t quantlink-fin-trading-start "trading day detected, starting CTP agents"
  # quantlink-fin-runtime-agent (the old SimLocal agent) was deleted; only the
  # per-venue agents exist now.
  systemctl restart quantlink-fin-runtime-agent-simnow quantlink-fin-runtime-agent-shengli
else
  logger -t quantlink-fin-trading-start "non-trading day, skip CTP agent start"
fi
