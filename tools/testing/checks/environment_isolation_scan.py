#!/usr/bin/env python3
"""Fail if production code/templates contain shared flat deployment paths or DB names."""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
TARGETS = [
    *sorted((ROOT / "backend").glob("**/src/main/**/*.java")),
    *sorted((ROOT / "backend").glob("**/src/main/resources/**/*")),
    *sorted((ROOT / "ctp-adapter/src").rglob("*")),
    *sorted((ROOT / "deploy").rglob("*")),
    *sorted((ROOT / "tools").rglob("*")),
]
TEXT_SUFFIXES = {
    ".java", ".cpp", ".h", ".c", ".hpp", ".sh", ".py", ".service", ".timer",
    ".conf", ".cron", ".example", ".properties", ".yml", ".yaml", ".xml",
    ".sql", ".ps1", ".bat", ".env", ".txt",
}
WHITELIST = {
    ROOT / "backend/shared/config/src/main/java/com/quantlink/fin/config/DeployEnvironment.java",
    ROOT / "deploy/qf-env.sh",
    ROOT / "tools/testing/checks/environment_isolation_scan.py",
    ROOT / "tools/ops/delete-deployment-env.sh",
}
IGNORE_PARTS = {"build", "bin", "target", "__pycache__", "node_modules", ".git", "test", "tests", "testing"}

PATH_RE = re.compile(r"/(?:etc|var/lib|var/log|var/backups|opt)/quantlink-fin(?!/(?:shadow|prod)(?![A-Za-z0-9_.-])|/\$[A-Za-z_]|/\$\{|/__QF_DEPLOY_ENV__|/\{)(?![A-Za-z0-9_.-])")
DB_RE = re.compile(r"(?<![A-Za-z0-9_])quantlink_fin(?![A-Za-z0-9_])")


def should_scan(path: Path) -> bool:
    if path in WHITELIST:
        return False
    if any(part in IGNORE_PARTS for part in path.relative_to(ROOT).parts):
        return False
    if path.name == "environment-isolation-scripts-test.sh":
        return False
    if path.name.endswith(".md"):
        return False
    if path.suffix:
        return path.suffix in TEXT_SUFFIXES
    return path.name in {"quantlink-fin-shadow.cron"}


def main() -> int:
    violations: list[str] = []
    for path in sorted(set(TARGETS)):
        if not path.is_file() or not should_scan(path):
            continue
        try:
            lines = path.read_text(errors="ignore").splitlines()
        except OSError:
            continue
        for number, line in enumerate(lines, 1):
            if PATH_RE.search(line):
                violations.append(f"{path.relative_to(ROOT)}:{number}: shared flat deployment path: {line.strip()[:160]}")
            if path.suffix in {".java", ".yaml", ".yml", ".properties", ".env", ".example", ".sql", ".py", ".sh", ".cron", ".conf", ".service"}:
                if DB_RE.search(line) and "quantlink_fin_" not in line:
                    violations.append(f"{path.relative_to(ROOT)}:{number}: shared flat database name: {line.strip()[:160]}")
    for violation in violations:
        print(violation)
    if violations:
        print(f"environment isolation scan failed: {len(violations)} violation(s)", file=sys.stderr)
        return 1
    print("environment isolation scan OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
