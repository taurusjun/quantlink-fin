#!/usr/bin/env bash
# Install the vendored Linux CTP SDK under the runtime root.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/third_party/ctp/linux"
INSTALL_ROOT="${QF_INSTALL_ROOT:-/opt/quantlink-fin/shadow}"
DEST="$INSTALL_ROOT/third_party/ctp/linux"

if [ ! -f "$SRC/include/ThostFtdcTraderApi.h" ]; then
  echo "CTP SDK not found under $SRC" >&2
  exit 1
fi

install -d -m 0755 "$DEST/include" "$DEST/lib"
install -m 0644 "$SRC/include/"*.h "$DEST/include/"
install -m 0644 "$SRC/lib/error.dtd" "$SRC/lib/error.xml" "$DEST/lib/"
install -m 0755 "$SRC/lib/"*.so "$DEST/lib/"
echo "installed CTP SDK -> $DEST"
