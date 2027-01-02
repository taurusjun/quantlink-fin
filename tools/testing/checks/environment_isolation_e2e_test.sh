#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
cd "$ROOT"
[ -f tools/testing/environment_isolation_e2e.py ] || { echo "missing tools/testing/environment_isolation_e2e.py" >&2; exit 1; }
python3 tools/testing/environment_isolation_e2e.py --env shadow --skip-live --skip-isolated-db
