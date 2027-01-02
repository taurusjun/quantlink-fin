#!/bin/bash
# Render a CTP config from the local encrypted secret store, then exec the ORS.
#
# Usage:
#   run-ors-secure <name> <account> <template> <command> [args...]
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
qf_env_init "$QF_DEPLOY_ENV"

if [ "$#" -lt 4 ]; then
  echo "usage: run-ors-secure <name> <account> <template> <command> [args...]" >&2
  exit 2
fi

NAME="$1"; shift
ACCOUNT="$1"; shift
TEMPLATE="$1"; shift

OUT_DIR=${QF_DATA_ROOT}/run
OUT="$OUT_DIR/ors-${NAME}.cfg"
mkdir -p "$OUT_DIR"

${QF_OPT_ROOT}/tools/security/ctp_secrets.py \
  --key ${QF_CONFIG_ROOT}/secrets/ctp.key \
  --file ${QF_CONFIG_ROOT}/secrets/ctp.enc \
  render \
  --account "$ACCOUNT" \
  --template "$TEMPLATE" \
  --out "$OUT" >/dev/null

chmod 600 "$OUT"
exec "$@"
