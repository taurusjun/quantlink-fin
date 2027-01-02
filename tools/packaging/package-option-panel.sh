#!/usr/bin/env bash
# Builds one deployable bundle of the option panel.
#
# The panel is developed on a workstation and deployed as artifacts: the
# control plane jar, the runner distribution (which contains the panel), and the
# static frontend. Nothing on the target host needs Gradle or Node.
#
# Usage:
#   tools/release/package-option-panel.sh [--skip-build]
#
# Output: var/release/quantlink-panel-<version>.tar.gz
#
# The bundle deliberately contains no secrets: the environment files under
# /etc/quantlink-fin/shadow are created on the host from the *.example templates, and
# the CTP password stays in the host's encrypted store.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SKIP_BUILD=0
[ "${1:-}" = "--skip-build" ] && SKIP_BUILD=1

VERSION="$(git -C "$ROOT" describe --always --dirty 2>/dev/null || date +%Y%m%d%H%M)"
STAGE="$ROOT/var/release/quantlink-panel-$VERSION"
OUT="$ROOT/var/release/quantlink-panel-$VERSION.tar.gz"

if [ "$SKIP_BUILD" = 0 ]; then
  echo "[package] building JVM artifacts"
  ( cd "$ROOT" && ./gradlew :backend:control-plane:bootJar :backend:runtime-runner:installDist --offline -q )
  echo "[package] building the frontend"
  ( cd "$ROOT/web" && npx vite build >/dev/null )
fi

rm -rf "$STAGE"
mkdir -p "$STAGE"/{control-plane,runtime-runner,web,deploy,docs}

cp "$ROOT/backend/control-plane/build/libs/"control-plane-*-SNAPSHOT.jar "$STAGE/control-plane/"
cp -r "$ROOT/backend/runtime-runner/build/install/runtime-runner/." "$STAGE/runtime-runner/"
cp -r "$ROOT/web/dist/." "$STAGE/web/"

# Deployment inputs: launchers, the session scheduler, env templates and the runbooks the
# operator needs while standing in front of the host.
cp "$ROOT/deploy/qf-env.sh" "$ROOT/deploy/shared/run-option-panel.sh" "$ROOT/deploy/shared/run-centre-service.sh" "$ROOT/deploy/shared/option-panel-session.sh" \
   "$ROOT/deploy/shared/quantlink-fin-fee-refresh.sh" "$ROOT/deploy/shared/quantlink-fin-trading-start.sh" \
   "$ROOT/deploy/shadow/env/control.env.example" "$ROOT/deploy/shadow/env/panel.env.example" \
   "$ROOT/deploy/shadow/nginx/nginx-quantlink-fin-shadow.conf" "$STAGE/deploy/"
cp -r "$ROOT/deploy/shadow/cron" "$STAGE/deploy/"
cp "$ROOT/docs/runbooks/deployment-config.md" \
   "$ROOT/docs/runbooks/option-panel-190-deployment.md" \
   "$ROOT/docs/runbooks/control-plane-243.md" \
   "$ROOT/docs/architecture/30-即时C曲线拟合.md" "$STAGE/docs/"
cp -r "$ROOT/tools/market-data" "$STAGE/tools" 2>/dev/null || true

cat > "$STAGE/DEPLOY.md" <<'TXT'
# 期权面板部署包

1. 控制面：`java -jar control-plane/control-plane-*.jar`，环境变量见 `deploy/shadow/env/control.env.example`。
2. 中枢服务与面板：`QF_PANEL_LIBS=$PWD/runtime-runner/lib/*` 后先 `deploy/shared/run-centre-service.sh <env>`，
   再 `deploy/shared/run-option-panel.sh <env>`（同一个 env 文件）；按交易时段启停两者用 `deploy/shared/option-panel-session.sh` 配 cron（不要 systemd）：`deploy/shadow/cron/quantlink-fin-shadow.cron` 装到 `/etc/cron.d/quantlink-fin-shadow`，见 `docs/deployment-config.md` §3。
3. 前端：把 `web/` 的内容放到 nginx 的 root，`deploy/shadow/nginx/nginx-quantlink-fin-shadow.conf` 已含
   `/api`、`/ws` 反代与 SPA fallback。
4. 本包不含任何密钥；环境文件在主机上用 `*.example` 生成。
TXT

tar -C "$ROOT/var/release" -czf "$OUT" "quantlink-panel-$VERSION"
rm -rf "$STAGE"
echo "[package] $OUT"
du -h "$OUT" | cut -f1 | sed 's/^/[package] size /'
