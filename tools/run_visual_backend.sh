#!/usr/bin/env bash
# Start a deterministic local test control plane for visual tests.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
source .tools/env.sh
DB="quantlink_fin_visual_shadow"
dropdb --if-exists "$DB" 2>/dev/null || true
createdb "$DB"
psql -d "$DB" -v ON_ERROR_STOP=1 -f tools/db/schema-shadow.sql >/dev/null
# schema-shadow.sql is the baseline only; V2 tables (books, strategy_*, ...) come
# from the migrations and must run in order on a fresh database.
for migration in tools/db/migrate-t046-strategy-center-v2-safe.sql \
                 tools/db/migrate-t050-trade-dlq.sql \
                 tools/db/migrate-t051-book-id-unify.sql; do
  psql -d "$DB" -v ON_ERROR_STOP=1 -f "$migration" >/dev/null
done
psql -d "$DB" -v ON_ERROR_STOP=1 -f tests/seed/shadow-seed.sql >/dev/null
./gradlew :backend:control-plane:bootJar --no-daemon >/tmp/qf_visual_build.log 2>&1
pkill -f 'control-plane-0.1.0-SNAPSHOT.jar' 2>/dev/null || true
QF_PG_URL="jdbc:postgresql://127.0.0.1:5432/$DB" \
QF_PG_USER="$(whoami)" QF_PG_PASSWORD="" \
QF_HTTP_PORT=8080 QF_MARKET_AUTO=false \
  nohup "$JAVA_HOME/bin/java" \
    --add-opens java.base/jdk.internal.misc=ALL-UNNAMED \
    --add-opens java.base/sun.nio.ch=ALL-UNNAMED \
    -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar \
    > /tmp/qf_visual_backend.log 2>&1 &
echo $! > /tmp/qf_visual_backend.pid
for i in $(seq 1 60); do
  if curl -sf http://127.0.0.1:8080/api/v1/health >/dev/null; then
    echo "visual backend ready: $DB"
    exit 0
  fi
  sleep 1
done
echo "visual backend failed" >&2
tail -40 /tmp/qf_visual_backend.log >&2
exit 1
