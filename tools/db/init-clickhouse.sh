#!/usr/bin/env bash
# Initialize ClickHouse tables in the deployment-isolated database.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
qf_env_init "$QF_DEPLOY_ENV"
: "${QF_CLICKHOUSE_DB:?QF_CLICKHOUSE_DB is required}"
: "${QF_CLICKHOUSE_USER:?QF_CLICKHOUSE_USER is required}"
case "$QF_DEPLOY_ENV" in
  shadow|prod)
    [[ "$QF_CLICKHOUSE_DB" == "quantlink_fin_$QF_DEPLOY_ENV" ]] || {
      echo "QF_CLICKHOUSE_DB must be quantlink_fin_$QF_DEPLOY_ENV" >&2; exit 2; }
    ;;
  test)
    [[ "$QF_CLICKHOUSE_DB" == quantlink_fin_test_* ]] || {
      echo "test QF_CLICKHOUSE_DB must start with quantlink_fin_test_" >&2; exit 2; }
    ;;
esac
case "$QF_DEPLOY_ENV" in
  shadow|prod)
    [[ "$QF_CLICKHOUSE_USER" == "quantlink_$QF_DEPLOY_ENV" ]] || {
      echo "QF_CLICKHOUSE_USER must be quantlink_$QF_DEPLOY_ENV" >&2; exit 2; }
    ;;
esac
HOST="${QF_CLICKHOUSE_HOST:-127.0.0.1}"
PORT="${QF_CLICKHOUSE_PORT:-8123}"
USER="$QF_CLICKHOUSE_USER"
PASSWORD="${QF_CLICKHOUSE_PASSWORD:-}"
SQL="$(sed "s/__QF_CH_DB__/$QF_CLICKHOUSE_DB/g" "$ROOT/tools/db/clickhouse-init.sql")"
if [ -n "${QF_CLICKHOUSE_LOCAL:-}" ]; then
  printf '%s\n' "$SQL" | clickhouse-client --user "$USER" --password "$PASSWORD" --multiquery
else
  printf '%s\n' "$SQL" | ssh -o BatchMode=yes "${HOST}" \
    "clickhouse-client --user '${USER}' --password '${PASSWORD}' --multiquery"
fi
