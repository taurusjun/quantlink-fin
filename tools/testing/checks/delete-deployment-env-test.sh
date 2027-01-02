#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
SCRIPT="$ROOT/tools/ops/delete-deployment-env.sh"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/qf-delete-env-test-XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
PREFIX="$TMP/root"
fail() { echo "FAIL: $*" >&2; exit 1; }

[[ -x "$SCRIPT" ]] || fail "missing executable $SCRIPT"

# shadow resources
mkdir -p "$PREFIX/etc/quantlink-fin/shadow/secrets" \
  "$PREFIX/var/lib/quantlink-fin/shadow/state" \
  "$PREFIX/var/log/quantlink-fin/shadow" \
  "$PREFIX/opt/quantlink-fin/shadow/bin" \
  "$PREFIX/var/backups/quantlink-fin/shadow" \
  "$PREFIX/etc/systemd/system" \
  "$PREFIX/etc/cron.d" \
  "$PREFIX/etc/nginx/conf.d"
touch "$PREFIX/etc/quantlink-fin/shadow/control.env" \
  "$PREFIX/var/lib/quantlink-fin/shadow/state.db" \
  "$PREFIX/var/log/quantlink-fin/shadow/control.log" \
  "$PREFIX/opt/quantlink-fin/shadow/bin/app" \
  "$PREFIX/var/backups/quantlink-fin/shadow/db.dump" \
  "$PREFIX/etc/systemd/system/quantlink-fin-shadow-control.service" \
  "$PREFIX/etc/systemd/system/quantlink-fin-shadow-control.timer" \
  "$PREFIX/etc/cron.d/quantlink-fin-shadow" \
  "$PREFIX/etc/nginx/conf.d/quantlink-fin-shadow-panel-local.conf" \
  "$PREFIX/etc/nginx/conf.d/quantlink-fin-shadow-api.conf"

# prod sentinels and shared parent sentinels
PROD_FILES=(
  "$PREFIX/etc/quantlink-fin/prod/control.env"
  "$PREFIX/var/lib/quantlink-fin/prod/state.db"
  "$PREFIX/var/log/quantlink-fin/prod/control.log"
  "$PREFIX/opt/quantlink-fin/prod/bin/app"
  "$PREFIX/var/backups/quantlink-fin/prod/db.dump"
  "$PREFIX/etc/systemd/system/quantlink-fin-prod-control.service"
  "$PREFIX/etc/systemd/system/quantlink-fin-prod-control.timer"
  "$PREFIX/etc/cron.d/quantlink-fin-prod"
  "$PREFIX/etc/nginx/conf.d/quantlink-fin-prod-panel-local.conf"
)
for f in "${PROD_FILES[@]}"; do mkdir -p "$(dirname "$f")"; echo keep > "$f"; done
echo keep > "$PREFIX/var/lib/quantlink-fin/shared-parent-sentinel"
echo keep > "$PREFIX/etc/systemd/system/unrelated.service"

# root prefix "/" must be refused and never treated as real-host mode
if "$SCRIPT" --env shadow --root-prefix / --dry-run >"$TMP/root-prefix.out" 2>&1; then
  fail "--root-prefix / must be refused"
fi

# prod deletion is refused by default
if "$SCRIPT" --env prod --root-prefix "$PREFIX" >"$TMP/prod.out" 2>&1; then
  fail "prod deletion must be refused without explicit force"
fi
grep -q "prod" "$TMP/prod.out" || fail "prod refusal should mention prod"

# dry-run lists only shadow, deletes nothing
out="$("$SCRIPT" --env shadow --root-prefix "$PREFIX" --dry-run)"
grep -q "etc/quantlink-fin/shadow" <<<"$out" || fail "dry-run missing shadow config"
grep -q "etc/cron.d/quantlink-fin-shadow" <<<"$out" || fail "dry-run missing shadow cron"
grep -q "quantlink_fin_shadow" <<<"$out" || fail "dry-run missing shadow database"
if grep -q "/prod\|quantlink_fin_prod\|quantlink-fin-prod" <<<"$out"; then
  fail "dry-run must not list prod resources"
fi
[[ -f "$PREFIX/etc/quantlink-fin/shadow/control.env" ]] || fail "dry-run deleted shadow file"
[[ -f "$PREFIX/etc/quantlink-fin/prod/control.env" ]] || fail "dry-run deleted prod file"

# symlink inside shadow tree aborts before any deletion
ln -s "$PREFIX/etc/quantlink-fin/prod" "$PREFIX/var/lib/quantlink-fin/shadow/link-to-prod"
if "$SCRIPT" --env shadow --root-prefix "$PREFIX" >"$TMP/symlink.out" 2>&1; then
  fail "symlink in shadow tree must abort deletion"
fi
grep -qi "symlink" "$TMP/symlink.out" || fail "symlink failure should explain guard"
[[ -f "$PREFIX/etc/quantlink-fin/shadow/control.env" ]] || fail "symlink guard must abort before deletion"
[[ -f "$PREFIX/etc/quantlink-fin/prod/control.env" ]] || fail "symlink guard damaged prod"
rm "$PREFIX/var/lib/quantlink-fin/shadow/link-to-prod"

# sandbox deletion removes shadow only
"$SCRIPT" --env shadow --root-prefix "$PREFIX" >"$TMP/delete.out"
for p in etc/quantlink-fin/shadow var/lib/quantlink-fin/shadow var/log/quantlink-fin/shadow opt/quantlink-fin/shadow var/backups/quantlink-fin/shadow; do
  [[ ! -e "$PREFIX/$p" ]] || fail "shadow path still exists: $p"
done
[[ ! -e "$PREFIX/etc/systemd/system/quantlink-fin-shadow-control.service" ]] || fail "shadow service not removed"
[[ ! -e "$PREFIX/etc/cron.d/quantlink-fin-shadow" ]] || fail "shadow cron not removed"
[[ ! -e "$PREFIX/etc/nginx/conf.d/quantlink-fin-shadow-panel-local.conf" ]] || fail "shadow nginx config not removed"
for f in "${PROD_FILES[@]}"; do
  [[ -f "$f" ]] || fail "prod sentinel missing: $f"
done
[[ -f "$PREFIX/var/lib/quantlink-fin/shared-parent-sentinel" ]] || fail "shared parent sentinel missing"
[[ -f "$PREFIX/etc/systemd/system/unrelated.service" ]] || fail "unrelated service missing"
echo "delete deployment env tests OK"
