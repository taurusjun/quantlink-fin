#!/usr/bin/env bash
# Standalone Aeron media driver for a host without CTP adapters (pc117).
#
# The control plane, the centre service, SimVenue and the vol_reversion runner
# share it through QF_AERON_DIR. Start it before the control plane (whose order
# consumer connects once at start) and leave it running; it deletes nothing on
# shutdown. The centre service then runs with QF_CENTRE_EMBEDDED_DRIVER=false and
# QF_CENTRE_AERON_DIR=$QF_AERON_DIR.
#
# Usage: run-aeron-driver.sh <env file>     (the pc117 panel.env)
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
  echo "missing env file: $ENV_FILE" >&2
  exit 2
fi
set -a; source "$ENV_FILE"; set +a
if [[ "${QF_DEPLOY_ENV:-}" != "$REQUESTED_DEPLOY_ENV" ]]; then
  echo "env file changes QF_DEPLOY_ENV from $REQUESTED_DEPLOY_ENV to ${QF_DEPLOY_ENV:-<missing>}" >&2
  exit 2
fi
qf_env_init "$REQUESTED_DEPLOY_ENV"
qf_env_init "$REQUESTED_DEPLOY_ENV"
: "${QF_AERON_DIR:?QF_AERON_DIR is required}"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA="${JAVA:-java}"
# Aeron/Agrona need these on Java 17+ (the Gradle start scripts pass the same)
AERON_JVM=(--add-opens java.base/jdk.internal.misc=ALL-UNNAMED --add-exports java.base/jdk.internal.misc=ALL-UNNAMED
           --add-opens java.base/sun.nio.ch=ALL-UNNAMED --add-exports java.base/sun.nio.ch=ALL-UNNAMED)
LIBS="${QF_PANEL_LIBS:-$ROOT/backend/runtime-runner/build/install/runtime-runner/lib/*}"
export LOG_FILE="${LOG_FILE:-aeron-driver.log}"

exec "$JAVA" "${AERON_JVM[@]}" -cp "$LIBS" com.quantlink.fin.aeron.AeronMediaDriverMain --aeron-dir "$QF_AERON_DIR"
