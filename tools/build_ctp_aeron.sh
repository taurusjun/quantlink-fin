#!/usr/bin/env bash
# Build the CTP adapter with the Aeron/SBE bridge on Linux.
#
# Required:
#   CTP_HOME  CTP SDK root (headers + lib)
#
# Optional (defaults to the repo-local build from tools/build_aeron_cpp.sh):
#   AERON_SRC     Aeron source tree
#   AERON_RUNTIME root containing lib/libaeron.so
#
# Example:
#   bash tools/build_aeron_cpp.sh
#   CTP_HOME=/opt/finrobot/ors/third_party/ctp/linux bash tools/build_ctp_aeron.sh
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

CTP_HOME="${CTP_HOME:-/opt/finrobot/ors/third_party/ctp/linux}"
AERON_SRC="${AERON_SRC:-$ROOT/.tools/aeron-src}"
AERON_RUNTIME="${AERON_RUNTIME:-$AERON_SRC/build}"

if [ ! -f "$CTP_HOME/include/ThostFtdcTraderApi.h" ]; then
  echo "CTP headers not found under $CTP_HOME" >&2
  exit 1
fi
if [ ! -d "$AERON_SRC/aeron-client/src/main/cpp_wrapper" ]; then
  echo "Aeron headers not found under $AERON_SRC" >&2
  exit 1
fi
if [ ! -f "$AERON_RUNTIME/lib/libaeron.so" ]; then
  echo "libaeron.so not found under $AERON_RUNTIME" >&2
  echo "run: bash tools/build_aeron_cpp.sh or set AERON_RUNTIME" >&2
  exit 1
fi

mkdir -p .tools/bin
g++ -std=c++17 -O2 -pthread -DQF_WITH_CTP \
  -I ctp-adapter/src \
  -I ctp-adapter/include/generated \
  -I "$AERON_SRC/aeron-client/src/main/cpp_wrapper" \
  -I "$AERON_SRC/aeron-client/src/main/c" \
  -I "$CTP_HOME/include" \
  ctp-adapter/src/main.cpp \
  -o .tools/bin/qf-ctp-aeron \
  -L "$AERON_RUNTIME/lib" -laeron \
  -L "$CTP_HOME/lib" -lthosttraderapi_se -lthostmduserapi_se \
  -Wl,-rpath,"$AERON_RUNTIME/lib" \
  -Wl,-rpath,"$CTP_HOME/lib"
echo "built .tools/bin/qf-ctp-aeron"
