#!/usr/bin/env bash
# Point latest.json back to a previously published version.
# usage: rollback.sh <version> [host]
set -euo pipefail
VERSION="${1:?version required, e.g. 0.1.0}"
HOST="${2:-root@101.43.54.190}"
ssh "$HOST" "test -f /opt/quantlink-fin/shadow/updates/history/$VERSION.json || { echo 'missing history/$VERSION.json'; exit 1; }
  cp /opt/quantlink-fin/shadow/updates/history/$VERSION.json /opt/quantlink-fin/shadow/updates/latest.json
  chcon -t httpd_sys_content_t /opt/quantlink-fin/shadow/updates/latest.json 2>/dev/null || true
  echo 'rolled back latest.json -> $VERSION'"
