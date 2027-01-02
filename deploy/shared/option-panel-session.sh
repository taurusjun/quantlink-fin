#!/bin/bash
# Runs the centre service and the option panel during the trading sessions
# only, without systemd.
#
# The market-data side of this host is started before each session and shut
# down after it; both processes follow the same hours. cron runs this every two
# minutes and it reconciles each of them:
#
#   inside a session window   start it if it is not running
#   outside every window      stop it gracefully if it is running
#
# The centre service (deploy/shared/run-centre-service.sh) computes the quote centre
# and publishes it; the panel (deploy/shared/run-option-panel.sh) shows it. The
# centre service is started first and stopped last. Both read the same env
# file. Set QF_CENTRE_LAUNCHER=none on a host that shows no panel centre at all.
#
# Session windows (Asia/Shanghai, Mon=1):
#   day    QF_PANEL_DAY_START  - QF_PANEL_DAY_STOP     Mon-Fri   default 08:45-15:10
#   night  QF_PANEL_NIGHT_START - 24:00                Mon-Fri   default 20:45
#          00:00 - QF_PANEL_NIGHT_STOP                 Tue-Sat   default 02:40
# The defaults are the hours of 190's market-data ORS (/etc/cron.d/quantlink-ors:
# start 08:45 / 20:45, stop 15:10 / 02:40), so both live exactly as long as
# the feed they read.
#
# A stop is SIGTERM: the centre service's shutdown hook saves every chain's
# quote centre and hands the backup to the control plane. Only a process still
# alive after QF_PANEL_STOP_WAIT seconds is killed, and that is logged.
#
# While <root>/var/panel-keepalive.paused exists this script does nothing
# (upgrades, debugging outside the session hours).
#
# Installed by deploy/cron/quantlink-fin.cron (/etc/cron.d/quantlink-fin), every
# two minutes as user quantlink; see docs/runbooks/deployment-config.md.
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

ENV_FILE="${QF_PANEL_ENV:-${QF_CONFIG_ROOT}/panel.env}"
LOG="${QF_PANEL_LOG:-${QF_LOG_ROOT}/option-panel.log}"
LAUNCHER="${QF_PANEL_LAUNCHER:-$SCRIPT_DIR/run-option-panel.sh}"
CENTRE_LOG="${QF_CENTRE_LOG:-${QF_LOG_ROOT}/centre-service.log}"
CENTRE_LAUNCHER="${QF_CENTRE_LAUNCHER:-$SCRIPT_DIR/run-centre-service.sh}"
PAUSED="${QF_PANEL_PAUSED:-$ROOT/var/panel-keepalive.paused}"
MAIN=com.quantlink.fin.runner.panel.OptionPanelMain
CENTRE_MAIN=com.quantlink.fin.runner.centre.CentreServiceMain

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

# QF_PANEL_NOW="<dow> <hhmm>" pins the clock (tests only)
if [ -n "${QF_PANEL_NOW:-}" ]; then
  read -r DOW HM <<< "$QF_PANEL_NOW"
else
  DOW="$(TZ=Asia/Shanghai date +%u)"
  HM="$(TZ=Asia/Shanghai date +%H%M)"
fi

# start_one <name> <main class> <launcher> <log>
start_one() {
  local name=$1 main=$2 launcher=$3 log=$4
  [ -n "$(pgrep -f "$main" | head -1)" ] && return 0
  mkdir -p "$(dirname "$log")"
  say "session open, $name not running: starting it"
  nohup bash "$launcher" "$ENV_FILE" >> "$log" 2>&1 &
}

# stop_one <name> <main class>; returns 1 when it had to be killed
stop_one() {
  local name=$1 main=$2 pid
  pid="$(pgrep -f "$main" | head -1)"
  [ -z "$pid" ] && return 0
  say "session closed: stopping $name pid $pid"
  kill -TERM "$pid" 2>/dev/null || return 0
  for _ in $(seq "$STOP_WAIT"); do
    kill -0 "$pid" 2>/dev/null || { say "$name stopped${3:+, $3}"; return 0; }
    sleep 1
  done
  say "$name pid $pid still alive after ${STOP_WAIT}s, killing it${4:+ ($4)}"
  kill -KILL "$pid" 2>/dev/null
  return 1
}

if in_session "$DOW" "$HM"; then
  if [ ! -r "$ENV_FILE" ]; then
    say "missing $ENV_FILE"
    exit 2
  fi
  if [ "$CENTRE_LAUNCHER" != none ]; then
    start_one "centre service" "$CENTRE_MAIN" "$CENTRE_LAUNCHER" "$CENTRE_LOG"
  fi
  start_one panel "$MAIN" "$LAUNCHER" "$LOG"
  exit 0
fi

status=0
stop_one panel "$MAIN" || status=1
stop_one "centre service" "$CENTRE_MAIN" "centres saved" \
  "centre since the last 5-minute save is lost" || status=1
exit $status
