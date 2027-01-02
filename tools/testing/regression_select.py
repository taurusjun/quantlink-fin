#!/usr/bin/env python3
"""按功能块选择回归用例。

读取 docs/testing/e2e-regression-map.yaml，输入“改了哪些文件 / 哪个功能块”，
输出命中的功能块、用例 ID、按顺序要执行的命令、是否需要契约库。

用法
  python3 tools/testing/regression_select.py --changed a.java web/src/App.tsx
  python3 tools/testing/regression_select.py --git-diff origin/main
  python3 tools/testing/regression_select.py --block B6
  python3 tools/testing/regression_select.py --list
  python3 tools/testing/regression_select.py --changed backend/x.java --json

纯标准库实现，不依赖 PyYAML。YAML 解析器只覆盖本仓库回归映射使用的子集：
映射、序列、内联列表、引号字符串、布尔、整数、块标量（|）。
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAP_PATH = ROOT / "docs" / "testing" / "e2e-regression-map.yaml"


# --------------------------------------------------------------------------- #
# 最小 YAML 子集解析
# --------------------------------------------------------------------------- #

def _strip_comment(line: str) -> str:
    quote = None
    for i, ch in enumerate(line):
        if quote:
            if ch == quote:
                quote = None
        elif ch in "\"'":
            quote = ch
        elif ch == "#" and (i == 0 or line[i - 1] in " \t"):
            return line[:i]
    return line


def _scalar(text: str):
    text = text.strip()
    if text == "":
        return None
    if text.startswith("[") and text.endswith("]"):
        inner = text[1:-1].strip()
        if not inner:
            return []
        return [_scalar(part) for part in inner.split(",")]
    if len(text) >= 2 and text[0] == text[-1] and text[0] in "\"'":
        return text[1:-1]
    low = text.lower()
    if low in ("true", "yes"):
        return True
    if low in ("false", "no"):
        return False
    if low in ("null", "~"):
        return None
    try:
        return int(text)
    except ValueError:
        pass
    try:
        return float(text)
    except ValueError:
        pass
    return text


def _lines(text: str):
    out = []
    for raw in text.splitlines():
        if not raw.strip():
            continue
        stripped = _strip_comment(raw).rstrip()
        if not stripped.strip():
            continue
        indent = len(stripped) - len(stripped.lstrip(" "))
        out.append((indent, stripped.strip()))
    return out


def _parse_seq(lines, i, indent):
    out = []
    while i < len(lines) and lines[i][0] == indent and lines[i][1].startswith("- "):
        rest = lines[i][1][2:].strip()
        if ":" in rest and not rest.startswith(("'", '"')) and not rest.endswith("/**"):
            sub = [(indent + 2, rest)]
            j = i + 1
            while j < len(lines) and lines[j][0] > indent:
                sub.append(lines[j])
                j += 1
            value, _ = _parse_map(sub, 0, indent + 2)
            out.append(value)
            i = j
        else:
            out.append(_scalar(rest))
            i += 1
    return out, i


def _parse_map(lines, i, indent):
    out = {}
    while i < len(lines) and lines[i][0] == indent:
        text = lines[i][1]
        if text.startswith("- "):
            break
        key, sep, raw = text.partition(":")
        if not sep:
            raise ValueError("无法解析的 YAML 行: " + text)
        key = key.strip()
        raw = raw.strip()
        if raw in ("|", ">"):
            j = i + 1
            buf = []
            while j < len(lines) and lines[j][0] > indent:
                buf.append(lines[j][1])
                j += 1
            out[key] = "\n".join(buf).strip()
            i = j
        elif raw == "":
            j = i + 1
            if j < len(lines) and lines[j][0] > indent:
                child_indent = lines[j][0]
                if lines[j][1].startswith("- "):
                    child, i = _parse_seq(lines, j, child_indent)
                else:
                    child, i = _parse_map(lines, j, child_indent)
                out[key] = child
            else:
                out[key] = None
                i = j
        else:
            out[key] = _scalar(raw)
            i += 1
    return out, i


def parse_yaml(text: str):
    lines = _lines(text)
    if not lines:
        return {}
    value, _ = _parse_map(lines, 0, lines[0][0])
    return value


def load_map():
    if not MAP_PATH.is_file():
        sys.exit("找不到回归映射: %s" % MAP_PATH)
    data = parse_yaml(MAP_PATH.read_text(encoding="utf-8"))
    blocks = data.get("blocks") or []
    for block in blocks:
        block.setdefault("paths", [])
        block.setdefault("cases", [])
        block.setdefault("commands", [])
        block.setdefault("env", [])
        block.setdefault("destructive", False)
        block.setdefault("needs_db", False)
        for cmd in block["commands"]:
            cmd.setdefault("requires", [])
            cmd.setdefault("destructive", block["destructive"])
    return data


# --------------------------------------------------------------------------- #
# glob 匹配
# --------------------------------------------------------------------------- #

def glob_to_regex(pattern: str) -> re.Pattern:
    out = []
    i = 0
    n = len(pattern)
    while i < n:
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile("^" + "".join(out) + "$")


def normalise(path: str) -> str:
    path = path.strip().replace("\\", "/")
    while path.startswith("./"):
        path = path[2:]
    return path


def git_changed(ref: str):
    for args in (["git", "diff", "--name-only", ref],
                 ["git", "diff", "--name-only", ref + "...HEAD"]):
        proc = subprocess.run(args, cwd=str(ROOT), capture_output=True, text=True)
        if proc.returncode == 0:
            return [line for line in proc.stdout.splitlines() if line.strip()]
        last = proc.stderr.strip()
    sys.exit("git diff 失败: %s" % last)


# --------------------------------------------------------------------------- #
# 选择
# --------------------------------------------------------------------------- #

def select(changed, block_ids):
    data = load_map()
    blocks = data.get("blocks") or []
    if block_ids:
        wanted = {b.upper() for b in block_ids}
        blocks = [b for b in blocks if str(b.get("id", "")).upper() in wanted]
        missing = wanted - {str(b.get("id", "")).upper() for b in blocks}
        if missing:
            sys.exit("未知功能块: %s" % ", ".join(sorted(missing)))

    hits = []
    changed = [normalise(p) for p in changed]
    for block in blocks:
        matched = []
        for pattern in block["paths"]:
            regex = glob_to_regex(normalise(str(pattern)))
            for path in changed:
                if regex.match(path):
                    matched.append(path)
        if matched or not changed:
            hits.append({"block": block, "matched": sorted(set(matched))})

    cases = []
    commands = []
    seen_runs = {}
    for hit in hits:
        for case in hit["block"]["cases"]:
            if case not in cases:
                cases.append(case)
        for cmd in hit["block"]["commands"]:
            run = str(cmd.get("run", "")).strip()
            if not run:
                continue
            if run in seen_runs:
                existing = seen_runs[run]
                for env in cmd.get("requires", []):
                    if env not in existing["requires"]:
                        existing["requires"].append(env)
                continue
            entry = {
                "block": hit["block"]["id"],
                "name": cmd.get("name", run),
                "kind": cmd.get("kind", "shell"),
                "run": run,
                "requires": list(cmd.get("requires", [])),
                "destructive": bool(cmd.get("destructive", False)),
            }
            seen_runs[run] = entry
            commands.append(entry)

    needs_db = any(bool(hit["block"].get("needs_db")) for hit in hits) or any(
        "QF_IT_DB_URL" in cmd["requires"] for cmd in commands)
    destructive = any(cmd["destructive"] for cmd in commands)
    return {
        "changed": changed,
        "blocks": [
            {
                "id": hit["block"]["id"],
                "name": hit["block"].get("name", ""),
                "matchedPaths": hit["matched"],
                "destructive": bool(hit["block"].get("destructive", False)),
                "needsDb": bool(hit["block"].get("needs_db", False)),
                "notes": hit["block"].get("notes", ""),
            }
            for hit in hits
        ],
        "cases": cases,
        "commands": commands,
        "needsContractDb": needs_db,
        "destructive": destructive,
        "contractDb": {
            "name": (data.get("defaults") or {}).get("contract_db", "quantlink_fin_test_config"),
            "prepare": (data.get("defaults") or {}).get(
                "prepare_contract_db", "tools/testing/prepare-contract-db.sh"),
        },
    }


def print_plan(plan, as_json):
    if as_json:
        print(json.dumps(plan, ensure_ascii=False, indent=2))
        return
    if plan["changed"]:
        print("变更文件 %d 个" % len(plan["changed"]))
        for path in plan["changed"]:
            print("  - %s" % path)
        print()
    if not plan["blocks"]:
        print("未命中任何功能块。")
        print("提示：确认路径是否在 docs/testing/e2e-regression-map.yaml 的 paths 内；"
              "新增目录需要同步映射。")
        return
    print("命中功能块")
    for block in plan["blocks"]:
        print("  %-4s %s" % (block["id"], block["name"]))
        for path in block["matchedPaths"]:
            print("        <- %s" % path)
    print()
    print("用例（%d）" % len(plan["cases"]))
    for case in plan["cases"]:
        print("  %s" % case)
    print()
    print("执行计划（按顺序，%d 条）" % len(plan["commands"]))
    missing_env = []
    for index, cmd in enumerate(plan["commands"], 1):
        lacks = [env for env in cmd["requires"] if not os.environ.get(env)]
        if lacks:
            missing_env.extend(lacks)
        flag = "DESTRUCTIVE" if cmd["destructive"] else "safe"
        print("  %d. [%s][%s] %s" % (index, cmd["kind"], flag, cmd["run"]))
        print("     %s" % cmd["name"])
        if cmd["requires"]:
            state = "缺失 " + ", ".join(lacks) if lacks else "已设置"
            print("     env: %s (%s)" % (", ".join(cmd["requires"]), state))
    print()
    if plan["needsContractDb"]:
        db = plan["contractDb"]
        print("契约库：需要")
        print("  bash %s %s" % (db["prepare"], db["name"]))
        print("  export QF_IT_DB_URL=jdbc:postgresql://127.0.0.1:5432/%s" % db["name"])
        print("  export QF_IT_DB_USER=$(whoami) QF_IT_DB_PASSWORD=")
    else:
        print("契约库：不需要")
    if plan["destructive"]:
        print("破坏性：有，run-regression.sh 需要显式 --yes")
    else:
        print("破坏性：无")
    if missing_env:
        print("缺失环境变量：%s" % ", ".join(sorted(set(missing_env))))
    print()
    print("执行：bash tools/testing/run-regression.sh --changed <同上路径>"
          + (" --yes" if plan["destructive"] else ""))


def list_blocks():
    data = load_map()
    rows = data.get("blocks") or []
    print("%-4s %-6s %-5s %-5s %s" % ("ID", "CASES", "CMDS", "DB", "名称"))
    for block in rows:
        print("%-4s %-6d %-5d %-5s %s" % (
            block["id"],
            len(block["cases"]),
            len(block["commands"]),
            "yes" if block.get("needs_db") else "no",
            block.get("name", "")))
    unique_runs = {str(cmd.get("run", "")).strip()
                   for block in rows for cmd in block["commands"]
                   if str(cmd.get("run", "")).strip()}
    print()
    print("共 %d 个功能块，%d 条用例，%d 条命令（去重后 %d 条，跨块复用 %d 条）" % (
        len(rows),
        sum(len(b["cases"]) for b in rows),
        sum(len(b["commands"]) for b in rows),
        len(unique_runs),
        sum(len(b["commands"]) for b in rows) - len(unique_runs)))


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="按功能块选择回归用例（读取 docs/testing/e2e-regression-map.yaml）")
    parser.add_argument("--changed", nargs="+", metavar="PATH", help="变更文件路径")
    parser.add_argument("--git-diff", metavar="REF", help="用 git diff --name-only REF 取变更")
    parser.add_argument("--block", action="append", metavar="ID", help="按功能块选择，可重复")
    parser.add_argument("--all", action="store_true", help="选择全部功能块")
    parser.add_argument("--list", action="store_true", help="列出所有功能块")
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    args = parser.parse_args(argv)

    if args.list:
        list_blocks()
        return 0

    changed = list(args.changed or [])
    if args.git_diff:
        changed.extend(git_changed(args.git_diff))
    changed = [normalise(p) for p in dict.fromkeys(changed) if p.strip()]

    if not changed and not args.block and not args.all:
        parser.print_help()
        return 2

    plan = select(changed, args.block)
    print_plan(plan, args.json)
    return 0


if __name__ == "__main__":
    sys.exit(main())
