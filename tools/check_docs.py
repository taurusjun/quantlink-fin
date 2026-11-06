#!/usr/bin/env python3
"""Check relative Markdown links under docs/ and README.md."""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LINK_RE = re.compile(r"\[[^\]]*\]\(([^)]+)\)")


def iter_markdown():
    yield ROOT / "README.md"
    for path in sorted((ROOT / "docs").rglob("*.md")):
        yield path


def check_file(path: Path):
    broken = []
    text = path.read_text(encoding="utf-8")
    for raw in LINK_RE.findall(text):
        target = raw.strip()
        if not target or target.startswith(("#", "http://", "https://", "mailto:")):
            continue
        target = target.split("#", 1)[0].split("?", 1)[0]
        resolved = (path.parent / target).resolve()
        if not resolved.exists():
            broken.append((raw, resolved.relative_to(ROOT)))
    return broken


def main() -> int:
    total = 0
    failures = []
    for path in iter_markdown():
        if not path.exists():
            continue
        total += 1
        for raw, resolved in check_file(path):
            failures.append((path.relative_to(ROOT), raw, resolved))
    if failures:
        print(f"broken links: {len(failures)}")
        for src, raw, resolved in failures:
            print(f"  {src}: {raw} -> {resolved}")
        return 1
    print(f"docs link check OK ({total} files)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
