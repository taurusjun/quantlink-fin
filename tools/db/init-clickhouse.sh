#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HOST="${QF_CLICKHOUSE_HOST:-101.43.54.190}"
USER="${QF_CLICKHOUSE_USER:-default}"
PASSWORD="${QF_CLICKHOUSE_PASSWORD:-}"
if [ -n "${QF_CLICKHOUSE_LOCAL:-}" ]; then
  clickhouse-client --multiquery < "$ROOT/tools/db/clickhouse-init.sql"
else
  ssh -o BatchMode=yes "${HOST}" "clickhouse-client --user '${USER}' --password '${PASSWORD}' --multiquery" < "$ROOT/tools/db/clickhouse-init.sql"
fi
