#!/usr/bin/env bash
# Daily logical backup with retention. For PITR also enable PostgreSQL WAL
# archiving; see docs/architecture/21-backup-pitr.md.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
qf_env_init "$QF_DEPLOY_ENV"
: "${PGHOST:=127.0.0.1}"
: "${PGPORT:=5432}"
: "${PGUSER:=${QF_PG_USER:-}}"
: "${PGDATABASE:=${QF_PG_DB:-quantlink_fin_$QF_DEPLOY_ENV}}"
: "${BACKUP_DIR:=$QF_BACKUP_ROOT}"
: "${RETENTION_DAYS:=14}"
if [[ -z "$PGUSER" ]]; then
  echo "PGUSER (or QF_PG_USER) is required" >&2
  exit 2
fi
BACKUP_DIR="${BACKUP_DIR%/}"
case "$BACKUP_DIR" in
  "$QF_BACKUP_ROOT"|"$QF_BACKUP_ROOT"/*) ;;
  *) echo "BACKUP_DIR must be under $QF_BACKUP_ROOT: $BACKUP_DIR" >&2; exit 2 ;;
esac
case "$BACKUP_DIR" in *"/../"*|*"/..") echo "BACKUP_DIR must not contain ..: $BACKUP_DIR" >&2; exit 2 ;; esac
case "$QF_DEPLOY_ENV" in
  shadow|prod)
    [[ "$PGUSER" == "quantlink_$QF_DEPLOY_ENV" ]] || {
      echo "PGUSER must be quantlink_$QF_DEPLOY_ENV" >&2; exit 2; }
    [[ "$PGDATABASE" == "quantlink_fin_$QF_DEPLOY_ENV" ]] || {
      echo "PGDATABASE must be quantlink_fin_$QF_DEPLOY_ENV" >&2; exit 2; }
    ;;
  test)
    [[ "$PGDATABASE" == quantlink_fin_test_* ]] || {
      echo "test PGDATABASE must start with quantlink_fin_test_" >&2; exit 2; }
    ;;
esac
mkdir -p "$BACKUP_DIR"
stamp="$(date +%Y%m%d-%H%M%S)"
out="$BACKUP_DIR/${PGDATABASE}-${stamp}.dump"
pg_dump -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -Fc -d "$PGDATABASE" -f "$out"
find "$BACKUP_DIR" -name '*.dump' -mtime "+${RETENTION_DAYS}" -delete
echo "$out"
