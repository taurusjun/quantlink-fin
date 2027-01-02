#!/usr/bin/env bash
# Publish a desktop artifact + latest.json to the update server.
# usage: publish.sh <version> <artifact> [host]
set -euo pipefail
VERSION="${1:?version required, e.g. 0.1.0}"
ARTIFACT="${2:?artifact path required}"
HOST="${3:-root@101.43.54.190}"
NAME="$(basename "$ARTIFACT")"
SHA="$(shasum -a 256 "$ARTIFACT" | awk '{print $1}')"

scp "$ARTIFACT" "$HOST:/opt/quantlink-fin/shadow/updates/releases/$NAME"
ssh "$HOST" "cat > /opt/quantlink-fin/shadow/updates/latest.json <<JSON
{
  \"version\": \"$VERSION\",
  \"file\": \"releases/$NAME\",
  \"sha256\": \"$SHA\",
  \"publishedAt\": \"$(date -u +%Y-%m-%dT%H:%M:%SZ)\"
}
JSON
chcon -t httpd_sys_content_t /opt/quantlink-fin/shadow/updates/latest.json 2>/dev/null || true
mkdir -p /opt/quantlink-fin/shadow/updates/history
cp /opt/quantlink-fin/shadow/updates/latest.json /opt/quantlink-fin/shadow/updates/history/$VERSION.json"
echo "published $VERSION -> https://$HOST:8443/latest.json"
