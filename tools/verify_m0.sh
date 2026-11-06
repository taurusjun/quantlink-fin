#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

fail=0
check() {
  local label="$1"
  shift
  if "$@" >/dev/null 2>&1; then
    echo "[OK]   $label"
  else
    echo "[FAIL] $label"
    fail=1
  fi
}

echo "== quantlink-fin M0 verification =="
check "docs link check" python3 tools/check_docs.py
check "README exists" test -f README.md
check "architecture doc" test -f docs/architecture/00-方案总览.md
check "milestones doc" test -f docs/01-里程碑与验收.md
check "testing strategy" test -f docs/testing/02-测试策略.md
check "visual spec" test -f docs/ui/03-视觉验收规范.md
check "P0 validation doc" test -f docs/validation/P0-技术验证.md
check "git workflow doc" test -f docs/workflow/04-Git工作流.md
check "task index" test -f docs/tasks/README.md
check "T-001 task doc" test -f docs/tasks/T-001-仓库与工程骨架.md
check "T-025 task doc" test -f docs/tasks/T-025-性能、稳定性与试点.md
check "gradle settings" test -f settings.gradle.kts
check "web package" test -f web/package.json
check "desktop package" test -f desktop/package.json
check "makefile" test -f Makefile

if [ "$fail" -ne 0 ]; then
  echo "M0 verification FAILED"
  exit 1
fi
echo "M0 verification OK"
