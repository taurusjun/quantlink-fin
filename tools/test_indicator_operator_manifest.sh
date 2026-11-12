#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/code" "$TMP/schema"

cat > "$TMP/code/EmaOperator.java" <<'JAVA'
public final class EmaOperator {
    public int period() { return 13; }
}
JAVA
cat > "$TMP/schema/schema.json" <<'JSON'
{"type":"object","required":["period"],"properties":{"period":{"minimum":1,"type":"integer"}},"additionalProperties":false}
JSON
cat > "$TMP/schema/reordered.json" <<'JSON'
{"additionalProperties":false,"properties":{"period":{"type":"integer","minimum":1}},"required":["period"],"type":"object"}
JSON

run() {
  python3 "$ROOT/tools/indicator_operator_manifest.py" \
    --code EMA --version 1 \
    --schema "$1" --root "$TMP" \
    --code-file code/EmaOperator.java \
    --out "$2"
}

run "$TMP/schema/schema.json" "$TMP/one.json"
run "$TMP/schema/schema.json" "$TMP/two.json"
cmp "$TMP/one.json" "$TMP/two.json"
python3 - "$TMP/one.json" "$TMP/schema/reordered.json" "$TMP/reordered.json" "$TMP/code/EmaOperator.java" "$TMP/modified.json" <<'PY'
import json, subprocess, sys, pathlib
one = json.loads(pathlib.Path(sys.argv[1]).read_text())
# schema key order must not change schemaHash
subprocess.run([sys.executable, "tools/indicator_operator_manifest.py",
  "--code","EMA","--version","1","--schema",sys.argv[2],
  "--root",str(pathlib.Path(sys.argv[4]).parent.parent),
  "--code-file","code/EmaOperator.java","--out",sys.argv[3]], check=True)
reordered = json.loads(pathlib.Path(sys.argv[3]).read_text())
assert one["operator"]["codeHash"] == reordered["operator"]["codeHash"]
assert one["operator"]["schemaHash"] == reordered["operator"]["schemaHash"]
# changing code changes codeHash, not schemaHash
pathlib.Path(sys.argv[4]).write_text("public final class EmaOperator { public int period() { return 21; } }\n")
subprocess.run([sys.executable, "tools/indicator_operator_manifest.py",
  "--code","EMA","--version","1","--schema",sys.argv[2],
  "--root",str(pathlib.Path(sys.argv[4]).parent.parent),
  "--code-file","code/EmaOperator.java","--out",sys.argv[5]], check=True)
modified = json.loads(pathlib.Path(sys.argv[5]).read_text())
assert modified["operator"]["codeHash"] != one["operator"]["codeHash"]
assert modified["operator"]["schemaHash"] == one["operator"]["schemaHash"]
# invalid version must fail
bad = subprocess.run([sys.executable, "tools/indicator_operator_manifest.py",
  "--code","EMA","--version","0","--schema",sys.argv[2],
  "--root",str(pathlib.Path(sys.argv[4]).parent.parent),
  "--code-file","code/EmaOperator.java"], capture_output=True, text=True)
assert bad.returncode != 0
print("operator manifest tests OK")
PY

echo "I-P0 manifest tests OK"
