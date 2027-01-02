#!/usr/bin/env bash
# Point latest.json back to a previously published version.
# usage: rollback.sh <version> [host]
set -euo pipefail
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
ROOT="/opt/quantlink-fin/$QF_DEPLOY_ENV/updates"
VERSION="${1:?version required, e.g. 0.1.0}"
HOST="${2:-root@101.43.54.190}"
ssh "$HOST" "test -f $ROOT/history/$VERSION.json || { echo 'missing history/$VERSION.json'; exit 1; }
  cp $ROOT/history/$VERSION.json $ROOT/latest.json
  chcon -t httpd_sys_content_t $ROOT/latest.json 2>/dev/null || true
  echo 'rolled back latest.json -> $VERSION'"
