#!/usr/bin/env bash
# Start the option panel process.
#
# It is a standalone runtime process, like the strategy runner: it reads the
# quote cache once, subscribes the quote center, computes every price and
# implied vol itself, and publishes chain snapshots to the control plane.
# Nothing in the management plane computes a value of this panel.
#
# Usage: deploy/run-option-panel.sh [env-file]
#
# systemd is forbidden in this deployment; run it under the same supervisor as
# the runtime agents (see deploy/README.md and deploy/cron/README.md).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${1:-/etc/quantlink-fin/panel.env}"

if [[ ! -r "$ENV_FILE" ]]; then
  echo "missing env file: $ENV_FILE (copy deploy/panel.env.example)" >&2
  exit 2
fi

# shellcheck disable=SC1090
set -a; source "$ENV_FILE"; set +a

: "${QF_REDIS_HOST:?QF_REDIS_HOST is required: the first screen comes from the quote cache}"
: "${QF_MD_URL:?QF_MD_URL is required}"
: "${QF_MD_USER:?QF_MD_USER is required}"
: "${QF_MD_PWD:?QF_MD_PWD is required}"
: "${QF_CONTROL_PLANE_URL:?QF_CONTROL_PLANE_URL is required}"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA="${JAVA:-java}"
LIBS="${QF_PANEL_LIBS:-$ROOT/backend/runtime-runner/build/install/runtime-runner/lib/*}"

exec "$JAVA" -cp "$LIBS" com.quantlink.fin.runner.panel.OptionPanelMain
