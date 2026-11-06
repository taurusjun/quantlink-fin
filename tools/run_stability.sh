#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
ROUNDS="${1:-20}"
for i in $(seq 1 "$ROUNDS"); do
  bash tools/run_sim_exchange_acceptance.sh >/tmp/qf_sim_acc_$i.log
done
echo "sim-exchange acceptance: $ROUNDS/$ROUNDS rounds passed"
if [ -f .tools/env.sh ]; then
  # shellcheck disable=SC1091
  source .tools/env.sh
fi
./gradlew :backend:ors-core:run --args='1000000' --no-daemon | tail -2
