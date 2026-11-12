#!/usr/bin/env bash
# Run Java roundtrip + Java -> C++ SBE interop.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ -f .tools/env.sh ]; then
  # shellcheck disable=SC1091
  source .tools/env.sh
fi

./gradlew :backend:shared:sbe:test --tests '*writeGoldenFixturesForCppInterop' --no-daemon
./gradlew :backend:shared:sbe:test --no-daemon

c++ -std=c++17 -O2 -I ctp-adapter/include/generated \
  ctp-adapter/test/sbe_codec_test.cpp -o /tmp/qf_sbe_codec_test
/tmp/qf_sbe_codec_test

c++ -std=c++17 -O2 -I ctp-adapter/include/generated \
  ctp-adapter/test/sbe_java_interop_test.cpp -o /tmp/qf_sbe_java_interop_test
/tmp/qf_sbe_java_interop_test

c++ -std=c++17 -O2 -I ctp-adapter/include/generated \
  ctp-adapter/test/sbe_v2_codec_test.cpp -o /tmp/qf_sbe_v2_codec_test
/tmp/qf_sbe_v2_codec_test

echo "SBE interop OK"
