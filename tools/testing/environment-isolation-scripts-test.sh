#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HELPER="$ROOT/deploy/qf-env.sh"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/qf-env-scripts-test-XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

[[ -x "$HELPER" ]] || fail "missing executable $HELPER"

if env -u QF_DEPLOY_ENV "$HELPER" >"$TMP/missing.out" 2>&1; then
  fail "missing QF_DEPLOY_ENV must fail"
fi
grep -q "QF_DEPLOY_ENV" "$TMP/missing.out" || fail "missing env error should name QF_DEPLOY_ENV"

out="$(env -u QF_CONFIG_ROOT -u QF_DATA_ROOT -u QF_LOG_ROOT -u QF_OPT_ROOT -u QF_BACKUP_ROOT "$HELPER" --env shadow)"
grep -q "QF_CONFIG_ROOT=/etc/quantlink-fin/shadow" <<<"$out" || fail "shadow config root"
grep -q "QF_DATA_ROOT=/var/lib/quantlink-fin/shadow" <<<"$out" || fail "shadow data root"
grep -q "QF_LOG_ROOT=/var/log/quantlink-fin/shadow" <<<"$out" || fail "shadow log root"
grep -q "QF_OPT_ROOT=/opt/quantlink-fin/shadow" <<<"$out" || fail "shadow opt root"
grep -q "QF_BACKUP_ROOT=/var/backups/quantlink-fin/shadow" <<<"$out" || fail "shadow backup root"

out="$(env -u QF_CONFIG_ROOT -u QF_DATA_ROOT -u QF_LOG_ROOT -u QF_OPT_ROOT -u QF_BACKUP_ROOT "$HELPER" --env prod)"
grep -q "QF_CONFIG_ROOT=/etc/quantlink-fin/prod" <<<"$out" || fail "prod config root"
grep -q "QF_DATA_ROOT=/var/lib/quantlink-fin/prod" <<<"$out" || fail "prod data root"

if "$HELPER" --env staging >/dev/null 2>&1; then
  fail "unknown env must fail"
fi
if QF_DEPLOY_ENV=shadow QF_CONFIG_ROOT=/etc/quantlink-fin/prod "$HELPER" >/dev/null 2>&1; then
  fail "cross-env root override must fail"
fi
if QF_DEPLOY_ENV=shadow QF_CONFIG_ROOT="/etc/quantlink-fin/shadow/../shadow" "$HELPER" >/dev/null 2>&1; then
  fail "path traversal must fail"
fi
if "$HELPER" --env test >/dev/null 2>&1; then
  fail "test env without explicit roots must fail"
fi

out="$(QF_CONFIG_ROOT="$TMP/etc" QF_DATA_ROOT="$TMP/lib" QF_LOG_ROOT="$TMP/log" QF_OPT_ROOT="$TMP/opt" QF_BACKUP_ROOT="$TMP/backup" "$HELPER" --env test)"
grep -q "QF_CONFIG_ROOT=$TMP/etc" <<<"$out" || fail "test config root"
if QF_CONFIG_ROOT=/etc/quantlink-fin/shadow QF_DATA_ROOT="$TMP/lib" QF_LOG_ROOT="$TMP/log" QF_OPT_ROOT="$TMP/opt" QF_BACKUP_ROOT="$TMP/backup" "$HELPER" --env test >/dev/null 2>&1; then
  fail "test env must reject production roots"
fi

python3 "$ROOT/tools/testing/checks/environment_isolation_scan.py" >/dev/null
echo "environment isolation scripts tests OK"
