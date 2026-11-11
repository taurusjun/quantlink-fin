#!/usr/bin/env python3
"""把 docs/testing/last-run.json 渲染成用例视图。

用途：核对覆盖矩阵的「最近结果」列与最近一次 run-regression.sh 是否一致。
用例状态沿用 run-regression.sh 的块级聚合（同块内最差状态），
命令级明细用 --commands 展开。

用法
  python3 tools/testing/last_run_report.py
  python3 tools/testing/last_run_report.py --block B6
  python3 tools/testing/last_run_report.py --commands
  python3 tools/testing/last_run_report.py --json
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT = ROOT / "docs" / "testing" / "last-run.json"


def main(argv=None):
    parser = argparse.ArgumentParser(description="渲染 last-run.json")
    parser.add_argument("--file", default=str(DEFAULT))
    parser.add_argument("--block", action="append", metavar="ID")
    parser.add_argument("--commands", action="store_true", help="展开命令级明细")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)

    path = Path(args.file)
    if not path.is_file():
        sys.exit("找不到 %s；先跑 tools/testing/run-regression.sh" % path)
    data = json.loads(path.read_text(encoding="utf-8"))

    wanted = {b.upper() for b in args.block} if args.block else None
    cases = [c for c in data.get("cases", [])
             if not wanted or c["block"].upper() in wanted]
    commands = [c for c in data.get("commands", [])
                if not wanted or c["block"].upper() in wanted]

    if args.json:
        print(json.dumps({"summary": data.get("summary"),
                          "generatedAt": data.get("generatedAt"),
                          "cases": cases, "commands": commands},
                         ensure_ascii=False, indent=2))
        return 0

    print("last-run: %s  (generatedAt=%s, dryRun=%s)" % (
        path, data.get("generatedAt") or "-", data.get("dryRun")))
    print("summary: %s" % json.dumps(data.get("summary"), ensure_ascii=False))
    print()

    blocks = {b["id"]: b for b in data.get("blocks", [])}
    print("%-9s %-6s %-8s %s" % ("CASE", "BLOCK", "STATUS", "BLOCK_STATUS"))
    for case in cases:
        block = blocks.get(case["block"], {})
        print("%-9s %-6s %-8s %s" % (
            case["caseId"], case["block"], case["status"],
            block.get("status", "-")))

    if args.commands:
        print()
        print("%-5s %-8s %-6s %s" % ("BLOCK", "STATUS", "EXIT", "RUN"))
        for cmd in commands:
            print("%-5s %-8s %-6s %s" % (
                cmd["block"], cmd["status"], cmd["exitCode"], cmd["run"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
