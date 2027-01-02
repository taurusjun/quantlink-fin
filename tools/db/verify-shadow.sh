#!/usr/bin/env bash
set -euo pipefail

DB="${QF_PG_DB:-quantlink_fin_${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}}"
HOST="${QF_PG_HOST:-127.0.0.1}"
PORT="${QF_PG_PORT:-5432}"
USER="${QF_PG_USER:-$(whoami)}"

case "$DB" in
  *_shadow) ;;
  *) echo "refuse: QF_PG_DB must end with _shadow"; exit 1 ;;
esac

psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "$USER" -d "$DB" -c "
SELECT 'users' AS table_name, count(*) FROM users
UNION ALL SELECT 'accounts', count(*) FROM accounts
UNION ALL SELECT 'instruments', count(*) FROM instruments
UNION ALL SELECT 'strategies', count(*) FROM strategies
UNION ALL SELECT 'orders', count(*) FROM orders
UNION ALL SELECT 'positions', count(*) FROM positions
UNION ALL SELECT 'audit_log', count(*) FROM audit_log
ORDER BY table_name;
"
