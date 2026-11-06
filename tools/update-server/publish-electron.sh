#!/usr/bin/env bash
# Package the macOS .app into a zip and publish it.
# usage: publish-electron.sh <version> [app-path]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
VERSION="${1:?version required, e.g. 0.1.1}"
APP="${2:-$ROOT/desktop/release/mac-arm64/quantlink-fin.app}"
if [ ! -d "$APP" ]; then
  echo "app not found: $APP" >&2
  echo "run: cd desktop && tsc -p electron/tsconfig.json && electron-builder --dir" >&2
  exit 1
fi
OUT="/tmp/quantlink-fin-${VERSION}-mac-arm64.zip"
ditto -c -k --sequesterRsrc --keepParent "$APP" "$OUT"
"$ROOT/tools/update-server/publish.sh" "$VERSION" "$OUT"
