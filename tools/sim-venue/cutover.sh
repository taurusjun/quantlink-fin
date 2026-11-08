#!/usr/bin/env bash
# Controlled execution-owner cutover for a pre-created target deployment.
# Usage: cutover.sh <sourceDeploymentId> <targetDeploymentId>
# Env: QF_CONTROL_URL (default http://127.0.0.1:18081),
#      QF_CONTROL_USER, QF_CONTROL_PASSWORD
set -euo pipefail
SOURCE="${1:?source deployment id}"
TARGET="${2:?target deployment id}"
BASE="${QF_CONTROL_URL:-http://127.0.0.1:18081}"
AUTH="${QF_CONTROL_USER:-test_admin}:${QF_CONTROL_PASSWORD:-test}"
post() {
  curl -fsS -u "$AUTH" -X POST "$BASE$1" -H 'Content-Type: application/json' -d '{}'
  echo
}
# Stop the old owner first. Never activate two owners for one account.
post "/api/v1/strategy-deployments/${SOURCE}/stop"
post "/api/v1/strategy-deployments/${TARGET}/activate"
curl -fsS -u "$AUTH" "$BASE/api/v1/reconciliation/venue" | jq .
