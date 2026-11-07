#!/bin/bash
# Render a CTP config from the local encrypted secret store, then exec the ORS.
#
# Usage:
#   run-ors-secure <name> <account> <template> <command> [args...]
set -euo pipefail

if [ "$#" -lt 4 ]; then
  echo "usage: run-ors-secure <name> <account> <template> <command> [args...]" >&2
  exit 2
fi

NAME="$1"; shift
ACCOUNT="$1"; shift
TEMPLATE="$1"; shift

OUT_DIR=/opt/quantlink-fin/run
OUT="$OUT_DIR/ors-${NAME}.cfg"
mkdir -p "$OUT_DIR"

/opt/quantlink-fin/tools/security/ctp_secrets.py \
  --key /etc/quantlink-fin/secrets/ctp.key \
  --file /etc/quantlink-fin/secrets/ctp.enc \
  render \
  --account "$ACCOUNT" \
  --template "$TEMPLATE" \
  --out "$OUT" >/dev/null

chmod 600 "$OUT"
exec "$@"
