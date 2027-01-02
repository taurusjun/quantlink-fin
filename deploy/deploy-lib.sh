#!/usr/bin/env bash
# Shared helpers for repo-based shadow/prod deploy scripts.
# shellcheck shell=bash

log() { printf '[deploy] %s\n' "$*" >&2; }
die() { printf '[deploy] ERROR: %s\n' "$*" >&2; exit 1; }
require_cmd() { command -v "$1" >/dev/null 2>&1 || die "required command not found: $1"; }
require_root() { [[ "${EUID:-$(id -u)}" -eq 0 ]] || die "must run as root"; }

load_env_file() {
  local file="$1"
  [[ -f "$file" ]] || return 0
  set -a
  # shellcheck disable=SC1090
  source "$file"
  set +a
}

gen_secret() {
  openssl rand -hex 24
}

render_template() {
  local src="$1" dst="$2"; shift 2
  [[ -f "$src" ]] || die "template not found: $src"
  log "render $src -> $dst"
  mkdir -p "$(dirname "$dst")"
  python3 - "$src" "$dst" "$@" <<'PY'
import sys
src, dst, *pairs = sys.argv[1:]
text = open(src, encoding="utf-8").read()
for pair in pairs:
    if "=" not in pair:
        raise SystemExit(f"bad replacement: {pair}")
    key, value = pair.split("=", 1)
    text = text.replace("__" + key + "__", value)
import re
match = re.search(r"__[A-Z0-9_]+__", text)
if match:
    raise SystemExit(f"unreplaced placeholder {match.group(0)} in {src}")
open(dst, "w", encoding="utf-8").write(text)
PY
}

ensure_quantlink_user() {
  if ! id quantlink >/dev/null 2>&1; then
    log "create system user quantlink"
    useradd --system --home-dir "$OPT_ROOT" --shell /sbin/nologin quantlink
  fi
}

ensure_nginx_user() {
  if id nginx >/dev/null 2>&1; then
    echo nginx
  elif id www-data >/dev/null 2>&1; then
    echo www-data
  else
    echo root
  fi
}

build_web_dist() {
  local repo_root="$1"
  local pnpm_cmd=()
  if command -v pnpm >/dev/null 2>&1; then
    pnpm_cmd=(pnpm)
  elif command -v corepack >/dev/null 2>&1; then
    pnpm_cmd=(corepack pnpm)
  else
    die "pnpm or corepack is required to build web/dist; or pass --web-dist <dir>"
  fi
  if [[ ! -d "$repo_root/node_modules" ]]; then
    log "install web dependencies"
    (cd "$repo_root" && "${pnpm_cmd[@]}" install --frozen-lockfile)
  fi
  log "build web"
  (cd "$repo_root" && "${pnpm_cmd[@]}" --filter @quantlink-fin/web build)
}

ensure_self_signed_cert() {
  local cert="$1" key="$2" cn="$3"
  if [[ -s "$cert" && -s "$key" ]]; then return 0; fi
  mkdir -p "$(dirname "$cert")" "$(dirname "$key")"
  log "generate self-signed TLS cert -> $cert"
  openssl req -x509 -newkey rsa:2048 -nodes -days 825 \
    -keyout "$key" -out "$cert" \
    -subj "/CN=$cn" >/dev/null 2>&1
  chmod 600 "$key"
}

pg_admin_psql() {
  if command -v sudo >/dev/null 2>&1 && sudo -n -u postgres psql -tAc "select 1" >/dev/null 2>&1; then
    sudo -n -u postgres psql "$@"
  elif [[ "$(id -un)" == "postgres" ]]; then
    psql "$@"
  else
    die "PostgreSQL admin access requires 'sudo -n -u postgres'"
  fi
}

pg_admin_cmd() {
  if command -v sudo >/dev/null 2>&1 && sudo -n -u postgres true >/dev/null 2>&1; then
    sudo -n -u postgres "$@"
  elif [[ "$(id -un)" == "postgres" ]]; then
    "$@"
  else
    die "PostgreSQL admin access requires 'sudo -n -u postgres'"
  fi
}

provision_postgres() {
  local env_name="$1" db_name="$2" db_role="$3" db_pass="$4" pg_host="$5" pg_port="$6" cfg_root="$7" repo_root="$8"
  local exists
  exists="$(pg_admin_psql -tAc "SELECT 1 FROM pg_roles WHERE rolname='${db_role}'" | tr -d '[:space:]')"
  if [[ "$exists" == "1" ]]; then
    pg_admin_psql -v ON_ERROR_STOP=1 -c "ALTER ROLE \"${db_role}\" WITH LOGIN PASSWORD '${db_pass}';" >/dev/null
  else
    pg_admin_psql -v ON_ERROR_STOP=1 -c "CREATE ROLE \"${db_role}\" LOGIN PASSWORD '${db_pass}';" >/dev/null
  fi
  exists="$(pg_admin_psql -tAc "SELECT 1 FROM pg_database WHERE datname='${db_name}'" | tr -d '[:space:]')"
  if [[ "$exists" != "1" ]]; then
    pg_admin_cmd createdb -O "$db_role" "$db_name"
  fi
  pg_admin_psql -d "$db_name" -v ON_ERROR_STOP=1 \
    -c "GRANT CONNECT, TEMP ON DATABASE \"${db_name}\" TO \"${db_role}\";" \
    -c "GRANT USAGE, CREATE ON SCHEMA public TO \"${db_role}\";" >/dev/null

  local has_users
  has_users="$(PGPASSWORD="$db_pass" psql -h "$pg_host" -p "$pg_port" -U "$db_role" -d "$db_name" -tAc "select to_regclass('public.users') is not null" 2>/dev/null | tr -d '[:space:]')"
  if [[ "$has_users" != "t" ]]; then
    log "initialize PostgreSQL schema for ${env_name}"
    PGPASSWORD="$db_pass" psql -h "$pg_host" -p "$pg_port" -U "$db_role" -d "$db_name" -v ON_ERROR_STOP=1 \
      -f "$repo_root/tools/db/schema-full.sql" >/dev/null
  fi

  local user_count
  user_count="$(PGPASSWORD="$db_pass" psql -h "$pg_host" -p "$pg_port" -U "$db_role" -d "$db_name" -tAc "select count(*) from users" | tr -d '[:space:]')"
  if [[ "$user_count" == "0" ]]; then
    local admin_pass hash
    admin_pass="${BOOTSTRAP_ADMIN_PASSWORD:-$(gen_secret)}"
    require_cmd htpasswd
    hash="$(htpasswd -bnBC 10 "" "$admin_pass" | tr -d ':\n')"
    printf "INSERT INTO users (username, password_hash, role, active) VALUES ('admin', '%s', 'admin', true) ON CONFLICT (username) DO NOTHING;\n" "$hash" \
      | PGPASSWORD="$db_pass" psql -h "$pg_host" -p "$pg_port" -U "$db_role" -d "$db_name" -v ON_ERROR_STOP=1 >/dev/null
    umask 077
    printf 'username=admin\npassword=%s\n' "$admin_pass" > "$cfg_root/bootstrap-admin.txt"
    chmod 600 "$cfg_root/bootstrap-admin.txt"
    chown root:root "$cfg_root/bootstrap-admin.txt"
    log "created initial admin account; password file: $cfg_root/bootstrap-admin.txt"
  fi
}

provision_clickhouse() {
  local env_name="$1" db_name="$2" db_user="$3" db_pass="$4" repo_root="$5"
  local admin_user="${QF_CH_ADMIN_USER:-default}"
  local admin_pass="${QF_CH_ADMIN_PASSWORD:-}"
  require_cmd clickhouse-client
  local base=(clickhouse-client --user "$admin_user")
  [[ -n "$admin_pass" ]] && base+=(--password "$admin_pass")
  "${base[@]}" --query "SELECT 1" >/dev/null 2>&1 || die "cannot connect to ClickHouse admin user '${admin_user}' (set QF_CH_ADMIN_USER/QF_CH_ADMIN_PASSWORD)"
  "${base[@]}" --multiquery <<SQL
CREATE DATABASE IF NOT EXISTS \`${db_name}\`;
CREATE USER IF NOT EXISTS ${db_user} IDENTIFIED WITH sha256_password BY '${db_pass}';
ALTER USER ${db_user} IDENTIFIED WITH sha256_password BY '${db_pass}';
GRANT ALL ON \`${db_name}\`.* TO ${db_user};
SQL
  QF_DEPLOY_ENV="$env_name" QF_CLICKHOUSE_DB="$db_name" QF_CLICKHOUSE_USER="$db_user" \
    QF_CLICKHOUSE_PASSWORD="$db_pass" QF_CLICKHOUSE_LOCAL=1 \
    bash "$repo_root/tools/db/init-clickhouse.sh" >/dev/null
}

reload_nginx() {
  require_cmd nginx
  nginx -t
  if command -v systemctl >/dev/null 2>&1 && systemctl is-active --quiet nginx 2>/dev/null; then
    systemctl reload nginx
  elif pgrep -x nginx >/dev/null 2>&1; then
    nginx -s reload
  else
    systemctl start nginx 2>/dev/null || nginx
  fi
}

wait_health() {
  local port="$1" env_name="$2"
  local body=""
  for _ in $(seq 1 40); do
    if body="$(curl -fsS "http://127.0.0.1:${port}/api/v1/health" 2>/dev/null)"; then
      if python3 - "$env_name" "$body" <<'PY'
import json, sys
env, body = sys.argv[1], sys.argv[2]
try:
    data = json.loads(body)
except Exception:
    raise SystemExit(1)
raise SystemExit(0 if data.get("status") == "UP" and data.get("deployEnv") == env else 1)
PY
      then
        return 0
      fi
    fi
    sleep 1
  done
  die "health check did not report UP with deployEnv=${env_name} on port ${port}"
}

verify_frontend() {
  local ui_http_port="$1" ui_https_port="$2"
  curl -fsS -o /dev/null "http://127.0.0.1:${ui_http_port}/" || die "frontend HTTP ${ui_http_port} unavailable"
  curl -kfsS -o /dev/null "https://127.0.0.1:${ui_https_port}/" || die "frontend HTTPS ${ui_https_port} unavailable"
}

open_firewall_ports() {
  if command -v firewall-cmd >/dev/null 2>&1 && firewall-cmd --state >/dev/null 2>&1; then
    local port
    for port in "$@"; do
      firewall-cmd --permanent --add-port="${port}/tcp" >/dev/null 2>&1 || true
    done
    firewall-cmd --reload >/dev/null 2>&1 || true
  fi
}
