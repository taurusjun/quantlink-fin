#!/usr/bin/env bash
set -u

echo "== quantlink-fin toolchain =="

check_cmd() {
  local name="$1"
  local cmd="$2"
  if command -v "$cmd" >/dev/null 2>&1; then
    echo "[OK]   $name: $("$cmd" --version 2>&1 | head -1)"
  else
    echo "[MISS] $name ($cmd)"
  fi
}

check_java() {
  if command -v java >/dev/null 2>&1; then
    local v
    v=$(java -version 2>&1 | head -1)
    echo "[INFO] java: $v"
    if [[ "$v" == *'"25'* ]]; then
      echo "[OK]   Java 25"
    else
      echo "[WARN] Java 25 required by Gradle toolchain; current is not 25"
    fi
  else
    echo "[MISS] java"
  fi
}

check_java
check_cmd "gradle" gradle
check_cmd "pnpm" pnpm
check_cmd "node" node
check_cmd "cmake" cmake
check_cmd "c++" c++
check_cmd "git" git

if command -v cmake >/dev/null 2>&1; then
  echo "[INFO] cmake: $(cmake --version | head -1)"
fi
if command -v c++ >/dev/null 2>&1; then
  echo "[INFO] c++: $(c++ --version | head -1)"
fi
