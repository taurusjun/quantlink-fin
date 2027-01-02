#!/bin/bash
# Exercises deploy/shared/option-panel-session.sh on Linux with stand-in processes
# (their command lines carry the real main classes, as pgrep sees them).
# Run by CI; needs pgrep (procps).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SESSION="$ROOT/deploy/shared/option-panel-session.sh"
WORK="$(mktemp -d)"
PANEL=com.quantlink.fin.runner.panel.OptionPanelMain
CENTRE=com.quantlink.fin.runner.centre.CentreServiceMain
trap 'pkill -f "^$PANEL" || true; pkill -f "^$CENTRE" || true; rm -rf "$WORK"' EXIT

for who in panel:$PANEL centre:$CENTRE; do
  cat > "$WORK/${who%%:*}.sh" <<L
#!/bin/bash
echo "${who%%:*} started with \$1 at \$(date +%s%N)"
exec -a ${who#*:} sleep 300
L
  chmod +x "$WORK/${who%%:*}.sh"
done
touch "$WORK/panel.env"

export QF_DEPLOY_ENV="${QF_DEPLOY_ENV:-shadow}"
export QF_PANEL_ENV="$WORK/panel.env" QF_PANEL_LOG="$WORK/panel.log" QF_CENTRE_LOG="$WORK/centre.log" \
  QF_PANEL_LAUNCHER="$WORK/panel.sh" QF_CENTRE_LAUNCHER="$WORK/centre.sh" \
  QF_PANEL_PAUSED="$WORK/paused" QF_PANEL_STOP_WAIT=5
running() { pgrep -f "^$1" >/dev/null; }
fail() { echo "FAIL: $*"; exit 1; }

# the session windows
for case in "1 0844 no" "1 0845 yes" "1 1509 yes" "1 1510 no" "1 2044 no" "1 2045 yes" "6 0239 yes" "6 0240 no" "1 0100 no" "7 2100 no"; do
  set -- $case
  [ "$(bash "$SESSION" --in-session "$1" "$2")" = "$3" ] || fail "window $1 $2 should be $3"
done

# outside a window with nothing running: nothing happens
QF_PANEL_NOW="7 1200" bash "$SESSION"
running $PANEL && fail "panel started outside a window"
running $CENTRE && fail "centre service started outside a window"

# inside a window: both start once, then are left alone
QF_PANEL_NOW="3 1000" bash "$SESSION"; sleep 1
running $PANEL || fail "panel not started inside a window"
running $CENTRE || fail "centre service not started inside a window"
QF_PANEL_NOW="3 1000" bash "$SESSION"; sleep 1
[ "$(pgrep -fc "^$PANEL")" = 1 ] || fail "panel started twice"
[ "$(pgrep -fc "^$CENTRE")" = 1 ] || fail "centre service started twice"
grep -q "panel started with $WORK/panel.env" "$WORK/panel.log" || fail "panel launcher not given the env file"
grep -q "centre started with $WORK/panel.env" "$WORK/centre.log" || fail "centre launcher not given the env file"

# a centre service that died is restarted on its own
pkill -f "^$CENTRE"; sleep 1
QF_PANEL_NOW="3 1002" bash "$SESSION"; sleep 1
running $CENTRE || fail "centre service not restarted"
[ "$(pgrep -fc "^$PANEL")" = 1 ] || fail "panel restarted with the centre service"

# paused: an open window does not start, a closed one does not stop
touch "$WORK/paused"
QF_PANEL_NOW="3 1600" bash "$SESSION"
running $PANEL || fail "panel stopped while paused"
rm "$WORK/paused"

# after the close: both stopped with SIGTERM, the centre service reports its save
out="$(QF_PANEL_NOW="3 1600" bash "$SESSION")"
running $PANEL && fail "panel not stopped after the close"
running $CENTRE && fail "centre service not stopped after the close"
echo "$out" | grep -q "centre service stopped, centres saved" || fail "centre stop not reported: $out"
echo "$out" | grep -q "panel stopped" || fail "panel stop not reported: $out"

# a host without a centre service
QF_CENTRE_LAUNCHER=none QF_PANEL_NOW="3 1000" bash "$SESSION"; sleep 1
running $PANEL || fail "panel not started without a centre service"
running $CENTRE && fail "centre service started although disabled"
QF_PANEL_NOW="3 1600" bash "$SESSION" >/dev/null

# missing env file inside a window: exit 2, nothing started
QF_PANEL_ENV="$WORK/none.env" QF_PANEL_NOW="3 1000" bash "$SESSION" && fail "missing env accepted" || [ $? -eq 2 ]
running $PANEL && fail "started without an env file"
echo "option-panel-session: ok"
