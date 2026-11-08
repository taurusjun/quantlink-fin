#!/usr/bin/env bash
# Roll a controlled cutover back to a previously stopped deployment.
# Usage: rollback.sh <currentDeploymentId> <previousDeploymentId>
set -euo pipefail
CURRENT="${1:?current deployment id}"
PREVIOUS="${2:?previous deployment id}"
BASE="${QF_CONTROL_URL:-http://127.0.0.1:18081}"
AUTH="${QF_CONTROL_USER:-test_admin}:${QF_CONTROL_PASSWORD:-test}"
post() {
  curl -fsS -u "$AUTH" -X POST "$BASE$1" -H 'Content-Type: application/json' -d '{}'
  echo
}
post "/api/v1/strategy-deployments/${CURRENT}/stop"
post "/api/v1/strategy-deployments/${PREVIOUS}/activate"
curl -fsS -u "$AUTH" "$BASE/api/v1/reconciliation/venue" | jq .
