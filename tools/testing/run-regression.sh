#!/usr/bin/env bash
# 按功能块执行回归。
#
# 用法
#   bash tools/testing/run-regression.sh --changed <paths...>
#   bash tools/testing/run-regression.sh --git-diff origin/main
#   bash tools/testing/run-regression.sh --block B6
#   bash tools/testing/run-regression.sh --all --yes
#   bash tools/testing/run-regression.sh --block B6 --dry-run
#   bash tools/testing/run-regression.sh --list
#
# 规则
#   - destructive=true 的命令必须显式 --yes，否则 SKIP。
#   - 需要 QF_IT_DB_URL 的用例：未设置时打印建库命令并 SKIP。
#   - 需要 QF_BASE_URL / QF_WEB_URL 的用例：未设置或不可达时 SKIP 并说明。
#   - 退出码：0 全部通过或跳过；1 有失败；2 参数错误。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

SELECTOR="tools/testing/regression_select.py"
CONTRACT_DB="${QF_IT_DB_NAME:-quantlink_fin_test_config}"
PREPARE="tools/testing/prepare-contract-db.sh"

# Gradle 需要 JDK 17+。仓库自带 .tools/jdk-*，未显式设置 JAVA_HOME 时用它，
# 避免落到系统默认 JVM 11。
if [[ -z "${JAVA_HOME:-}" ]]; then
  for candidate in "$ROOT"/.tools/jdk-*; do
    if [[ -x "$candidate/Contents/Home/bin/java" ]]; then
      export JAVA_HOME="$candidate/Contents/Home"; break
    fi
    if [[ -x "$candidate/bin/java" ]]; then
      export JAVA_HOME="$candidate"; break
    fi
  done
fi
ASSUME_YES=0
DRY_RUN=0
SELECTOR_ARGS=()
LIST_ONLY=0

usage() {
  sed -n '2,20p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --changed)
      shift
      SELECTOR_ARGS+=(--changed)
      while [[ $# -gt 0 && "$1" != --* ]]; do
        SELECTOR_ARGS+=("$1"); shift
      done
      ;;
    --git-diff)
      SELECTOR_ARGS+=(--git-diff "${2:?--git-diff 需要 REF}"); shift 2 ;;
    --block)
      SELECTOR_ARGS+=(--block "${2:?--block 需要 ID}"); shift 2 ;;
    --all)
      SELECTOR_ARGS+=(--all); shift ;;
    --list)
      LIST_ONLY=1; shift ;;
    --yes|-y)
      ASSUME_YES=1; shift ;;
    --dry-run|-n)
      DRY_RUN=1; shift ;;
    -h|--help)
      usage; exit 0 ;;
    *)
      echo "未知参数: $1" >&2; usage >&2; exit 2 ;;
  esac
done

if [[ "$LIST_ONLY" -eq 1 ]]; then
  exec python3 "$SELECTOR" --list
fi

if [[ ${#SELECTOR_ARGS[@]} -eq 0 ]]; then
  echo "需要 --changed / --git-diff / --block / --all 之一" >&2
  usage >&2
  exit 2
fi

PLAN_FILE="$(mktemp -t qf-regression-plan.XXXXXX)"
trap 'rm -f "$PLAN_FILE"' EXIT

if ! python3 "$SELECTOR" "${SELECTOR_ARGS[@]}" --json >"$PLAN_FILE"; then
  echo "选择器执行失败" >&2
  exit 2
fi

# 把 JSON 计划摊平成可被 bash 读取的行：block|kind|destructive|requires|run|name
PLAN_ROWS="$(python3 - "$PLAN_FILE" <<'PY'
import json, sys
plan = json.load(open(sys.argv[1], encoding="utf-8"))
print("META\x1f%s\x1f%s" % (
    "1" if plan.get("needsContractDb") else "0",
    "1" if plan.get("destructive") else "0"))
for block in plan.get("blocks", []):
    print("BLOCK\x1f%s\x1f%s" % (block["id"], block["name"]))
for case in plan.get("cases", []):
    print("CASE\x1f%s" % case)
for cmd in plan.get("commands", []):
    print("CMD\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s" % (
        cmd["block"], cmd["kind"], "1" if cmd["destructive"] else "0",
        ",".join(cmd["requires"]), cmd["run"].replace("\x1f", " "),
        cmd.get("name", "")))
PY
)"

if [[ -z "$PLAN_ROWS" ]]; then
  echo "未命中任何功能块。" >&2
  exit 0
fi

echo "=================================================================="
echo "回归计划"
echo "=================================================================="
while IFS=$'\x1f' read -r tag a b c d e; do
  case "$tag" in
    BLOCK) echo "  功能块 $a  $b" ;;
    CASE)  echo "    用例 $a" ;;
  esac
done <<<"$PLAN_ROWS"
echo

NEEDS_DB=0
HAS_DESTRUCTIVE=0
while IFS=$'\x1f' read -r tag a b c d e; do
  [[ "$tag" == "META" ]] || continue
  NEEDS_DB="$a"
  HAS_DESTRUCTIVE="$b"
done <<<"$PLAN_ROWS"

if [[ "$NEEDS_DB" -eq 1 && -z "${QF_IT_DB_URL:-}" ]]; then
  echo "需要契约库（QF_IT_DB_URL 未设置）。建库："
  echo "  bash $PREPARE $CONTRACT_DB"
  echo "  export QF_IT_DB_URL=jdbc:postgresql://127.0.0.1:5432/$CONTRACT_DB"
  echo "  export QF_IT_DB_USER=\$(whoami) QF_IT_DB_PASSWORD="
  echo "相关用例将 SKIP。"
  echo
fi
if [[ "$HAS_DESTRUCTIVE" -eq 1 && "$ASSUME_YES" -eq 0 ]]; then
  echo "计划含破坏性用例（会写订单/持仓/策略）。加 --yes 才执行，本次全部 SKIP。"
  echo
fi

reachable() {
  local url="$1"
  [[ -n "$url" ]] || return 1
  local code
  code="$(curl -sk -m 6 -o /dev/null -w '%{http_code}' "${url%/}/api/v1/health" 2>/dev/null || true)"
  [[ "$code" == "200" ]]
}

PASS=0; FAIL=0; SKIP=0; NOT_RUN=0
FAILED_RUNS=()
INDEX=0
RESULTS_FILE="$(mktemp -t qf-regression-results.XXXXXX)"
trap 'rm -f "$PLAN_FILE" "$RESULTS_FILE"' EXIT

record() {  # block, kind, name, run, status, exitCode, note
  printf '%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\x1f%s\n' \
    "$1" "$2" "$3" "$4" "$5" "$6" "$7" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
    >>"$RESULTS_FILE"
}

while IFS=$'\x1f' read -r tag block kind destructive requires run name; do
  [[ "$tag" == "CMD" ]] || continue
  INDEX=$((INDEX + 1))
  echo "------------------------------------------------------------------"
  echo "[$INDEX] $block  $name"
  echo "      $run"
  echo "------------------------------------------------------------------"

  skip_reason=""
  if [[ "$destructive" -eq 1 && "$ASSUME_YES" -eq 0 ]]; then
    skip_reason="破坏性用例，需要 --yes"
  fi
  if [[ -z "$skip_reason" && "$requires" == *QF_IT_DB_URL* && -z "${QF_IT_DB_URL:-}" ]]; then
    skip_reason="缺少 QF_IT_DB_URL（先 bash ${PREPARE} ${CONTRACT_DB}）"
  fi
  if [[ -z "$skip_reason" && "$requires" == *QF_BASE_URL* && -z "${QF_BASE_URL:-}" ]]; then
    skip_reason="缺少 QF_BASE_URL（控制面地址）"
  fi
  if [[ -z "$skip_reason" && "$requires" == *QF_BASE_URL* ]] && ! reachable "${QF_BASE_URL:-}"; then
    skip_reason="QF_BASE_URL 不可达: ${QF_BASE_URL:-}"
  fi
  if [[ -z "$skip_reason" && "$requires" == *QF_WEB_URL* && -z "${QF_WEB_URL:-}" ]]; then
    skip_reason="缺少 QF_WEB_URL（Web 地址）"
  fi
  if [[ -z "$skip_reason" && "$requires" == *QF_WEB_URL* ]] && ! reachable "${QF_WEB_URL:-}"; then
    skip_reason="QF_WEB_URL 不可达: ${QF_WEB_URL:-}"
  fi

  if [[ -n "$skip_reason" ]]; then
    echo "SKIP  $skip_reason"
    SKIP=$((SKIP + 1))
    record "$block" "$kind" "$name" "$run" "SKIP" 0 "$skip_reason"
    echo
    continue
  fi

  if [[ "$DRY_RUN" -eq 1 ]]; then
    echo "DRY-RUN 未执行"
    NOT_RUN=$((NOT_RUN + 1))
    record "$block" "$kind" "$name" "$run" "NOT_RUN" 0 "dry-run"
    echo
    continue
  fi

  start=$SECONDS
  if bash -c "$run"; then
    echo "PASS  $((SECONDS - start))s"
    PASS=$((PASS + 1))
    record "$block" "$kind" "$name" "$run" "PASS" 0 ""
  else
    code=$?
    # Shared SHADOW hosts restart the control plane frequently. Retry once for
    # network-dependent suites; the write-path scripts are self-cleaning and use
    # unique ids, so a retry cannot duplicate data.
    if [[ "$code" -ne 3 && "$requires" == *QF_*URL* ]]; then
      echo "RETRY exit=${code}（网络/控制面抖动，重试一次）"
      if bash -c "$run"; then
        echo "PASS(after retry)  $((SECONDS - start))s"
        PASS=$((PASS + 1))
        record "$block" "$kind" "$name" "$run" "PASS" 0 "retry"
        echo
        continue
      else
        code=$?
      fi
    fi
    if [[ "$code" -eq 3 ]]; then
      echo "SKIP  脚本返回 3（不可达）"
      SKIP=$((SKIP + 1))
      record "$block" "$kind" "$name" "$run" "SKIP" 3 "脚本返回 3（不可达）"
    else
      echo "FAIL  exit=$code  $((SECONDS - start))s"
      FAIL=$((FAIL + 1))
      FAILED_RUNS+=("$block $name :: $run")
      record "$block" "$kind" "$name" "$run" "FAIL" "$code" ""
    fi
  fi
  echo
done <<<"$PLAN_ROWS"

echo "=================================================================="
echo "汇总：PASS=$PASS FAIL=$FAIL SKIP=$SKIP NOT_RUN=$NOT_RUN"
if [[ "$FAIL" -gt 0 ]]; then
  echo "失败项："
  for item in "${FAILED_RUNS[@]}"; do
    echo "  - $item"
  done
fi
echo "=================================================================="

# R2：机器可读的最近一次结果，文档的“最近结果”列以它为准。
LAST_RUN_PATH="${QF_LAST_RUN:-docs/testing/last-run.json}"
python3 - "$PLAN_FILE" "$RESULTS_FILE" "$LAST_RUN_PATH" "$DRY_RUN" "$ASSUME_YES" <<'PY'
import json
import sys

plan_path, results_path, out_path, dry_run, assume_yes = sys.argv[1:6]
plan = json.load(open(plan_path, encoding="utf-8"))

rows = []
with open(results_path, encoding="utf-8") as handle:
    for line in handle:
        line = line.rstrip("\n")
        if not line:
            continue
        parts = line.split("\x1f")
        if len(parts) < 8:
            parts += [""] * (8 - len(parts))
        block, kind, name, run, status, code, note, at = parts[:8]
        rows.append({
            "block": block, "kind": kind, "name": name, "run": run,
            "status": status, "exitCode": int(code or 0), "note": note, "at": at,
        })

PRIORITY = {"FAIL": 4, "SKIP": 3, "NOT_RUN": 2, "PASS": 1}


def worst(statuses):
    if not statuses:
        return "NOT_RUN"
    return max(statuses, key=lambda item: PRIORITY.get(item, 0))


by_block = {}
for row in rows:
    by_block.setdefault(row["block"], []).append(row)

blocks = []
for block in plan.get("blocks", []):
    block_id = block["id"]
    own = by_block.get(block_id, [])
    blocks.append({
        "id": block_id,
        "name": block.get("name", ""),
        "status": worst([row["status"] for row in own]),
        "commands": len(own),
    })

status_by_block = {block["id"]: block["status"] for block in blocks}
if dry_run == "1":
    # 演练什么都没跑，块与用例一律 NOT_RUN，避免把“计划过”读成“跑过”。
    for block in blocks:
        block["status"] = "NOT_RUN"
    status_by_block = {block["id"]: "NOT_RUN" for block in blocks}
cases = []
for case in plan.get("cases", []):
    # 用例 ID 形如 E2E-B6-001，第二段是块号
    parts = case.split("-")
    block_id = parts[1] if len(parts) >= 3 else ""
    cases.append({"caseId": case, "block": block_id,
                  "status": status_by_block.get(block_id, "NOT_RUN")})

payload = {
    "generatedAt": rows[-1]["at"] if rows else "",
    "dryRun": dry_run == "1",
    "assumeYes": assume_yes == "1",
    "summary": {
        "commands": len(rows),
        "PASS": sum(1 for row in rows if row["status"] == "PASS"),
        "FAIL": sum(1 for row in rows if row["status"] == "FAIL"),
        "SKIP": sum(1 for row in rows if row["status"] == "SKIP"),
        "NOT_RUN": sum(1 for row in rows if row["status"] == "NOT_RUN"),
    },
    "commands": rows,
    "blocks": blocks,
    "cases": cases,
}
with open(out_path, "w", encoding="utf-8") as handle:
    json.dump(payload, handle, ensure_ascii=False, indent=2)
    handle.write("\n")
print("last-run → %s（%d 条命令 / %d 条用例）" % (
    out_path, len(rows), len(cases)))
PY

[[ "$FAIL" -eq 0 ]]
