#!/usr/bin/env bash
# Generate Java and C++ SBE codecs from abi/sbe/quantlink-fin-sbe.xml.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ -f .tools/env.sh ]; then
  # shellcheck disable=SC1091
  source .tools/env.sh
fi

SBE_JAR="${SBE_JAR:-$ROOT/.tools/sbe-all-1.35.6.jar}"
if [ ! -f "$SBE_JAR" ]; then
  echo "missing SBE jar: $SBE_JAR"
  echo "download: curl -fL -o .tools/sbe-all-1.35.6.jar https://repo1.maven.org/maven2/uk/co/real-logic/sbe-all/1.35.6/sbe-all-1.35.6.jar"
  exit 1
fi

SCHEMA="$ROOT/abi/sbe/quantlink-fin-sbe.xml"

rm -rf backend/shared/sbe/src/main/java/com/quantlink/fin/sbe
mkdir -p backend/shared/sbe/src/main/java
java -Dsbe.target.language=Java \
  -Dsbe.output.dir=backend/shared/sbe/src/main/java \
  -jar "$SBE_JAR" "$SCHEMA"

rm -rf ctp-adapter/include/generated
mkdir -p ctp-adapter/include/generated
java -Dsbe.target.language=Cpp \
  -Dsbe.target.namespace=quantlink_fin_sbe \
  -Dsbe.output.dir=ctp-adapter/include/generated \
  -jar "$SBE_JAR" "$SCHEMA"

echo "SBE codegen OK"
