#!/usr/bin/env python3
"""Static checks for the fin JSONL logging contract."""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CLI_ALLOWLIST = {
    "OrsBench.java",
    "ReplayCli.java",
    "AeronEchoCli.java",
    "ConfigCheck.java",
    "SyntheticChainCli.java",
    "CenterWarmupMain.java",
    "PanelStressMain.java",
    "ChainContractsMain.java",
    "VolRevReplayMain.java",
    "ArchiveReplaySpike.java",
    "ArchiveToEngineSpike.java",
}

errors: list[str] = []


def strip_string_literals(text: str) -> str:
    out = []
    i = 0
    while i < len(text):
        if text.startswith('"""', i):
            end = text.find('"""', i + 3)
            if end == -1:
                out.append(" ")
                break
            out.append(" ")
            i = end + 3
            continue
        ch = text[i]
        if ch in ('"', "'"):
            quote = ch
            out.append(" ")
            i += 1
            while i < len(text):
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == quote:
                    i += 1
                    break
                i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def java_log_calls(text: str):
    for match in re.finditer(r"\blog\.(trace|debug|info|warn|error)\s*\(", text):
        start = match.start()
        i = match.end()
        depth = 1
        while i < len(text) and depth > 0:
            if text.startswith('"""', i):
                end = text.find('"""', i + 3)
                i = len(text) if end == -1 else end + 3
                continue
            ch = text[i]
            if ch in ('"', "'"):
                quote = ch
                i += 1
                while i < len(text):
                    if text[i] == "\\":
                        i += 2
                        continue
                    if text[i] == quote:
                        i += 1
                        break
                    i += 1
                continue
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
            i += 1
        if depth == 0:
            yield start, text[start:i]


def check_java() -> None:
    for path in sorted((ROOT / "backend").rglob("*.java")):
        rel = path.relative_to(ROOT).as_posix()
        if "/src/main/" not in f"/{rel}" or "/build/" in rel or "/bin/" in rel:
            continue
        text = path.read_text()
        is_cli = path.name in CLI_ALLOWLIST
        if not is_cli:
            for lineno, line in enumerate(text.splitlines(), 1):
                if re.search(r"\bSystem\.(out|err)\.", line):
                    errors.append(f"{rel}:{lineno}: non-CLI System.out/System.err")
        for lineno, line in enumerate(text.splitlines(), 1):
            if "printStackTrace" in line:
                errors.append(f"{rel}:{lineno}: printStackTrace")
        for start, call in java_log_calls(text):
            lineno = text.count("\n", 0, start) + 1
            if ("QuantLinkLog.event" not in call and "OrderLog.event" not in call
                    and "orderEvent(" not in call):
                errors.append(f"{rel}:{lineno}: logger call without structured event")
            if "+" in strip_string_literals(call):
                errors.append(f"{rel}:{lineno}: string concatenation in logger call")


def check_cpp() -> None:
    for path in sorted((ROOT / "ctp-adapter" / "src").glob("*")):
        if not path.is_file() or path.name == "ctp_log.h":
            continue
        rel = path.relative_to(ROOT).as_posix()
        for lineno, line in enumerate(path.read_text().splitlines(), 1):
            if not re.search(r"\b(std::cout|std::cerr|printf|fprintf|puts)\b", line):
                continue
            if '"usage:' in line:
                continue
            errors.append(f"{rel}:{lineno}: C++ stdout/stderr log output")


def main() -> int:
    check_java()
    check_cpp()
    if errors:
        for error in errors:
            print(error)
        print(f"logging scan failed: {len(errors)} issue(s)")
        return 1
    print("logging scan OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
