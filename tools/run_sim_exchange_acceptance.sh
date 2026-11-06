#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p .tools/bin
c++ -std=c++17 -O2 -pthread -I ctp-adapter/src \
  ctp-adapter/test/sim_exchange_acceptance_test.cpp \
  -o .tools/bin/qf-sim-exchange-acceptance
./.tools/bin/qf-sim-exchange-acceptance
