#!/usr/bin/env bash
# Migrate update clients to a new update server.
# usage: migrate.sh <new-host> [port]
set -euo pipefail
NEW_HOST="${1:?new host required, e.g. 10.0.0.20}"
PORT="${2:-8443}"
URL="https://${NEW_HOST}:${PORT}"

echo "checking ${URL}/health"
curl -fk --max-time 8 "${URL}/health"
echo
echo "migrate clients with:"
echo "  QF_UPDATE_URL=${URL}/latest.json"
echo
echo "server-side latest.json:"
curl -fk --max-time 8 "${URL}/latest.json"
echo
