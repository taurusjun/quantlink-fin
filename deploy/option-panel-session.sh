#!/bin/bash
# Runs the option panel during the trading sessions only, without systemd.
#
# The market-data side of this host is started before each session and shut
# down after it; the panel follows the same hours. cron runs this every two
# minutes and it reconciles:
#
#   inside a session window   start the panel if it is not running
#   outside every window      stop it gracefully if it is running
#
# Session windows (Asia/Shanghai, Mon=1):
#   day    QF_PANEL_DAY_START  - QF_PANEL_DAY_STOP     Mon-Fri   default 08:45-15:10
#   night  QF_PANEL_NIGHT_START - 24:00                Mon-Fri   default 20:45
#          00:00 - QF_PANEL_NIGHT_STOP                 Tue-Sat   default 02:40
# The defaults are the hours of 190's market-data ORS (/etc/cron.d/quantlink-ors:
# start 08:45 / 20:45, stop 15:10 / 02:40), so the panel lives exactly as long
# as the feed it reads.
#
# A stop is SIGTERM: the JVM shutdown hook saves every chain's quote centre and
# hands the backup to the control plane. Only a panel still alive after
# QF_PANEL_STOP_WAIT seconds is killed, and that is logged.
#
# While <root>/var/panel-keepalive.paused exists this script does nothing
# (upgrades, debugging outside the session hours).
#
# Install (see deploy/cron/README.md):
#   */2 * * * * /opt/quantlink-fin/deploy/option-panel-session.sh \
#       >> /var/log/quantlink-fin/option-panel-session.log 2>&1
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${QF_PANEL_ENV:-/etc/quantlink-fin/panel.env}"
LOG="${QF_PANEL_LOG:-/var/log/quantlink-fin/option-panel.log}"
LAUNCHER="${QF_PANEL_LAUNCHER:-$ROOT/deploy/run-option-panel.sh}"
PAUSED="${QF_PANEL_PAUSED:-$ROOT/var/panel-keepalive.paused}"
MAIN=com.quantlink.fin.runner.panel.OptionPanelMain

DAY_START="${QF_PANEL_DAY_START:-0845}"
DAY_STOP="${QF_PANEL_DAY_STOP:-1510}"
NIGHT_START="${QF_PANEL_NIGHT_START:-2045}"
NIGHT_STOP="${QF_PANEL_NIGHT_STOP:-0240}"
STOP_WAIT="${QF_PANEL_STOP_WAIT:-30}"

say() { echo "[panel-session] $(date '+%F %T') $*"; }

# in_session <dow 1-7> <hhmm>
in_session() {
  local dow=$1 hm=$((10#$2))
  if [ "$dow" -le 5 ] && [ "$hm" -ge $((10#$DAY_START)) ] && [ "$hm" -lt $((10#$DAY_STOP)) ]; then
    return 0
  fi
  if [ "$dow" -le 5 ] && [ "$hm" -ge $((10#$NIGHT_START)) ]; then
    return 0
  fi
  if [ "$dow" -ge 2 ] && [ "$dow" -le 6 ] && [ "$hm" -lt $((10#$NIGHT_STOP)) ]; then
    return 0
  fi
  return 1
}

# `option-panel-session.sh --in-session <dow> <hhmm>` answers for a given time.
if [ "${1:-}" = "--in-session" ]; then
  in_session "$2" "$3" && echo yes || echo no
  exit 0
fi

[ -e "$PAUSED" ] && exit 0

PID="$(pgrep -f "$MAIN" | head -1)"
# QF_PANEL_NOW="<dow> <hhmm>" pins the clock (tests only)
if [ -n "${QF_PANEL_NOW:-}" ]; then
  read -r DOW HM <<< "$QF_PANEL_NOW"
else
  DOW="$(TZ=Asia/Shanghai date +%u)"
  HM="$(TZ=Asia/Shanghai date +%H%M)"
fi

if in_session "$DOW" "$HM"; then
  [ -n "$PID" ] && exit 0
  if [ ! -r "$ENV_FILE" ]; then
    say "missing $ENV_FILE"
    exit 2
  fi
  mkdir -p "$(dirname "$LOG")"
  say "session open, panel not running: starting it"
  nohup bash "$LAUNCHER" "$ENV_FILE" >> "$LOG" 2>&1 &
  exit 0
fi

[ -z "$PID" ] && exit 0
say "session closed: stopping panel pid $PID"
kill -TERM "$PID" 2>/dev/null || exit 0
for _ in $(seq "$STOP_WAIT"); do
  kill -0 "$PID" 2>/dev/null || { say "panel stopped, centres saved"; exit 0; }
  sleep 1
done
say "panel pid $PID still alive after ${STOP_WAIT}s, killing it (centre since the last 5-minute save is lost)"
kill -KILL "$PID" 2>/dev/null
exit 1
