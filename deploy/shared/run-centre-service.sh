#!/usr/bin/env bash
# Start the centre service (docs/architecture/33 §4).
#
# The only process that computes the quote centre. It is the option panel's
# program in its centre role: same env file, same quote source, same chains.
# It keeps each chain's centre in QF_PANEL_CENTER_DIR (copy in the control
# plane) and publishes a frame per chain every minute on Aeron stream 1101 in
# QF_CENTRE_AERON_DIR. The display panel and the vol_reversion strategy read
# those frames. Start it before the display panel.
#
# Usage: deploy/shared/run-centre-service.sh [env-file]   (default ${QF_CONFIG_ROOT}/panel.env)
#
# Long-running center/panel services are managed by systemd; the in-session
# scheduler deploy/shared/option-panel-session.sh is used by cron.
set -euo pipefail

# Git Bash on Windows: the Windows form of the path (D:/...), which java understands in -cp
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ "$(basename "$SCRIPT_DIR")" == "shared" ]]; then
  ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
else
  ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
fi
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
REQUESTED_DEPLOY_ENV="$QF_DEPLOY_ENV"
qf_env_init "$REQUESTED_DEPLOY_ENV"

ENV_FILE="${1:-${QF_CONFIG_ROOT}/panel.env}"

if [[ ! -r "$ENV_FILE" ]]; then
  echo "missing env file: $ENV_FILE (copy deploy/shadow/env/panel.env.example)" >&2
  exit 2
fi

# shellcheck disable=SC1090
set -a; source "$ENV_FILE"; set +a
if [[ "${QF_DEPLOY_ENV:-}" != "$REQUESTED_DEPLOY_ENV" ]]; then
  echo "env file changes QF_DEPLOY_ENV from $REQUESTED_DEPLOY_ENV to ${QF_DEPLOY_ENV:-<missing>}" >&2
  exit 2
fi
qf_env_init "$REQUESTED_DEPLOY_ENV"
qf_env_init "$REQUESTED_DEPLOY_ENV"

: "${QF_CONTROL_PLANE_URL:?QF_CONTROL_PLANE_URL is required}"
: "${QF_PANEL_CENTER_DIR:?QF_PANEL_CENTER_DIR is required: the centre service keeps its state there}"
if [[ "${QF_CENTRE_EMBEDDED_DRIVER:-false}" == "true" ]]; then
  : "${QF_CENTRE_AERON_DIR:?QF_CENTRE_AERON_DIR is required with QF_CENTRE_EMBEDDED_DRIVER=true}"
fi
if [[ -z "${QF_PANEL_AERON_DIR:-}" ]]; then
  : "${QF_REDIS_HOST:?QF_REDIS_HOST is required: the first screen comes from the quote cache}"
  : "${QF_MD_URL:?QF_MD_URL is required}"
  : "${QF_MD_USER:?QF_MD_USER is required}"
  : "${QF_MD_PWD:?QF_MD_PWD is required}"
fi

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA="${JAVA:-java}"
# Aeron/Agrona need these on Java 17+ (the Gradle start scripts pass the same)
AERON_JVM=(--add-opens java.base/jdk.internal.misc=ALL-UNNAMED --add-exports java.base/jdk.internal.misc=ALL-UNNAMED
           --add-opens java.base/sun.nio.ch=ALL-UNNAMED --add-exports java.base/sun.nio.ch=ALL-UNNAMED)
if [[ -n "${QF_PANEL_LIBS:-}" ]]; then
  LIBS="$QF_PANEL_LIBS"
elif [[ -d "$ROOT/backend/runtime-runner/build/install/runtime-runner/lib" ]]; then
  LIBS="$ROOT/backend/runtime-runner/build/install/runtime-runner/lib/*"
else
  LIBS="$ROOT/runtime-runner/lib/*"
fi

# Optional CPU pinning, taskset list form; separate from the panel's QF_PANEL_CPUS.
PIN=()
if [[ -n "${QF_CENTRE_CPUS:-}" ]]; then
  if ! command -v taskset >/dev/null 2>&1; then
    echo "QF_CENTRE_CPUS=$QF_CENTRE_CPUS but taskset is not installed (util-linux)" >&2
    exit 2
  fi
  PIN=(taskset -c "$QF_CENTRE_CPUS")
fi

exec ${PIN[@]+"${PIN[@]}"} "$JAVA" "${AERON_JVM[@]}" -cp "$LIBS" com.quantlink.fin.runner.centre.CentreServiceMain
