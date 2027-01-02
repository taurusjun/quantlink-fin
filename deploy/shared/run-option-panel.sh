#!/usr/bin/env bash
# Start the option panel process.
#
# It is a standalone runtime process, like the strategy runner: it reads the
# quote cache once, subscribes the quote center, computes every price and
# implied vol itself, and publishes chain snapshots to the control plane.
# Nothing in the management plane computes a value of this panel.
#
# Usage: deploy/shared/run-option-panel.sh [env-file]
#
# systemd is forbidden in this deployment; run it under the same supervisor as
# the runtime agents (see deploy/README.md and deploy/cron/README.md).
set -euo pipefail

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
# Exactly one quote source, matching OptionPanelMain: a host with its own CTP
# adapter reads Aeron and needs neither the quote cache nor the quote center.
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
# Prefer an explicit QF_PANEL_LIBS; otherwise the dev build tree, then the
# deployed tree (release layout: <root>/runtime-runner/lib).
if [[ -n "${QF_PANEL_LIBS:-}" ]]; then
  LIBS="$QF_PANEL_LIBS"
elif [[ -d "$ROOT/backend/runtime-runner/build/install/runtime-runner/lib" ]]; then
  LIBS="$ROOT/backend/runtime-runner/build/install/runtime-runner/lib/*"
else
  LIBS="$ROOT/runtime-runner/lib/*"
fi

# Optional CPU pinning. QF_PANEL_CPUS takes taskset's list form ("6" or
# "6,7"): the whole process -- feed, publish and centre threads -- then runs on
# those cores only and never competes with a strategy runner pinned elsewhere.
# The JVM sizes its GC and compiler threads from the same affinity mask.
PIN=()
if [[ -n "${QF_PANEL_CPUS:-}" ]]; then
  if ! command -v taskset >/dev/null 2>&1; then
    echo "QF_PANEL_CPUS=$QF_PANEL_CPUS but taskset is not installed (util-linux)" >&2
    exit 2
  fi
  PIN=(taskset -c "$QF_PANEL_CPUS")
fi

exec ${PIN[@]+"${PIN[@]}"} "$JAVA" "${AERON_JVM[@]}" -cp "$LIBS" com.quantlink.fin.runner.panel.OptionPanelMain
