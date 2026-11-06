#!/usr/bin/env bash
# Install JDK 25 + Gradle into .tools/ without Homebrew.
# Usage:
#   bash tools/install_toolchain.sh
#   source .tools/env.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS="$ROOT/.tools"
mkdir -p "$TOOLS"

ARCH="$(uname -m)"
case "$ARCH" in
  arm64|aarch64) JDK_ARCH="aarch64" ;;
  x86_64) JDK_ARCH="x64" ;;
  *) echo "unsupported arch: $ARCH"; exit 1 ;;
esac

JDK_DIR=$(find "$TOOLS" -maxdepth 1 -type d -name 'jdk-25*' | head -1 || true)
if [ -z "$JDK_DIR" ]; then
  echo "==> downloading Temurin JDK 25 ($JDK_ARCH)"
  curl --http1.1 -fL --retry 3 --connect-timeout 30 \
    -o "$TOOLS/jdk25.tar.gz" \
    "https://api.adoptium.net/v3/binary/latest/25/ga/mac/$JDK_ARCH/jdk/hotspot/normal/eclipse"
  tar -xzf "$TOOLS/jdk25.tar.gz" -C "$TOOLS"
  JDK_DIR=$(find "$TOOLS" -maxdepth 1 -type d -name 'jdk-25*' | head -1)
fi

GRADLE_DIR=$(find "$TOOLS" -maxdepth 1 -type d -name 'gradle-*' | head -1 || true)
if [ -z "$GRADLE_DIR" ]; then
  echo "==> downloading Gradle 9.8.2"
  curl --http1.1 -fL --retry 3 --connect-timeout 30 \
    -o "$TOOLS/gradle.zip" \
    "https://services.gradle.org/distributions/gradle-9.8.2-bin.zip"
  unzip -q "$TOOLS/gradle.zip" -d "$TOOLS"
  GRADLE_DIR=$(find "$TOOLS" -maxdepth 1 -type d -name 'gradle-*' | head -1)
fi

cat > "$TOOLS/env.sh" <<EOF
export JAVA_HOME="$JDK_DIR/Contents/Home"
export PATH="\$JAVA_HOME/bin:$GRADLE_DIR/bin:\$PATH"
EOF

echo "==> installed"
echo "JAVA_HOME=$JDK_DIR/Contents/Home"
echo "GRADLE=$GRADLE_DIR/bin/gradle"
echo
echo "Run: source .tools/env.sh"
