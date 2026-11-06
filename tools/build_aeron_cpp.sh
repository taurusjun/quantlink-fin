#!/usr/bin/env bash
# Build Aeron C++ client + P0 echo binaries into .tools/.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
TOOLS="$ROOT/.tools"
AERON_VERSION="${AERON_VERSION:-1.54.0}"
SRC="$TOOLS/aeron-src"

if [ ! -d "$SRC" ]; then
  echo "==> clone Aeron $AERON_VERSION"
  git clone --depth 1 --branch "$AERON_VERSION" https://github.com/aeron-io/aeron.git "$SRC"
fi

# Aeron 1.54 requires CMake >= 3.30. Allow older local CMake by relaxing the check.
CMAKE_MINOR=$(cmake --version | head -1 | sed -E 's/.* ([0-9]+)\.([0-9]+)\..*/\2/')
if [ "${CMAKE_MINOR:-0}" -lt 30 ]; then
  echo "==> local CMake < 3.30, relaxing Aeron CMake requirement (best effort)"
  sed -i '' 's/cmake_minimum_required(VERSION 3.30 FATAL_ERROR)/cmake_minimum_required(VERSION 3.25 FATAL_ERROR)/' "$SRC/CMakeLists.txt"
  sed -i '' 's/cmake_policy(VERSION 3.30)/cmake_policy(VERSION 3.25)/' "$SRC/CMakeLists.txt"
fi

cmake -S "$SRC" -B "$SRC/build" \
  -DCMAKE_BUILD_TYPE=Release \
  -DAERON_TESTS=OFF \
  -DAERON_UNIT_TESTS=OFF \
  -DAERON_SYSTEM_TESTS=OFF \
  -DAERON_SLOW_SYSTEM_TESTS=OFF \
  -DAERON_BUILD_SAMPLES=OFF \
  -DAERON_BUILD_DOCUMENTATION=OFF \
  -DAERON_INSTALL_TARGETS=OFF \
  -DBUILD_AERON_ARCHIVE_API=OFF
cmake --build "$SRC/build" -j4

mkdir -p "$TOOLS/bin"
CFLAGS=(-std=c++17 -O2
  -I "$SRC/aeron-client/src/main/cpp_wrapper"
  -I "$SRC/aeron-client/src/main/c"
  -L "$SRC/build/lib" -laeron
  -Wl,-rpath,"$SRC/build/lib")

c++ "${CFLAGS[@]}" ctp-adapter/test/aeron_echo_server.cpp -o "$TOOLS/bin/aeron_echo_server"
c++ "${CFLAGS[@]}" ctp-adapter/test/aeron_echo_client.cpp -o "$TOOLS/bin/aeron_echo_client"

echo "Aeron C++ build OK: $TOOLS/bin"
