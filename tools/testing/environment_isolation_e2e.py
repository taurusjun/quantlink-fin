#!/usr/bin/env python3
"""End-to-end environment isolation checks (run on the deployment host)."""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RESULTS: list[dict] = []


def record(name: str, ok: bool, detail: str = "") -> bool:
    RESULTS.append({"name": name, "ok": ok, "detail": detail})
    print(f"[{'PASS' if ok else 'FAIL'}] {name}{(': ' + detail) if detail else ''}", flush=True)
    return ok


def run(name: str, args: list[str], timeout: int = 180, env: dict[str, str] | None = None,
        expect_ok: bool = True, contains: str | None = None) -> bool:
    try:
        proc = subprocess.run(args, cwd=ROOT, env=env, capture_output=True, text=True, timeout=timeout)
    except Exception as ex:
        return record(name, False, f"execution error: {ex}")
    output = proc.stdout + proc.stderr
    ok = (proc.returncode == 0) == expect_ok
    if contains is not None:
        ok = ok and contains in output
    detail = "" if ok else f"rc={proc.returncode} output={output[-700:]}"
    return record(name, ok, detail)


def shadow_env(root: Path) -> dict[str, str]:
    env = {k: v for k, v in os.environ.items() if not k.startswith("QF_") and k != "LOG_DIR"}
    roots = {
        "QF_CONFIG_ROOT": root / "etc/quantlink-fin/shadow",
        "QF_DATA_ROOT": root / "var/lib/quantlink-fin/shadow",
        "QF_LOG_ROOT": root / "var/log/quantlink-fin/shadow",
        "QF_OPT_ROOT": root / "opt/quantlink-fin/shadow",
        "QF_BACKUP_ROOT": root / "var/backups/quantlink-fin/shadow",
    }
    for path in roots.values():
        path.mkdir(parents=True, exist_ok=True)
    env.update({
        "QF_DEPLOY_ENV": "shadow",
        "LOG_DIR": str(roots["QF_LOG_ROOT"]),
        "QF_PG_URL": "jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow",
        "QF_PG_USER": "quantlink_shadow",
        "QF_PG_PASSWORD": "test",
        "QF_CLICKHOUSE_DB": "quantlink_fin_shadow",
        "QF_CLICKHOUSE_USER": "quantlink_shadow",
        "QF_CLICKHOUSE_PASSWORD": "",
    })
    env.update({k: str(v) for k, v in roots.items()})
    return env


def control_plane_jar() -> Path | None:
    libs = ROOT / "backend/control-plane/build/libs"
    candidates = [p for p in libs.glob("control-plane-*.jar") if not p.name.endswith("-plain.jar")]
    return candidates[0] if candidates else None


def startup_fail_closed(jar: Path | None) -> bool:
    if jar is None:
        return record("startup fail-closed", False, "control-plane bootJar not found")
    ok = True
    with tempfile.TemporaryDirectory(prefix="qf-isolation-startup-") as tmp:
        root = Path(tmp)
        base = shadow_env(root)

        missing = dict(base)
        missing.pop("QF_DEPLOY_ENV", None)
        ok &= run("startup rejects missing QF_DEPLOY_ENV",
                  ["java", "-jar", str(jar), "--server.port=0"],
                  timeout=12, env=missing, expect_ok=False, contains="QF_DEPLOY_ENV")

        prod_pg = dict(base)
        prod_pg["QF_PG_URL"] = "jdbc:postgresql://127.0.0.1:5432/quantlink_fin_prod"
        ok &= run("startup rejects shadow with prod PostgreSQL",
                  ["java", "-jar", str(jar), "--server.port=0"],
                  timeout=12, env=prod_pg, expect_ok=False, contains="quantlink_fin_prod")

        prod_ch = dict(base)
        prod_ch["QF_CLICKHOUSE_DB"] = "quantlink_fin_prod"
        ok &= run("startup rejects shadow with prod ClickHouse",
                  ["java", "-jar", str(jar), "--server.port=0"],
                  timeout=12, env=prod_ch, expect_ok=False, contains="quantlink_fin_prod")

        prod_log = dict(base)
        prod_log["LOG_DIR"] = str(root / "var/log/quantlink-fin/prod")
        ok &= run("startup rejects shadow with prod LOG_DIR",
                  ["java", "-jar", str(jar), "--server.port=0"],
                  timeout=12, env=prod_log, expect_ok=False, contains="LOG_DIR")
        if (root / "var/log/quantlink-fin/prod").exists():
            record("control-plane prod LOG_DIR remains untouched", False, str(root))
        else:
            record("control-plane prod LOG_DIR remains untouched", True)

        agent_bin = ROOT / "backend/runtime-agent/build/install/runtime-agent/bin/runtime-agent"
        if agent_bin.is_file():
            agent_log_prod = root / "var/log/quantlink-fin/prod-agent"
            agent_env = dict(base)
            agent_env["LOG_DIR"] = str(agent_log_prod)
            agent_env["QF_CONFIG_ROOT"] = str(root / "etc/quantlink-fin/shadow")
            ok &= run("runtime-agent rejects prod LOG_DIR before logging",
                      [str(agent_bin), "--config", "/nonexistent"],
                      timeout=12, env=agent_env, expect_ok=False, contains="LOG_DIR")
            ok &= record("runtime-agent prod LOG_DIR untouched", not agent_log_prod.exists())
        cpp_bin = ROOT / ".tools/bin/qf-ctp-aeron"
        if cpp_bin.is_file():
            cpp_env = dict(base)
            prod_log_file = root / "var/log/quantlink-fin/prod/ctp.log"
            cpp_log_env = dict(cpp_env)
            cpp_log_env["QF_LOG_FILE"] = str(prod_log_file)
            ok &= run("ctp-adapter rejects prod QF_LOG_FILE",
                      [str(cpp_bin)], timeout=8, env=cpp_log_env, expect_ok=False, contains="QF_LOG_FILE")
            ok &= record("ctp-adapter prod log file untouched", not prod_log_file.exists())
            cpp_data_env = dict(cpp_env)
            prod_data = root / "var/lib/quantlink-fin/prod"
            cpp_data_env["QF_DATA_ROOT"] = str(prod_data)
            ok &= run("ctp-adapter rejects prod QF_DATA_ROOT",
                      [str(cpp_bin)], timeout=8, env=cpp_data_env, expect_ok=False, contains="QF_DATA_ROOT")
            ok &= record("ctp-adapter prod data root untouched", not prod_data.exists())
    return ok


def parse_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def live_checks(env_name: str) -> bool:
    ok = True
    base = Path(f"/etc/quantlink-fin/{env_name}")
    data = Path(f"/var/lib/quantlink-fin/{env_name}")
    log = Path(f"/var/log/quantlink-fin/{env_name}")
    opt = Path(f"/opt/quantlink-fin/{env_name}")
    backup = Path(f"/var/backups/quantlink-fin/{env_name}")
    for path in (base, data, log, opt, backup):
        ok &= record(f"live root exists: {path}", path.is_dir(), "" if path.is_dir() else "missing")
    values = parse_env_file(base / "control.env")
    expected_db = f"quantlink_fin_{env_name}"
    expected_user = f"quantlink_{env_name}"
    env_checks = {
        "QF_DEPLOY_ENV": env_name,
        "QF_CONFIG_ROOT": str(base),
        "QF_DATA_ROOT": str(data),
        "QF_LOG_ROOT": str(log),
        "QF_OPT_ROOT": str(opt),
        "QF_BACKUP_ROOT": str(backup),
        "LOG_DIR": str(log),
        "QF_PG_USER": expected_user,
        "QF_CLICKHOUSE_DB": expected_db,
        "QF_CLICKHOUSE_USER": expected_user,
    }
    for key, expected in env_checks.items():
        actual = values.get(key, "")
        ok &= record(f"control.env {key}", actual == expected, f"actual={actual!r}")
    ok &= record("control.env PostgreSQL database",
                 values.get("QF_PG_URL", "").rstrip("/").endswith("/" + expected_db),
                 values.get("QF_PG_URL", ""))

    if shutil.which("systemctl"):
        active = subprocess.run(["systemctl", "is-active", f"quantlink-fin-{env_name}-control.service"],
                                capture_output=True, text=True)
        ok &= record(f"systemd active: quantlink-fin-{env_name}-control.service",
                     active.returncode == 0, active.stdout.strip())
        old = subprocess.run(["systemctl", "list-units", "--state=active", "--no-legend",
                              "quantlink-fin-*"], capture_output=True, text=True)
        allowed_prefixes = ("quantlink-fin-shadow-", "quantlink-fin-prod-")
        legacy = [line.split()[0] for line in old.stdout.splitlines()
                  if line.strip() and not line.split()[0].startswith(allowed_prefixes)]
        ok &= record("no legacy shared-named quantlink-fin units active", not legacy, ", ".join(legacy))

    port = values.get("QF_HTTP_PORT", "18081")
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/v1/health", timeout=5) as response:
            body = response.read().decode()
            ok &= record("control-plane /api/v1/health", response.status == 200 and '"UP"' in body, body[:120])
    except Exception as ex:
        ok &= record("control-plane /api/v1/health", False, str(ex))

    log_file = log / "control-plane.log"
    if log_file.is_file():
        tail = "\n".join(log_file.read_text(errors="ignore").splitlines()[-200:])
        ok &= record("control-plane JSONL deploy_env", f'"deploy_env":"{env_name}"' in tail)
    else:
        ok &= record("control-plane log file exists", False, str(log_file))

    ps = subprocess.run(["ps", "-eo", "args"], capture_output=True, text=True)
    flat_refs = []
    for line in ps.stdout.splitlines():
        if "environment_isolation_e2e" in line or "ps -eo" in line:
            continue
        for prefix in ("/etc/quantlink-fin/", "/var/lib/quantlink-fin/", "/var/log/quantlink-fin/", "/opt/quantlink-fin/", "/var/backups/quantlink-fin/"):
            if prefix in line:
                for match in re.finditer(re.escape(prefix) + r"([^/\s]+)", line):
                    segment = match.group(1)
                    if segment not in ("shadow", "prod"):
                        flat_refs.append(line[:180])
                        break
    ok &= record("no active process references shared flat roots", not flat_refs, "; ".join(flat_refs[:3]))

    live_scan_files = []
    for path in sorted(base.rglob("*")):
        if path.is_file() and "secrets" not in path.parts and (
            path.suffix in {".env", ".properties", ".tpl", ".cfg", ".conf", ".json", ".txt"}
            or path.name in {"control.env", "panel.env", "sim-venue.env", "db-backup.env"}):
            live_scan_files.append(path)
    for pattern in (f"/etc/systemd/system/quantlink-fin-{env_name}-*",
                    f"/etc/nginx/conf.d/quantlink-fin-{env_name}*.conf",
                    f"/etc/cron.d/quantlink-fin-{env_name}"):
        live_scan_files.extend(Path("/").glob(pattern.lstrip("/")))
    bad_live = []
    for path in live_scan_files:
        if not path.is_file() or path.is_symlink():
            continue
        text = path.read_text(errors="ignore")
        for line_no, line in enumerate(text.splitlines(), 1):
            if re.search(r"/(?:etc|var/lib|var/log|var/backups|opt)/quantlink-fin(?!/(?:shadow|prod)(?![A-Za-z0-9_.-]))(?![A-Za-z0-9_.-])", line):
                bad_live.append(f"{path}:{line_no}: flat path")
            if re.search(r"/(?:etc|var/lib|var/log|var/backups|opt)/quantlink-fin/prod(?:/|$)", line):
                bad_live.append(f"{path}:{line_no}: prod path")
    ok &= record("live config/unit/nginx/cron scan has no flat or prod references",
                 not bad_live, "; ".join(bad_live[:5]))
    legacy_cron = Path("/etc/cron.d/quantlink-fin")
    legacy_nginx = [p.name for p in Path("/etc/nginx/conf.d").glob("quantlink-fin-*.conf")
                    if not p.name.startswith(("quantlink-fin-shadow-", "quantlink-fin-prod-"))]
    ok &= record("no legacy flat cron/nginx configs remain",
                 not legacy_cron.exists() and not legacy_nginx,
                 f"cron={legacy_cron.exists()} nginx={legacy_nginx}")

    dry = subprocess.run([str(ROOT / "tools/ops/delete-deployment-env.sh"), "--env", env_name, "--dry-run"],
                         capture_output=True, text=True, timeout=30)
    out = dry.stdout + dry.stderr
    ok &= record("shadow delete dry-run only lists environment targets",
                 dry.returncode == 0 and f"quantlink_fin_{env_name}" in out
                 and f"/prod" not in out and "quantlink_fin_prod" not in out,
                 out[-500:] if dry.returncode else "")

    if shutil.which("psql"):
        pg = subprocess.run(["sudo", "-n", "-u", "postgres", "psql", "-d", expected_db, "-tAc", "select 1"],
                            capture_output=True, text=True, timeout=15)
        ok &= record(f"PostgreSQL database {expected_db}", pg.returncode == 0 and pg.stdout.strip() == "1",
                     pg.stderr.strip()[-300:])
    if shutil.which("clickhouse-client"):
        ch_user = values.get("QF_CLICKHOUSE_USER", "")
        ch_password = values.get("QF_CLICKHOUSE_PASSWORD", "")
        ch_args = ["clickhouse-client", "--query",
                   f"SELECT count() FROM system.databases WHERE name='{expected_db}'"]
        if ch_user:
            ch_args[1:1] = ["--user", ch_user]
        if ch_password:
            ch_args[1:1] = ["--password", ch_password]
        ch = subprocess.run(ch_args, capture_output=True, text=True, timeout=15)
        ok &= record(f"ClickHouse database {expected_db}", ch.returncode == 0 and ch.stdout.strip() == "1",
                     ch.stderr.strip()[-300:])
    return ok


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--env", choices=["shadow", "prod"], default="shadow")
    parser.add_argument("--skip-live", action="store_true")
    parser.add_argument("--skip-isolated-db", action="store_true")
    args = parser.parse_args()

    ok = True
    ok &= run("environment isolation static scan",
              [sys.executable, str(ROOT / "tools/testing/checks/environment_isolation_scan.py")])
    ok &= run("environment isolation script tests",
              ["bash", str(ROOT / "tools/testing/environment-isolation-scripts-test.sh")])
    ok &= run("delete deployment env guard tests",
              ["bash", str(ROOT / "tools/testing/checks/delete-deployment-env-test.sh")])
    jar = control_plane_jar()
    ok &= startup_fail_closed(jar)
    if not args.skip_isolated_db:
        if jar is None:
            ok &= record("isolated-db test environment smoke", False, "control-plane bootJar not found")
        else:
            ok &= run("isolated-db test environment smoke",
                      ["bash", str(ROOT / "tools/e2e/isolated-db.sh"), "bash", "-c",
                       "curl -sf \"$QF_BASE_URL/api/v1/health\" | grep -q '\"UP\"' && grep -Rq '\"deploy_env\":\"test\"' \"$QF_LOG_ROOT\""],
                      timeout=120)
    if not args.skip_live:
        ok &= live_checks(args.env)
    print(json.dumps({"env": args.env, "passed": sum(1 for r in RESULTS if r["ok"]),
                      "failed": sum(1 for r in RESULTS if not r["ok"]), "results": RESULTS}))
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
