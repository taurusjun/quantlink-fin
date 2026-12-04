#!/usr/bin/env bash
# Build the CTP live adapter.
# Compatibility wrapper: main.cpp always includes the Aeron bridge, so the
# actual build is tools/build_ctp_aeron.sh; this script keeps the qf-ctp-live
# output name used by tools/ctp_live_smoke.sh.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

bash tools/build_ctp_aeron.sh
cp .tools/bin/qf-ctp-aeron .tools/bin/qf-ctp-live
echo "built .tools/bin/qf-ctp-live"
