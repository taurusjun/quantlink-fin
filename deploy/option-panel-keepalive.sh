#!/bin/bash
# Keep the option panel alive without systemd.
#
# The panel is a long-running runtime process, not a batch job: a restart throws
# away the session's warm start, and once the centre curve lands an interrupted
# run cannot accumulate a trustworthy centre. systemd is prohibited in this
# deployment, so cron starts this every couple of minutes and it only acts when
# the process is missing.
#
# Install (see deploy/cron/README.md):
#   */2 * * * * /opt/quantlink-fin/deploy/option-panel-keepalive.sh \
#       >> /var/log/quantlink-fin/option-panel-keepalive.log 2>&1
#
# QF_PANEL_ENV points at the env file run-option-panel.sh reads; the defaults
# match the 190 layout.
set -u

ENV_FILE="${QF_PANEL_ENV:-/etc/quantlink-fin/panel.env}"
LOG="${QF_PANEL_LOG:-/var/log/quantlink-fin/option-panel.log}"
LAUNCHER="${QF_PANEL_LAUNCHER:-/opt/quantlink-fin/deploy/run-option-panel.sh}"

if [ ! -r "$ENV_FILE" ]; then
  echo "[keepalive] missing $ENV_FILE"
  exit 2
fi
if pgrep -f com.quantlink.fin.runner.panel.OptionPanelMain >/dev/null 2>&1; then
  exit 0
fi

mkdir -p "$(dirname "$LOG")"
echo "[keepalive] $(date '+%F %T') panel not running, starting it"
# A freshly started panel must not inherit a stale Aeron directory lock or a
# half-written env; the launcher sources the env file itself.
nohup "$LAUNCHER" "$ENV_FILE" >> "$LOG" 2>&1 &
