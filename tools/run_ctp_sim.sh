#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
AERON_SRC="${AERON_SRC:-$ROOT/.tools/aeron-src}"
AERON_INCLUDE="$AERON_SRC/aeron-client/src/main/cpp_wrapper"
if [ ! -f "$AERON_INCLUDE/Aeron.h" ]; then
  echo "Aeron headers not found under $AERON_SRC" >&2
  echo "run: bash tools/build_aeron_cpp.sh" >&2
  exit 1
fi
mkdir -p .tools/bin
c++ -std=c++17 -O2 -pthread -I ctp-adapter/src \
  -I ctp-adapter/include/generated \
  -I "$AERON_INCLUDE" \
  -I "$AERON_SRC/aeron-client/src/main/c" \
  ctp-adapter/src/main.cpp -o .tools/bin/qf-ctp-adapter
c++ -std=c++17 -O2 -I ctp-adapter/src \
  ctp-adapter/test/ctp_config_test.cpp -o .tools/bin/qf-ctp-config-test
./.tools/bin/qf-ctp-config-test
./.tools/bin/qf-ctp-adapter --config tests/fixtures/ors_server.sample.cfg --simulate --order \
  --instrument au2612 --instrument ag2612
