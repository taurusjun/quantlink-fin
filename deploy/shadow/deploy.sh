#!/usr/bin/env bash
# Deploy the shadow environment from this repository checkout.
# Run from anywhere; repo root is resolved from this script.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=deploy/deploy-lib.sh
source "$REPO_ROOT/deploy/deploy-lib.sh"

ENV_NAME=shadow
CONFIG_ROOT=/etc/quantlink-fin/shadow
DATA_ROOT=/var/lib/quantlink-fin/shadow
LOG_ROOT=/var/log/quantlink-fin/shadow
OPT_ROOT=/opt/quantlink-fin/shadow
BACKUP_ROOT=/var/backups/quantlink-fin/shadow
HTTP_PORT=18081
UI_HTTP_PORT=18443
UI_HTTPS_PORT=8443
PG_HOST=127.0.0.1
PG_PORT=5432
DB_NAME=quantlink_fin_shadow
DB_ROLE=quantlink_shadow
CH_DB=quantlink_fin_shadow
CH_USER=quantlink_shadow

DRY_RUN=0
SKIP_BUILD=0
SKIP_DB=0
WITH_CRON=0
WEB_DIST=""
ARTIFACTS_DIR=""
ENV_FILE=""
SECRETS_DIR=""
HOST=""
REPO_DIR=""
CALLER_PWD="$PWD"

usage() {
  cat <<'EOF'
Usage: deploy/shadow/deploy.sh [options]
  --dry-run              print plan only; no filesystem/service changes
  --skip-build           use existing build artifacts/web dist
  --web-dist <dir>       prebuilt web dist (otherwise build with pnpm)
  --artifacts-dir <dir>  prebuilt dir with control-plane.jar, optional web/, runtime-agent/, runtime-runner/
  --env-file <file>      host input file (KEY=VALUE; loaded after env files)
  --secrets-dir <dir>    optional CTP secret store (ctp.key/ctp.enc)
  --skip-db              skip PostgreSQL/ClickHouse provisioning
  --with-cron            install deploy/shadow/cron/quantlink-fin-shadow.cron
  --host <ssh-target>    run this same script in a remote repo checkout via ssh
  --repo-dir <dir>       remote repo checkout path (required with --host)
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --skip-db) SKIP_DB=1; shift ;;
    --with-cron) WITH_CRON=1; shift ;;
    --web-dist) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; WEB_DIST="$2"; shift 2 ;;
    --artifacts-dir) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ARTIFACTS_DIR="$2"; shift 2 ;;
    --env-file) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; ENV_FILE="$2"; shift 2 ;;
    --secrets-dir) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; SECRETS_DIR="$2"; shift 2 ;;
    --host) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; HOST="$2"; shift 2 ;;
    --repo-dir) [[ $# -ge 2 ]] || { usage >&2; exit 2; }; REPO_DIR="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown argument: $1" >&2; usage >&2; exit 2 ;;
  esac
done

if [[ -n "$HOST" ]]; then
  [[ -n "$REPO_DIR" ]] || die "--repo-dir is required with --host"
  remote_args=()
  [[ "$DRY_RUN" == "1" ]] && remote_args+=(--dry-run)
  [[ "$SKIP_BUILD" == "1" ]] && remote_args+=(--skip-build)
  [[ "$SKIP_DB" == "1" ]] && remote_args+=(--skip-db)
  [[ "$WITH_CRON" == "1" ]] && remote_args+=(--with-cron)
  [[ -n "$WEB_DIST" ]] && remote_args+=(--web-dist "$WEB_DIST")
  [[ -n "$ARTIFACTS_DIR" ]] && remote_args+=(--artifacts-dir "$ARTIFACTS_DIR")
  [[ -n "$ENV_FILE" ]] && remote_args+=(--env-file "$ENV_FILE")
  [[ -n "$SECRETS_DIR" ]] && remote_args+=(--secrets-dir "$SECRETS_DIR")
  if [[ ${#remote_args[@]} -gt 0 ]]; then printf -v remote_q '%q ' "${remote_args[@]}"; else remote_q=''; fi
  printf -v repo_q '%q' "$REPO_DIR"
  exec ssh "$HOST" "cd $repo_q && bash deploy/shadow/deploy.sh $remote_q"
fi
if [[ -n "$WEB_DIST" && "$WEB_DIST" != /* ]]; then
  WEB_DIST="$CALLER_PWD/$WEB_DIST"
fi
if [[ -n "$ARTIFACTS_DIR" ]]; then
  if [[ "$ARTIFACTS_DIR" != /* ]]; then ARTIFACTS_DIR="$CALLER_PWD/$ARTIFACTS_DIR"; fi
  [[ -d "$ARTIFACTS_DIR" ]] || die "artifacts dir not found: $ARTIFACTS_DIR"
  SKIP_BUILD=1
fi

CONTROL_ENV_EXISTS=0
if [[ -f "$CONFIG_ROOT/control.env" ]]; then
  CONTROL_ENV_EXISTS=1
  load_env_file "$CONFIG_ROOT/control.env"
fi
[[ -f "$CONFIG_ROOT/deploy.inputs" ]] && load_env_file "$CONFIG_ROOT/deploy.inputs"
[[ -n "$ENV_FILE" ]] && load_env_file "$ENV_FILE"
if [[ -n "${QF_DEPLOY_ENV:-}" && "$QF_DEPLOY_ENV" != "$ENV_NAME" ]]; then
  die "QF_DEPLOY_ENV=${QF_DEPLOY_ENV} does not match ${ENV_NAME}"
fi
QF_DEPLOY_ENV="$ENV_NAME"
HTTP_PORT="${QF_HTTP_PORT:-$HTTP_PORT}"
UI_HTTP_PORT="${QF_UI_HTTP_PORT:-$UI_HTTP_PORT}"
UI_HTTPS_PORT="${QF_UI_HTTPS_PORT:-$UI_HTTPS_PORT}"
PG_HOST="${QF_PG_HOST:-$PG_HOST}"
PG_PORT="${QF_PG_PORT:-$PG_PORT}"

if [[ "$DRY_RUN" == "1" ]]; then
  cat <<EOF
dry-run: shadow deploy (no changes)
repo: $REPO_ROOT
config root: $CONFIG_ROOT
data root: $DATA_ROOT
log root: $LOG_ROOT
install root: $OPT_ROOT
backup root: $BACKUP_ROOT
control-plane port: $HTTP_PORT
frontend HTTP/HTTPS ports: $UI_HTTP_PORT / $UI_HTTPS_PORT
PostgreSQL: $DB_NAME ($DB_ROLE@$PG_HOST:$PG_PORT)
ClickHouse: $CH_DB ($CH_USER)
systemd: quantlink-fin-shadow-{aeron-driver,control,panel,runtime-agent-simnow7x24,runtime-agent-guosheng,runtime-agent-simnow}.service
nginx: quantlink-fin-shadow-{panel-local,update,update-api}.conf
web dist: ${WEB_DIST:-$REPO_ROOT/web/dist (built if --skip-build not set)}
build: $( [[ "$SKIP_BUILD" == 1 ]] && echo skipped || echo enabled )
database provisioning: $( [[ "$SKIP_DB" == 1 ]] && echo skipped || ( [[ "$CONTROL_ENV_EXISTS" == 1 ]] && echo existing-config-preserved || echo initialize ) )
EOF
  exit 0
fi

require_root

if [[ -n "$SECRETS_DIR" && -d "$SECRETS_DIR" ]]; then
  [[ -f "$SECRETS_DIR/ctp.key" && -f "$SECRETS_DIR/ctp.enc" ]] || die "secrets dir must contain ctp.key and ctp.enc"
fi

if [[ "$SKIP_BUILD" != "1" ]]; then
  require_cmd java
  [[ -x "$REPO_ROOT/gradlew" ]] || die "gradlew not found in repo"
  log "build shadow Java artifacts"
  (cd "$REPO_ROOT" && ./gradlew :backend:control-plane:bootJar :backend:runtime-agent:installDist :backend:runtime-runner:installDist >/tmp/quantlink-shadow-gradle.log 2>&1) \
    || { tail -40 /tmp/quantlink-shadow-gradle.log >&2; die "Java build failed"; }
  if [[ -z "$WEB_DIST" ]]; then
    build_web_dist "$REPO_ROOT"
  fi
fi
if [[ -n "$ARTIFACTS_DIR" ]]; then
  JAR="$ARTIFACTS_DIR/control-plane.jar"
  if [[ -z "$WEB_DIST" && -d "$ARTIFACTS_DIR/web" ]]; then WEB_DIST="$ARTIFACTS_DIR/web"; fi
else
  JAR="$REPO_ROOT/backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar"
fi
[[ -f "$JAR" ]] || die "missing control-plane jar: $JAR"
if [[ -z "$WEB_DIST" ]]; then WEB_DIST="$REPO_ROOT/web/dist"; fi
[[ -f "$WEB_DIST/index.html" ]] || die "missing web dist index.html: $WEB_DIST"

ensure_quantlink_user
mkdir -p "$CONFIG_ROOT" "$DATA_ROOT" "$LOG_ROOT" "$OPT_ROOT" "$BACKUP_ROOT" \
  "$OPT_ROOT"/{app,runtime-agent,runtime-runner,deploy,tools,bin,web,updates,ctp-adapter} \
  "$LOG_ROOT/nginx" "$DATA_ROOT"/{aeron,archive,fee,health,run,ctp} "$CONFIG_ROOT"/{ctp,secrets,strategies}
chgrp quantlink "$CONFIG_ROOT"
chmod 0750 "$CONFIG_ROOT"
chown -R quantlink:quantlink "$DATA_ROOT" "$LOG_ROOT" "$OPT_ROOT"
NGINX_USER="$(ensure_nginx_user)"
chown -R "$NGINX_USER:$NGINX_USER" "$LOG_ROOT/nginx" 2>/dev/null || true

if [[ "$CONTROL_ENV_EXISTS" == "0" ]]; then
  PG_PASSWORD="${QF_PG_PASSWORD:-$(gen_secret)}"
  [[ "$PG_PASSWORD" == "change-me" || -z "$PG_PASSWORD" ]] && PG_PASSWORD="$(gen_secret)"
  CH_PASSWORD="${QF_CLICKHOUSE_PASSWORD:-$(gen_secret)}"
  [[ "$CH_PASSWORD" == "change-me" || -z "$CH_PASSWORD" ]] && CH_PASSWORD="$(gen_secret)"
  AGENT_TOKEN="${QF_AGENT_TOKEN:-$(gen_secret)}"
  [[ "$AGENT_TOKEN" == "change-me" || -z "$AGENT_TOKEN" ]] && AGENT_TOKEN="$(gen_secret)"
  cat > "$CONFIG_ROOT/control.env" <<EOF
QF_DEPLOY_ENV=shadow
QF_CONFIG_ROOT=$CONFIG_ROOT
QF_DATA_ROOT=$DATA_ROOT
QF_LOG_ROOT=$LOG_ROOT
QF_OPT_ROOT=$OPT_ROOT
QF_BACKUP_ROOT=$BACKUP_ROOT
LOG_DIR=$LOG_ROOT
QF_PG_URL=jdbc:postgresql://${PG_HOST}:${PG_PORT}/${DB_NAME}
QF_PG_USER=$DB_ROLE
QF_PG_PASSWORD=$PG_PASSWORD
QF_HTTP_PORT=$HTTP_PORT
QF_AERON_ENABLED=true
QF_AERON_DIR=$DATA_ROOT/aeron
QF_AGENT_TOKEN=$AGENT_TOKEN
QF_RECON_GATE_ENABLED=true
QF_TELEMETRY_ENABLED=true
QF_CLICKHOUSE_HOST=${QF_CLICKHOUSE_HOST:-127.0.0.1}
QF_CLICKHOUSE_PORT=${QF_CLICKHOUSE_PORT:-8123}
QF_CLICKHOUSE_DB=$CH_DB
QF_CLICKHOUSE_USER=$CH_USER
QF_CLICKHOUSE_PASSWORD=$CH_PASSWORD
QF_TELEMETRY_TICK_SAMPLE=10
QF_ENVIRONMENT=SHADOW
QF_RECON_CTP_ENABLED=true
QF_RECON_CTP_MAX_AGE_SECONDS=90
QF_MARKET_AUTO=false
QF_SIM_ENABLED=true
EOF
  chown root:quantlink "$CONFIG_ROOT/control.env"
  chmod 0640 "$CONFIG_ROOT/control.env"
  QF_PG_PASSWORD="$PG_PASSWORD"
  QF_CLICKHOUSE_PASSWORD="$CH_PASSWORD"
fi

if [[ ! -f "$CONFIG_ROOT/deploy.env" ]]; then
  cat > "$CONFIG_ROOT/deploy.env" <<EOF
QF_DEPLOY_ENV=shadow
QF_CONFIG_ROOT=$CONFIG_ROOT
QF_DATA_ROOT=$DATA_ROOT
QF_LOG_ROOT=$LOG_ROOT
QF_OPT_ROOT=$OPT_ROOT
QF_BACKUP_ROOT=$BACKUP_ROOT
LOG_DIR=$LOG_ROOT
EOF
  chmod 0644 "$CONFIG_ROOT/deploy.env"
fi
if [[ ! -f "$CONFIG_ROOT/panel.env" ]]; then
  install -m 0640 -g quantlink "$REPO_ROOT/deploy/shadow/env/panel.env.example" "$CONFIG_ROOT/panel.env"
fi
if [[ -n "$SECRETS_DIR" ]]; then
  install -o root -g quantlink -m 0640 "$SECRETS_DIR/ctp.key" "$CONFIG_ROOT/secrets/ctp.key"
  install -o root -g quantlink -m 0640 "$SECRETS_DIR/ctp.enc" "$CONFIG_ROOT/secrets/ctp.enc"
fi

if [[ "$SKIP_DB" != "1" && "$CONTROL_ENV_EXISTS" == "0" ]]; then
  log "provisioning PostgreSQL database $DB_NAME and role $DB_ROLE"
  provision_postgres "$ENV_NAME" "$DB_NAME" "$DB_ROLE" "${QF_PG_PASSWORD:-$PG_PASSWORD}" "$PG_HOST" "$PG_PORT" "$CONFIG_ROOT" "$REPO_ROOT"
  log "provisioning ClickHouse database $CH_DB and user $CH_USER"
  provision_clickhouse "$ENV_NAME" "$CH_DB" "$CH_USER" "${QF_CLICKHOUSE_PASSWORD:-$CH_PASSWORD}" "$REPO_ROOT"
fi

log "install shadow artifacts into $OPT_ROOT"
install -m 0644 "$JAR" "$OPT_ROOT/app/control-plane.jar"
RUNTIME_AGENT_SRC="$REPO_ROOT/backend/runtime-agent/build/install/runtime-agent"
RUNTIME_RUNNER_SRC="$REPO_ROOT/backend/runtime-runner/build/install/runtime-runner"
if [[ -n "$ARTIFACTS_DIR" ]]; then
  [[ -d "$ARTIFACTS_DIR/runtime-agent" ]] && RUNTIME_AGENT_SRC="$ARTIFACTS_DIR/runtime-agent"
  [[ -d "$ARTIFACTS_DIR/runtime-runner" ]] && RUNTIME_RUNNER_SRC="$ARTIFACTS_DIR/runtime-runner"
fi
if [[ -d "$RUNTIME_AGENT_SRC" ]]; then
  rsync -a --delete "$RUNTIME_AGENT_SRC/" "$OPT_ROOT/runtime-agent/"
fi
if [[ -d "$RUNTIME_RUNNER_SRC" ]]; then
  rsync -a --delete "$RUNTIME_RUNNER_SRC/" "$OPT_ROOT/runtime-runner/"
fi
rsync -a --delete "$WEB_DIST/" "$OPT_ROOT/web/"
rsync -a --delete "$REPO_ROOT/deploy/shared/" "$OPT_ROOT/deploy/"
install -m 0755 "$REPO_ROOT/deploy/qf-env.sh" "$OPT_ROOT/deploy/qf-env.sh"
install -m 0755 "$REPO_ROOT/deploy/install-ctp-sdk.sh" "$OPT_ROOT/deploy/install-ctp-sdk.sh"
install -m 0755 "$REPO_ROOT/deploy/shared/run-ors-secure.sh" "$OPT_ROOT/bin/run-ors-secure"
install -m 0644 "$REPO_ROOT/tools/ops/market_watch.py" "$OPT_ROOT/bin/market_watch.py"
rsync -a --delete "$REPO_ROOT/tools/" "$OPT_ROOT/tools/"
if [[ -x "$REPO_ROOT/.tools/bin/qf-ctp-aeron" ]]; then
  install -m 0755 "$REPO_ROOT/.tools/bin/qf-ctp-aeron" "$OPT_ROOT/ctp-adapter/qf-ctp-aeron"
fi
[[ -x "$OPT_ROOT/aeron-runtime/bin/aeronmd" ]] || log "warning: $OPT_ROOT/aeron-runtime/bin/aeronmd is missing; install aeron runtime before starting aeron driver"
[[ -x "$OPT_ROOT/ctp-adapter/qf-ctp-aeron" ]] || log "warning: $OPT_ROOT/ctp-adapter/qf-ctp-aeron is missing; build CTP adapter before starting ORS"
chown -R quantlink:quantlink "$OPT_ROOT"

TLS_CERT="${TLS_CERT:-}"
TLS_KEY="${TLS_KEY:-}"
TLS_API_CERT="${TLS_API_CERT:-}"
TLS_API_KEY="${TLS_API_KEY:-}"
if [[ -z "$TLS_CERT" && -f /etc/nginx/conf.d/quantlink-fin-shadow-update.conf ]]; then
  TLS_CERT="$(awk '/ssl_certificate[[:space:]]/{print $2; exit}' /etc/nginx/conf.d/quantlink-fin-shadow-update.conf | tr -d ';')"
  TLS_KEY="$(awk '/ssl_certificate_key[[:space:]]/{print $2; exit}' /etc/nginx/conf.d/quantlink-fin-shadow-update.conf | tr -d ';')"
fi
if [[ -z "$TLS_API_CERT" && -f /etc/nginx/conf.d/quantlink-fin-shadow-update-api.conf ]]; then
  TLS_API_CERT="$(awk '/ssl_certificate[[:space:]]/{print $2; exit}' /etc/nginx/conf.d/quantlink-fin-shadow-update-api.conf | tr -d ';')"
  TLS_API_KEY="$(awk '/ssl_certificate_key[[:space:]]/{print $2; exit}' /etc/nginx/conf.d/quantlink-fin-shadow-update-api.conf | tr -d ';')"
fi
if [[ -z "$TLS_CERT" || ! -s "$TLS_CERT" || ! -s "$TLS_KEY" ]]; then
  TLS_CERT="$CONFIG_ROOT/tls/fullchain.pem"
  TLS_KEY="$CONFIG_ROOT/tls/privkey.pem"
  ensure_self_signed_cert "$TLS_CERT" "$TLS_KEY" "quantlink-fin-shadow"
fi
if [[ -z "$TLS_API_CERT" || ! -s "$TLS_API_CERT" || ! -s "$TLS_API_KEY" ]]; then
  TLS_API_CERT="$TLS_CERT"
  TLS_API_KEY="$TLS_KEY"
fi
CTP_LIB_DIR="${QF_CTP_LIB_DIR:-}"
if [[ -z "$CTP_LIB_DIR" ]]; then
  if [[ -d /opt/finrobot/ors/third_party/ctp/linux/lib ]]; then
    CTP_LIB_DIR=/opt/finrobot/ors/third_party/ctp/linux/lib
  else
    CTP_LIB_DIR="$OPT_ROOT/third_party/ctp/linux/lib"
  fi
fi
JAVA_BIN="$(command -v java || true)"
[[ -x "$JAVA_BIN" ]] || die "java not found"
JAVA_HOME_EFFECTIVE="$(dirname "$(dirname "$JAVA_BIN")")"

render_template "$REPO_ROOT/deploy/shadow/nginx/nginx-quantlink-fin-shadow-panel-local.conf" \
  /etc/nginx/conf.d/quantlink-fin-shadow-panel-local.conf \
  "CONFIG_ROOT=$CONFIG_ROOT" "DATA_ROOT=$DATA_ROOT" "LOG_ROOT=$LOG_ROOT" "OPT_ROOT=$OPT_ROOT" "BACKUP_ROOT=$BACKUP_ROOT" \
  "HTTP_PORT=$HTTP_PORT" "UI_HTTP_PORT=$UI_HTTP_PORT" "UI_HTTPS_PORT=$UI_HTTPS_PORT" \
  "TLS_CERT=$TLS_CERT" "TLS_KEY=$TLS_KEY" "TLS_API_CERT=$TLS_API_CERT" "TLS_API_KEY=$TLS_API_KEY"
render_template "$REPO_ROOT/deploy/shadow/nginx/nginx-quantlink-fin-shadow.conf" \
  /etc/nginx/conf.d/quantlink-fin-shadow-update.conf \
  "CONFIG_ROOT=$CONFIG_ROOT" "DATA_ROOT=$DATA_ROOT" "LOG_ROOT=$LOG_ROOT" "OPT_ROOT=$OPT_ROOT" "BACKUP_ROOT=$BACKUP_ROOT" \
  "HTTP_PORT=$HTTP_PORT" "UI_HTTP_PORT=$UI_HTTP_PORT" "UI_HTTPS_PORT=$UI_HTTPS_PORT" \
  "TLS_CERT=$TLS_CERT" "TLS_KEY=$TLS_KEY" "TLS_API_CERT=$TLS_API_CERT" "TLS_API_KEY=$TLS_API_KEY"
render_template "$REPO_ROOT/deploy/shadow/nginx/nginx-quantlink-fin-shadow-api.conf" \
  /etc/nginx/conf.d/quantlink-fin-shadow-update-api.conf \
  "CONFIG_ROOT=$CONFIG_ROOT" "DATA_ROOT=$DATA_ROOT" "LOG_ROOT=$LOG_ROOT" "OPT_ROOT=$OPT_ROOT" "BACKUP_ROOT=$BACKUP_ROOT" \
  "HTTP_PORT=$HTTP_PORT" "UI_HTTP_PORT=$UI_HTTP_PORT" "UI_HTTPS_PORT=$UI_HTTPS_PORT" \
  "TLS_CERT=$TLS_CERT" "TLS_KEY=$TLS_KEY" "TLS_API_CERT=$TLS_API_CERT" "TLS_API_KEY=$TLS_API_KEY"

for unit_src in "$REPO_ROOT"/deploy/shadow/systemd/quantlink-fin-shadow-*.service; do
  unit_name="$(basename "$unit_src")"
  render_template "$unit_src" "/etc/systemd/system/$unit_name" \
    "CONFIG_ROOT=$CONFIG_ROOT" "DATA_ROOT=$DATA_ROOT" "LOG_ROOT=$LOG_ROOT" "OPT_ROOT=$OPT_ROOT" "BACKUP_ROOT=$BACKUP_ROOT" \
    "JAVA_BIN=$JAVA_BIN" "JAVA_HOME=$JAVA_HOME_EFFECTIVE" "CTP_LIB_DIR=$CTP_LIB_DIR"
done

if [[ "$WITH_CRON" == "1" ]]; then
  install -o root -g root -m 0644 "$REPO_ROOT/deploy/shadow/cron/quantlink-fin-shadow.cron" /etc/cron.d/quantlink-fin-shadow
fi

open_firewall_ports "$UI_HTTP_PORT" "$UI_HTTPS_PORT"
reload_nginx

systemctl daemon-reload
systemctl enable quantlink-fin-shadow-control.service >/dev/null
systemctl restart quantlink-fin-shadow-control.service
systemctl is-active --quiet quantlink-fin-shadow-aeron-driver.service || systemctl start quantlink-fin-shadow-aeron-driver.service
wait_health "$HTTP_PORT" shadow
verify_frontend "$UI_HTTP_PORT" "$UI_HTTPS_PORT"
log "shadow deploy complete: http://<host>:${UI_HTTP_PORT}/  https://<host>:${UI_HTTPS_PORT}/  API :${HTTP_PORT}"
