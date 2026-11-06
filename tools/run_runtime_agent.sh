#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
source .tools/env.sh
./gradlew :backend:runtime-agent:installDist --no-daemon
exec backend/runtime-agent/build/install/runtime-agent/bin/runtime-agent "$@"
