#!/usr/bin/env python3
"""Generate a deterministic indicator operator manifest.

The manifest is the single source for indicator_operator.code_hash /
schema_hash. It deliberately does not write the database; the generated SQL is
reviewed and applied by the control-plane bootstrap/migration step.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path


def canonical_json(value) -> str:
    # RFC 8785-style JCS for the subset used by operator schemas: sorted keys,
    # no insignificant whitespace, UTF-8. Reject NaN/Infinity.
    return json.dumps(
        value,
        sort_keys=True,
        separators=(",", ":"),
        ensure_ascii=False,
        allow_nan=False,
    )


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def file_digest(path: Path) -> str:
    return sha256_hex(path.read_bytes())


def code_hash(root: Path, files: list[Path]) -> tuple[str, list[dict]]:
    h = hashlib.sha256()
    entries: list[dict] = []
    for path in sorted(files, key=lambda p: str(p.relative_to(root))):
        rel = str(path.relative_to(root)).replace("\\", "/")
        data = path.read_bytes()
        digest = sha256_hex(data)
        h.update(rel.encode("utf-8"))
        h.update(b"\0")
        h.update(data)
        h.update(b"\0")
        entries.append({"path": rel, "sha256": digest, "bytes": len(data)})
    return h.hexdigest(), entries


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--code", required=True, help="operator code, e.g. EMA")
    ap.add_argument("--version", required=True, type=int)
    ap.add_argument("--schema", required=True, type=Path)
    ap.add_argument("--root", type=Path, default=Path("."))
    ap.add_argument("--code-file", action="append", default=[],
                    help="file relative to --root; repeatable")
    ap.add_argument("--code-dir", action="append", default=[],
                    help="directory relative to --root; all .java files included")
    ap.add_argument("--out", type=Path)
    ap.add_argument("--sql-out", type=Path)
    args = ap.parse_args()

    if args.version <= 0:
        raise SystemExit("version must be > 0")
    if not args.code.strip():
        raise SystemExit("code must not be empty")
    root = args.root.resolve()
    schema_path = args.schema if args.schema.is_absolute() else root / args.schema
    schema = json.loads(schema_path.read_text())
    schema_hash = sha256_hex(canonical_json(schema).encode("utf-8"))

    files: list[Path] = []
    for rel in args.code_file:
        path = (root / rel).resolve()
        if not path.is_file():
            raise SystemExit(f"code file not found: {rel}")
        files.append(path)
    for rel in args.code_dir:
        path = (root / rel).resolve()
        if not path.is_dir():
            raise SystemExit(f"code dir not found: {rel}")
        files.extend(sorted(path.rglob("*.java")))
    if not files:
        raise SystemExit("at least one --code-file or --code-dir is required")

    code_digest, entries = code_hash(root, files)
    manifest = {
        "manifestVersion": 1,
        "operator": {
            "code": args.code,
            "version": args.version,
            "schema": schema,
            "schemaHash": schema_hash,
            "codeHash": code_digest,
        },
        "codeFiles": entries,
    }
    operator_set_hash = sha256_hex(canonical_json([manifest["operator"]]).encode("utf-8"))
    manifest["operatorSetHash"] = operator_set_hash
    text = canonical_json(manifest) + "\n"
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text)
    else:
        sys.stdout.write(text)

    if args.sql_out:
        schema_json = canonical_json(schema).replace("'", "''")
        sql = (
            "INSERT INTO indicator_operator\n"
            "  (code, version, schema_json, schema_hash, code_hash, status)\n"
            "VALUES\n"
            f"  ('{args.code}', {args.version}, '{schema_json}'::jsonb,\n"
            f"   '{schema_hash}', '{code_digest}', 'ACTIVE')\n"
            "ON CONFLICT (code, version) DO UPDATE SET\n"
            "  schema_json = EXCLUDED.schema_json,\n"
            "  schema_hash = EXCLUDED.schema_hash,\n"
            "  code_hash = EXCLUDED.code_hash,\n"
            "  updated_at = now();\n"
        )
        args.sql_out.parent.mkdir(parents=True, exist_ok=True)
        args.sql_out.write_text(sql)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
