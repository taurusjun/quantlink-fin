#!/usr/bin/env bash
# The vol_reversion runner on a host without a runtime agent (pc117 paper
# trading): docs/runbooks/volrev-paper-pc117.md.
#
# The deployment row QF_VOLREV_DEPLOYMENT_ID (tools/db/seed-pc117-volrev-paper.sql)
# names the strategy, its config and the SimVenue ORS. The runner receives quotes
# from the quote service (QF_MD_URL), centre frames from QF_CENTRE_AERON_DIR and
# sends orders on QF_AERON_DIR. Its local files go under QF_RUNNER_DIR and
# QF_VOLREV_STATE_DIR.
#
# Usage: run-volrev-paper.sh <env file>     (the pc117 panel.env)
set -euo pipefail

# Git Bash on Windows: the Windows form of the path (D:/...), which java understands in -cp
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && { pwd -W 2>/dev/null || pwd; })"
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
: "${QF_VOLREV_DEPLOYMENT_ID:?QF_VOLREV_DEPLOYMENT_ID is required (printed by tools/db/seed-pc117-volrev-paper.sql)}"
: "${QF_AERON_DIR:?QF_AERON_DIR is required}"
: "${QF_CENTRE_AERON_DIR:?QF_CENTRE_AERON_DIR is required}"
: "${QF_DB_URL:?QF_DB_URL is required: the runner reads its deployment row}"
: "${QF_MD_URL:?QF_MD_URL is required}"
: "${QF_REDIS_HOST:?QF_REDIS_HOST is required}"
: "${QF_RUNNER_DIR:?QF_RUNNER_DIR is required}"
: "${QF_RUN_DIR:?QF_RUN_DIR is required}"
: "${QF_VOLREV_STATE_DIR:?QF_VOLREV_STATE_DIR is required}"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA="${JAVA:-java}"
# Aeron/Agrona need these on Java 17+ (the Gradle start scripts pass the same)
AERON_JVM=(--add-opens java.base/jdk.internal.misc=ALL-UNNAMED --add-exports java.base/jdk.internal.misc=ALL-UNNAMED
           --add-opens java.base/sun.nio.ch=ALL-UNNAMED --add-exports java.base/sun.nio.ch=ALL-UNNAMED)
LIBS="${QF_PANEL_LIBS:-$ROOT/backend/runtime-runner/build/install/runtime-runner/lib/*}"

exec "$JAVA" "${AERON_JVM[@]}" -cp "$LIBS" com.quantlink.fin.runner.RuntimeRunnerMain --deployment-id "$QF_VOLREV_DEPLOYMENT_ID"
