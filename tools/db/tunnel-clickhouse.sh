#!/usr/bin/env bash
set -euo pipefail
HOST="${QF_CLICKHOUSE_HOST:-101.43.54.190}"
LOCAL_PORT="${QF_CLICKHOUSE_LOCAL_PORT:-18123}"
echo "tunnel: http://127.0.0.1:${LOCAL_PORT} -> ${HOST}:127.0.0.1:8123"
exec ssh -N -L "${LOCAL_PORT}:127.0.0.1:8123" "${HOST}"
