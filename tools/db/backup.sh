#!/usr/bin/env bash
# Daily logical backup with retention. For PITR also enable PostgreSQL WAL
# archiving; see docs/architecture/21-backup-pitr.md.
set -euo pipefail
: "${PGHOST:=127.0.0.1}"
: "${PGPORT:=5432}"
: "${PGUSER:=quantlink}"
: "${PGDATABASE:=quantlink_fin_shadow}"
: "${BACKUP_DIR:=/var/backups/quantlink-fin/shadow}"
: "${RETENTION_DAYS:=14}"
mkdir -p "$BACKUP_DIR"
stamp="$(date +%Y%m%d-%H%M%S)"
out="$BACKUP_DIR/${PGDATABASE}-${stamp}.dump"
pg_dump -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -Fc -d "$PGDATABASE" -f "$out"
find "$BACKUP_DIR" -name '*.dump' -mtime "+${RETENTION_DAYS}" -delete
echo "$out"
