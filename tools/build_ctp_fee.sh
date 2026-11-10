#!/usr/bin/env bash
# Build the self-contained CTP fee/margin query tool for quantlink-fin.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

CTP_HOME="${CTP_HOME:-/opt/finrobot/ors/third_party/ctp/linux}"
if [ ! -f "$CTP_HOME/include/ThostFtdcTraderApi.h" ]; then
  echo "CTP headers not found under $CTP_HOME" >&2
  exit 1
fi

mkdir -p .tools/bin
g++ -std=c++17 -O2 -pthread -DQF_WITH_CTP \
  -I ctp-adapter/src \
  -I "$CTP_HOME/include" \
  ctp-adapter/src/fee_refresh_main.cpp \
  -o .tools/bin/qf-fee-refresh \
  -L "$CTP_HOME/lib" -lthosttraderapi_se -lthostmduserapi_se \
  -Wl,-rpath,"$CTP_HOME/lib"
echo "built .tools/bin/qf-fee-refresh"
