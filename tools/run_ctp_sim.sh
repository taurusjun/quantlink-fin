#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p .tools/bin
c++ -std=c++17 -O2 -I ctp-adapter/src \
  ctp-adapter/src/main.cpp -o .tools/bin/qf-ctp-adapter
c++ -std=c++17 -O2 -I ctp-adapter/src \
  ctp-adapter/test/ctp_config_test.cpp -o .tools/bin/qf-ctp-config-test
./.tools/bin/qf-ctp-config-test
./.tools/bin/qf-ctp-adapter --config tests/fixtures/ors_server.sample.cfg --simulate --order \
  --instrument au2612 --instrument ag2612
