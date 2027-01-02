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
ROOT_PREFIX=""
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
      ROOT_PREFIX="${2%/}"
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
  if [[ -n "$ROOT_PREFIX" ]]; then
    die "prod deletion is not allowed in sandbox mode"
  fi
  [[ -t 0 ]] || die "prod deletion requires interactive confirmation"
  read -r -p "Type prod to delete prod resources: " confirm
  [[ "$confirm" == "prod" ]] || die "prod deletion cancelled"
fi

if [[ -n "$ROOT_PREFIX" ]]; then
  [[ "$ROOT_PREFIX" == /* && "$ROOT_PREFIX" != "/" ]] || die "root prefix must be an absolute non-root path"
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

# Validate every target path contains the exact environment segment.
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

if [[ "$ENV_NAME" != "shadow" && "$ENV_NAME" != "prod" ]]; then
  die "unexpected environment"
fi

if [[ -n "$ROOT_PREFIX" ]]; then
  for path in "${EXPECTED_DIRS[@]}"; do
    target="$ROOT_PREFIX$path"
    current="$ROOT_PREFIX"
    IFS='/' read -r -a parts <<< "${path#/}"
    for part in "${parts[@]}"; do
      current="$current/$part"
      if [[ -L "$current" ]]; then
        die "symlink guard rejected target component: $current"
      fi
    done
    if [[ -d "$target" ]]; then
      link="$(find "$target" -type l -print -quit)"
      if [[ -n "$link" ]]; then
        die "symlink guard rejected link inside target: $link"
      fi
    fi
  done
  for pattern in \
    "$ROOT_PREFIX/etc/systemd/system/${UNIT_PREFIX}*" \
    "$ROOT_PREFIX/etc/nginx/conf.d/quantlink-fin-$ENV_NAME*.conf"; do
    while IFS= read -r found; do
      [[ -n "$found" ]] || continue
      if [[ -L "$found" ]]; then
        die "symlink guard rejected target: $found"
      fi
    done < <(find "$(dirname "$pattern")" -maxdepth 1 -name "$(basename "$pattern")" -print 2>/dev/null || true)
  done
fi

print_plan() {
  echo "environment: $ENV_NAME"
  for path in "${EXPECTED_DIRS[@]}"; do
    echo "remove directory: ${ROOT_PREFIX}${path}"
  done
  echo "remove systemd units: ${ROOT_PREFIX}/etc/systemd/system/${UNIT_PREFIX}*"
  echo "remove cron: ${ROOT_PREFIX}/etc/cron.d/${CRON_NAME}"
  echo "remove nginx configs: ${ROOT_PREFIX}/etc/nginx/conf.d/quantlink-fin-$ENV_NAME*.conf"
  echo "PostgreSQL databases: $DB_NAME* (role $ROLE_NAME)"
  echo "ClickHouse database: $DB_NAME"
}

if [[ "$DRY_RUN" == "1" ]]; then
  echo "dry-run: no changes will be made"
  print_plan
  exit 0
fi

if [[ -n "$ROOT_PREFIX" ]]; then
  shopt -s nullglob
  for file in "$ROOT_PREFIX/etc/systemd/system/${UNIT_PREFIX}"*; do
    [[ -e "$file" ]] || continue
    rm -f -- "$file"
    echo "removed $file"
  done
  cron_file="$ROOT_PREFIX/etc/cron.d/$CRON_NAME"
  if [[ -e "$cron_file" ]]; then
    rm -f -- "$cron_file"
    echo "removed $cron_file"
  fi
  for file in "$ROOT_PREFIX/etc/nginx/conf.d/quantlink-fin-$ENV_NAME"*.conf; do
    [[ -e "$file" ]] || continue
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

# Real host cleanup: stop and disable env-owned units before deleting files.
if command -v systemctl >/dev/null 2>&1; then
  while IFS= read -r unit; do
    [[ -n "$unit" ]] || continue
    echo "stopping $unit"
    systemctl disable --now "$unit" 2>/dev/null || true
  done < <(systemctl list-unit-files --no-legend "${UNIT_PREFIX}*.service" "${UNIT_PREFIX}*.timer" 2>/dev/null | awk '{print $1}')
fi

if [[ -e "/etc/cron.d/$CRON_NAME" ]]; then
  rm -f -- "/etc/cron.d/$CRON_NAME"
  echo "removed /etc/cron.d/$CRON_NAME"
fi
shopt -s nullglob
for file in /etc/nginx/conf.d/quantlink-fin-"$ENV_NAME"*.conf; do
  rm -f -- "$file"
  echo "removed $file"
done

if [[ "$SKIP_DB" != "1" ]]; then
  if command -v sudo >/dev/null 2>&1 && sudo -n -u postgres true >/dev/null 2>&1; then
    mapfile -t pg_dbs < <(sudo -n -u postgres psql -tAc "SELECT datname FROM pg_database WHERE datname = '$DB_NAME' OR datname LIKE '${DB_NAME}_%' ORDER BY datname")
    for db in "${pg_dbs[@]}"; do
      [[ "$db" == "$DB_NAME" || "$db" == "${DB_NAME}_"* ]] || die "refusing unexpected database: $db"
      sudo -n -u postgres dropdb --if-exists "$db"
      echo "dropped PostgreSQL database $db"
    done
    sudo -n -u postgres psql -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS \"$ROLE_NAME\";" >/dev/null
  else
    mapfile -t pg_dbs < <(psql -tAc "SELECT datname FROM pg_database WHERE datname = '$DB_NAME' OR datname LIKE '${DB_NAME}_%' ORDER BY datname")
    for db in "${pg_dbs[@]}"; do
      [[ "$db" == "$DB_NAME" || "$db" == "${DB_NAME}_"* ]] || die "refusing unexpected database: $db"
      dropdb --if-exists "$db"
      echo "dropped PostgreSQL database $db"
    done
    psql -v ON_ERROR_STOP=1 -c "DROP ROLE IF EXISTS \"$ROLE_NAME\";" >/dev/null
  fi
  echo "dropped PostgreSQL databases matching $DB_NAME* and role $ROLE_NAME"
  if command -v clickhouse-client >/dev/null 2>&1; then
    clickhouse-client --query "DROP DATABASE IF EXISTS \`$DB_NAME\`"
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
