#!/usr/bin/env bash
# Long-running simulated exchange. Default 1 hour.
# usage: run_sim_exchange_long.sh [extra args...]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p .tools/bin
c++ -std=c++17 -O2 -pthread -I ctp-adapter/src \
  ctp-adapter/src/sim_exchange_runner.cpp -o .tools/bin/qf-sim-long
exec .tools/bin/qf-sim-long --seconds 3600 --interval-ms 100 --order-interval 5 "$@"
