#!/usr/bin/env bash
# Read-only CTP live smoke test. Run on Linux with CTP SDK and trading session.
# Set QF_CTP_ORDER=1 to send one 1-lot order (only after manual confirmation).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
CTP_HOME="${CTP_HOME:-/opt/finrobot/ors/third_party/ctp/linux}"
CONFIG="${QF_CTP_CONFIG:-$HOME/.quantlink-fin/ors_server.cfg}"
if [ ! -f "$CONFIG" ]; then
  echo "CTP config not found: $CONFIG" >&2
  exit 1
fi
CTP_HOME="$CTP_HOME" bash tools/build_ctp_live.sh
ARGS=(--config "$CONFIG" --instrument au2612 --instrument ag2612)
if [ "${QF_CTP_ORDER:-0}" = "1" ]; then
  ARGS+=(--order)
  echo "[smoke] WARNING: QF_CTP_ORDER=1, will send 1 lot"
else
  echo "[smoke] read-only mode; set QF_CTP_ORDER=1 to send 1 lot"
fi
timeout 90 .tools/bin/qf-ctp-live "${ARGS[@]}"
