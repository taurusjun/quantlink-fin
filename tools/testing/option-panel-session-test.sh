#!/bin/bash
# Exercises deploy/option-panel-session.sh on Linux with a stand-in panel
# process (its command line carries the panel's main class, as pgrep sees it).
# Run by CI; needs pgrep (procps).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SESSION="$ROOT/deploy/option-panel-session.sh"
WORK="$(mktemp -d)"
trap 'pkill -f "^com.quantlink.fin.runner.panel.OptionPanelMain" || true; rm -rf "$WORK"' EXIT

cat > "$WORK/launcher.sh" <<'L'
#!/bin/bash
echo "started with $1"
exec -a com.quantlink.fin.runner.panel.OptionPanelMain sleep 300
L
chmod +x "$WORK/launcher.sh"
touch "$WORK/panel.env"

export QF_PANEL_ENV="$WORK/panel.env" QF_PANEL_LOG="$WORK/panel.log" \
  QF_PANEL_LAUNCHER="$WORK/launcher.sh" QF_PANEL_PAUSED="$WORK/paused" QF_PANEL_STOP_WAIT=5
running() { pgrep -f "^com.quantlink.fin.runner.panel.OptionPanelMain" >/dev/null; }
fail() { echo "FAIL: $*"; exit 1; }

# the session windows
for case in "1 0844 no" "1 0845 yes" "1 1509 yes" "1 1510 no" "1 2044 no" "1 2045 yes" "6 0239 yes" "6 0240 no" "1 0100 no" "7 2100 no"; do
  set -- $case
  [ "$(bash "$SESSION" --in-session "$1" "$2")" = "$3" ] || fail "window $1 $2 should be $3"
done

# outside a window with nothing running: nothing happens
QF_PANEL_NOW="7 1200" bash "$SESSION"
running && fail "started outside a window"

# inside a window: starts once, then leaves the running panel alone
QF_PANEL_NOW="3 1000" bash "$SESSION"; sleep 1
running || fail "not started inside a window"
QF_PANEL_NOW="3 1000" bash "$SESSION"; sleep 1
[ "$(pgrep -fc "^com.quantlink.fin.runner.panel.OptionPanelMain")" = 1 ] || fail "started twice"
grep -q "started with $WORK/panel.env" "$WORK/panel.log" || fail "launcher not given the env file"

# paused: an open window does not start, a closed one does not stop
touch "$WORK/paused"
QF_PANEL_NOW="3 1600" bash "$SESSION"
running || fail "stopped while paused"
rm "$WORK/paused"

# after the close: stopped with SIGTERM
out="$(QF_PANEL_NOW="3 1600" bash "$SESSION")"
running && fail "not stopped after the close"
echo "$out" | grep -q "centres saved" || fail "stop not reported: $out"

# missing env file inside a window: exit 2, nothing started
QF_PANEL_ENV="$WORK/none.env" QF_PANEL_NOW="3 1000" bash "$SESSION" && fail "missing env accepted" || [ $? -eq 2 ]
running && fail "started without an env file"
echo "option-panel-session: ok"
