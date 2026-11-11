#!/usr/bin/env bash
# Compiles and runs the CTP price-sentinel unit test. No CTP SDK required.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/qf-ctp-price-test"
g++ -std=c++17 -Wall -Wextra -I "$ROOT/ctp-adapter/src" \
  "$ROOT/ctp-adapter/tests/price_sanitize_test.cpp" -o "$OUT"
"$OUT"
