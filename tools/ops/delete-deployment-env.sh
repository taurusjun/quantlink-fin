#!/usr/bin/env bash
# Delete one deployment environment's isolated resources.
#
# Default target is shadow; prod is refused unless --force-prod and an
# interactive confirmation are given. --root-prefix runs a sandbox filesystem
# deletion for tests and never touches services or databases.
set -euo pipefail

usage() {
  echo "usage: $0 --env shadow|prod [--dry-run] [--root-prefix <sandbox>] [--skip-db] [--force-prod]" >&2
  exit 2
}

die() {
  echo "delete-deployment-env: $*" >&2
  exit 1
}

ENV_NAME=""
DRY_RUN=0
ROOT_PREFIX_SET=0
ROOT_PREFIX_RAW=""
SKIP_DB=0
FORCE_PROD=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env)
      [[ $# -ge 2 ]] || usage
      ENV_NAME="$2"
      shift 2
      ;;
    --dry-run) DRY_RUN=1; shift ;;
    --root-prefix)
      [[ $# -ge 2 ]] || usage
      ROOT_PREFIX_SET=1
      ROOT_PREFIX_RAW="$2"
      shift 2
      ;;
    --skip-db) SKIP_DB=1; shift ;;
    --force-prod) FORCE_PROD=1; shift ;;
    *) usage ;;
  esac
done

case "$ENV_NAME" in
  shadow|prod) ;;
  *) usage ;;
esac

if [[ "$ENV_NAME" == "prod" ]]; then
  [[ "$FORCE_PROD" == "1" ]] || die "refusing to delete prod without --force-prod"
  if [[ "$ROOT_PREFIX_SET" == "1" ]]; then
    die "prod deletion is not allowed in sandbox mode"
  fi
  [[ -t 0 ]] || die "prod deletion requires interactive confirmation"
  read -r -p "Type prod to delete prod resources: " confirm
  [[ "$confirm" == "prod" ]] || die "prod deletion cancelled"
fi

ROOT_PREFIX=""
if [[ "$ROOT_PREFIX_SET" == "1" ]]; then
  [[ -n "$ROOT_PREFIX_RAW" && "$ROOT_PREFIX_RAW" != "/" ]] || die "root prefix must be a non-root absolute path"
  [[ "$ROOT_PREFIX_RAW" == /* ]] || die "root prefix must be absolute: $ROOT_PREFIX_RAW"
  ROOT_PREFIX="${ROOT_PREFIX_RAW%/}"
  [[ -n "$ROOT_PREFIX" ]] || die "root prefix must be a non-root absolute path"
  [[ -d "$ROOT_PREFIX" ]] || die "root prefix does not exist: $ROOT_PREFIX"
fi

DB_NAME="quantlink_fin_$ENV_NAME"
ROLE_NAME="quantlink_$ENV_NAME"
UNIT_PREFIX="quantlink-fin-$ENV_NAME-"
CRON_NAME="quantlink-fin-$ENV_NAME"
EXPECTED_DIRS=(
  "/etc/quantlink-fin/$ENV_NAME"
  "/var/lib/quantlink-fin/$ENV_NAME"
  "/var/log/quantlink-fin/$ENV_NAME"
  "/opt/quantlink-fin/$ENV_NAME"
  "/var/backups/quantlink-fin/$ENV_NAME"
)

for path in "${EXPECTED_DIRS[@]}"; do
  case "$path" in
    "/etc/quantlink-fin/$ENV_NAME"|"/var/lib/quantlink-fin/$ENV_NAME"|"/var/log/quantlink-fin/$ENV_NAME"|"/opt/quantlink-fin/$ENV_NAME"|"/var/backups/quantlink-fin/$ENV_NAME") ;;
    *) die "refusing unexpected target path: $path" ;;
  esac
done
case "$DB_NAME" in
  "quantlink_fin_$ENV_NAME") ;;
  *) die "refusing unexpected database name: $DB_NAME" ;;
esac

check_symlink_chain() {
  local abs_path="$1"
  local relative="${abs_path#/}"
  local current="$ROOT_PREFIX"
  local part
  IFS='/' read -r -a parts <<< "$relative"
  for part in "${parts[@]}"; do
    [[ -n "$part" ]] || continue
    current="$current/$part"
    if [[ -L "$current" ]]; then
      die "symlink guard rejected target component: $current"
    fi
  done
}

if [[ "$ROOT_PREFIX_SET" == "1" ]]; then
  for path in "${EXPECTED_DIRS[@]}"; do
    check_symlink_chain "$path"
    target="$ROOT_PREFIX$path"
    if [[ -d "$target" ]]; then
      link="$(find "$target" -type l -print -quit)"
      [[ -z "$link" ]] || die "symlink guard rejected link inside target: $link"
    fi
  done
  for special in /etc/systemd/system /etc/cron.d /etc/nginx/conf.d; do
    if [[ -e "$ROOT_PREFIX$special" ]]; then
      check_symlink_chain "$special"
    fi
  done
  for pattern in \
    "$ROOT_PREFIX/etc/systemd/system/${UNIT_PREFIX}*" \
    "$ROOT_PREFIX/etc/nginx/conf.d/quantlink-fin-$ENV_NAME-*.conf"; do
    while IFS= read -r found; do
      [[ -n "$found" ]] || continue
      if [[ -L "$found" ]]; then
        die "symlink guard rejected target: $found"
      fi
    done < <(find "$(dirname "$pattern")" -maxdepth 1 -name "$(basename "$pattern")" -print 2>/dev/null || true)
  done
fi

PG_ADMIN=()
PG_DBS=()
if [[ "$ROOT_PREFIX_SET" != "1" && "$SKIP_DB" != "1" ]]; then
  if command -v sudo >/dev/null 2>&1 && sudo -n -u postgres true >/dev/null 2>&1; then
    PG_ADMIN=(sudo -n -u postgres)
  fi
  db_query="SELECT datname FROM pg_database WHERE datname = '$DB_NAME' OR left(datname, length('$DB_NAME') + 1) = '${DB_NAME}_' ORDER BY datname"
  if [[ ${#PG_ADMIN[@]} -gt 0 ]]; then
    mapfile -t PG_DBS < <("${PG_ADMIN[@]}" psql -tAc "$db_query")
  else
    mapfile -t PG_DBS < <(psql -tAc "$db_query")
  fi
  for db in "${PG_DBS[@]}"; do
    [[ -n "$db" ]] || continue
    [[ "$db" == "$DB_NAME" || "$db" == "${DB_NAME}_"* ]] || die "refusing unexpected database: $db"
  done
fi

print_plan() {
  echo "environment: $ENV_NAME"
  for path in "${EXPECTED_DIRS[@]}"; do
    echo "remove directory: ${ROOT_PREFIX}${path}"
  done
  echo "remove systemd units: ${ROOT_PREFIX}/etc/systemd/system/${UNIT_PREFIX}*"
  echo "remove cron: ${ROOT_PREFIX}/etc/cron.d/${CRON_NAME}"
  echo "remove nginx configs: ${ROOT_PREFIX}/etc/nginx/conf.d/quantlink-fin-$ENV_NAME-*.conf"
  echo "PostgreSQL databases: $DB_NAME* (role $ROLE_NAME)"
  echo "ClickHouse database: $DB_NAME"
}

if [[ "$DRY_RUN" == "1" ]]; then
  echo "dry-run: no changes will be made"
  print_plan
  exit 0
fi

if [[ "$ROOT_PREFIX_SET" == "1" ]]; then
  shopt -s nullglob
  for file in "$ROOT_PREFIX/etc/systemd/system/${UNIT_PREFIX}"*; do
    [[ -e "$file" ]] || continue
    [[ -L "$file" ]] && die "symlink guard rejected target: $file"
    if [[ -d "$file" ]]; then rm -rf -- "$file"; else rm -f -- "$file"; fi
    echo "removed $file"
  done
  cron_file="$ROOT_PREFIX/etc/cron.d/$CRON_NAME"
  if [[ -e "$cron_file" ]]; then
    [[ -L "$cron_file" ]] && die "symlink guard rejected target: $cron_file"
    rm -f -- "$cron_file"
    echo "removed $cron_file"
  fi
  for file in "$ROOT_PREFIX/etc/nginx/conf.d/quantlink-fin-$ENV_NAME-"*.conf; do
    [[ -e "$file" ]] || continue
    [[ -L "$file" ]] && die "symlink guard rejected target: $file"
    rm -f -- "$file"
    echo "removed $file"
  done
  for path in "${EXPECTED_DIRS[@]}"; do
    target="$ROOT_PREFIX$path"
    if [[ -e "$target" ]]; then
      rm -rf -- "$target"
      echo "removed $target"
    fi
  done
  echo "sandbox cleanup complete for $ENV_NAME"
  exit 0
fi

if command -v systemctl >/dev/null 2>&1; then
  while IFS= read -r unit; do
    [[ -n "$unit" ]] || continue
    echo "stopping $unit"
    systemctl stop "$unit" || die "failed to stop $unit; aborting before file deletion"
    systemctl disable "$unit" >/dev/null 2>&1 || true
  done < <(systemctl list-unit-files --no-legend "${UNIT_PREFIX}*.service" "${UNIT_PREFIX}*.timer" 2>/dev/null | awk '{print $1}')
fi

shopt -s nullglob
for file in /etc/systemd/system/${UNIT_PREFIX}*; do
  rm -rf -- "$file"
  echo "removed $file"
done
for file in /usr/local/bin/quantlink-fin-"$ENV_NAME"-*; do
  rm -f -- "$file"
  echo "removed $file"
done
if command -v systemctl >/dev/null 2>&1; then
  systemctl daemon-reload || true
fi

if [[ -e "/etc/cron.d/$CRON_NAME" ]]; then
  rm -f -- "/etc/cron.d/$CRON_NAME"
  echo "removed /etc/cron.d/$CRON_NAME"
fi
for file in /etc/nginx/conf.d/quantlink-fin-"$ENV_NAME"-*.conf; do
  rm -f -- "$file"
  echo "removed $file"
done

if [[ "$SKIP_DB" != "1" ]]; then
  for db in "${PG_DBS[@]}"; do
    [[ -n "$db" ]] || continue
    [[ "$db" == "$DB_NAME" || "$db" == "${DB_NAME}_"* ]] || die "refusing unexpected database: $db"
    if [[ ${#PG_ADMIN[@]} -gt 0 ]]; then
      "${PG_ADMIN[@]}" dropdb --if-exists "$db"
      echo "dropped PostgreSQL database $db"
    else
      dropdb --if-exists "$db"
      echo "dropped PostgreSQL database $db"
    fi
  done
  if [[ ${#PG_ADMIN[@]} -gt 0 ]]; then
    "${PG_ADMIN[@]}" psql -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS \"$ROLE_NAME\";" >/dev/null
  else
    psql -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS \"$ROLE_NAME\";" >/dev/null
  fi
  echo "dropped PostgreSQL role $ROLE_NAME"
  if command -v clickhouse-client >/dev/null 2>&1; then
    if [[ -r "/etc/clickhouse-client/config.xml" ]]; then :; fi
    clickhouse-client ${QF_CLICKHOUSE_USER:+--user "$QF_CLICKHOUSE_USER"} \
      ${QF_CLICKHOUSE_PASSWORD:+--password "$QF_CLICKHOUSE_PASSWORD"} \
      --query "DROP DATABASE IF EXISTS \`$DB_NAME\`"
    echo "dropped ClickHouse database $DB_NAME"
  else
    echo "warning: clickhouse-client not found; drop ClickHouse database $DB_NAME manually" >&2
  fi
fi

for path in "${EXPECTED_DIRS[@]}"; do
  if [[ -e "$path" ]]; then
    rm -rf -- "$path"
    echo "removed $path"
  fi
done
echo "cleanup complete for $ENV_NAME"
