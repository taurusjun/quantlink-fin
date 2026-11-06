#!/usr/bin/env bash
# P0-2/P0-3: Aeron Java <-> C++ 100k echo + latency.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ -f .tools/env.sh ]; then
  # shellcheck disable=SC1091
  source .tools/env.sh
fi

bash tools/build_aeron_cpp.sh >/tmp/qf_aeron_build.log

AERON_DIR="$ROOT/.tools/aeron-dir"
DRIVER="$ROOT/.tools/aeron-src/build/binaries/aeronmd"
SERVER="$ROOT/.tools/bin/aeron_echo_server"
CLIENT="$ROOT/.tools/bin/aeron_echo_client"
COUNT="${COUNT:-100000}"

rm -rf "$AERON_DIR"
"$DRIVER" -Daeron.dir="$AERON_DIR" >/tmp/qf_aeronmd.log 2>&1 &
DRIVER_PID=$!
cleanup() {
  kill "$DRIVER_PID" 2>/dev/null || true
  wait "$DRIVER_PID" 2>/dev/null || true
}
trap cleanup EXIT
sleep 2

echo "==> Java client -> C++ server ($COUNT)"
"$SERVER" --dir "$AERON_DIR" --count "$COUNT" >/tmp/qf_cpp_server.log 2>&1 &
CPP_SERVER_PID=$!
sleep 2
./gradlew :backend:shared:aeron:run \
  --args="--role client --dir $AERON_DIR --count $COUNT" \
  --no-daemon --quiet
wait "$CPP_SERVER_PID"
cat /tmp/qf_cpp_server.log

echo "==> C++ client -> Java server ($COUNT)"
./gradlew :backend:shared:aeron:run \
  --args="--role server --dir $AERON_DIR --count $COUNT" \
  --no-daemon --quiet >/tmp/qf_java_server.log 2>&1 &
JAVA_SERVER_PID=$!
sleep 10
"$CLIENT" --dir "$AERON_DIR" --count "$COUNT"
wait "$JAVA_SERVER_PID"
tail -3 /tmp/qf_java_server.log

echo "Aeron interop PASS"
