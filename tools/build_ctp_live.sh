#!/usr/bin/env bash
# Build the CTP adapter with the Linux CTP SDK.
# Usage: CTP_HOME=/opt/finrobot/ors/third_party/ctp/linux bash tools/build_ctp_live.sh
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
  ctp-adapter/src/main.cpp \
  -o .tools/bin/qf-ctp-live \
  -L "$CTP_HOME/lib" -lthosttraderapi_se -lthostmduserapi_se \
  -Wl,-rpath,"$CTP_HOME/lib"
echo "built .tools/bin/qf-ctp-live"
