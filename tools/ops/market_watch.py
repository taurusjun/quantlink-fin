#!/usr/bin/env python3
"""Market-open watch: samples the trading data every minute for one hour.

Run from cron on weekdays at 08:00. systemd is not used. Writes one JSON line
per sample to /var/log/quantlink-fin/shadow/market-watch-<date>.jsonl and a short
verdict to the matching .summary.txt.

Read-only: it never writes to the trading database.
"""
import json
import os
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timezone

ENV_NAME = os.environ.get("QF_DEPLOY_ENV")
if not ENV_NAME:
    raise SystemExit("QF_DEPLOY_ENV is required")
CONFIG_ROOT = os.environ.get("QF_CONFIG_ROOT") or f"/etc/quantlink-fin/{ENV_NAME}"
DATA_ROOT = os.environ.get("QF_DATA_ROOT") or f"/var/lib/quantlink-fin/{ENV_NAME}"
LOG_ROOT = os.environ.get("QF_LOG_ROOT") or f"/var/log/quantlink-fin/{ENV_NAME}"
OPT_ROOT = os.environ.get("QF_OPT_ROOT") or f"/opt/quantlink-fin/{ENV_NAME}"
DB = os.environ.get("QF_WATCH_DB", f"quantlink_fin_{ENV_NAME}")
CP = os.environ.get("QF_WATCH_CP", os.environ.get("QF_CONTROL_PLANE_URL", "http://127.0.0.1:18081"))
DAY = datetime.now().strftime("%Y%m%d")
OUT = f"{LOG_ROOT}/market-watch-{DAY}.jsonl"
SUMMARY = f"{LOG_ROOT}/market-watch-{DAY}.summary.txt"

DURATION = int(sys.argv[1]) if len(sys.argv) > 1 else 3600
INTERVAL = int(sys.argv[2]) if len(sys.argv) > 2 else 60


def psql(sql: str) -> str:
    result = subprocess.run(
        ["sudo", "-u", "postgres", "psql", "-d", DB, "-tA", "-c", sql],
        capture_output=True, text=True, timeout=15)
    return result.stdout.strip()


def num(sql: str, default: int = 0) -> int:
    value = psql(sql)
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return default


def cp_health() -> str:
    try:
        with urllib.request.urlopen(f"{CP}/api/v1/health", timeout=3) as response:
            return str(response.status)
    except Exception:
        return "down"


def now_ms() -> int:
    return int(time.time() * 1000)


def sample() -> dict:
    ts = datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")
    indicator_max = psql("select coalesce(extract(epoch from max(event_as_of))*1000,0)::bigint "
                         "from indicator_value_history")
    pnl_max = psql("select coalesce(extract(epoch from max(as_of))*1000,0)::bigint "
                   "from strategy_pnl_snapshot")
    return {
        "ts": ts,
        "cp": cp_health(),
        "agents_active": num("select 0"),  # replaced below by process check
        "runners": len(subprocess.run(["pgrep", "-f", "RuntimeRunnerMain"],
                                      capture_output=True, text=True).stdout.split()),
        "ors_logged_in": len(subprocess.run(
            ["bash", "-c", f"grep -l 'loggedIn=true' {DATA_ROOT}/health/ors-*.health 2>/dev/null"],
            capture_output=True, text=True).stdout.split()),
        "indicator_rows_5m": num("select count(*) from indicator_value_history "
                                 "where event_as_of > now() - interval '5 minutes'"),
        "indicator_max_ms": int(float(indicator_max or 0)),
        "pnl_snapshot_max_ms": int(float(pnl_max or 0)),
        "orders_today": num("select count(*) from orders where created_at::date = current_date"),
        "trades_today": num("select count(*) from trades where created_at::date = current_date"),
        "alerts_new": num("select count(*) from strategy_alerts where status = 'NEW'"),
        "positions_open": num("select count(*) from strategy_positions "
                              "where long_qty <> 0 or short_qty <> 0"),
        # Only an ACTIVE deployment that failed is a real problem; an INACTIVE
        # one may legitimately fail on missing config until it is activated.
        "deployments_failed": num("select count(*) from strategy_deployments "
                                  "where actual_state = 'FAILED' and status = 'ACTIVE'"),
        "deployments_active": num("select count(*) from strategy_deployments "
                                  "where status = 'ACTIVE'"),
    }


def agents_active() -> int:
    result = subprocess.run(
        ["pgrep", "-af", f"{OPT_ROOT}/runtime-agent/bin/runtime-agent"],
        capture_output=True, text=True)
    return len([line for line in result.stdout.splitlines() if line.strip()])


def main() -> int:
    os.makedirs(LOG_ROOT, exist_ok=True)
    deadline = time.time() + DURATION
    rows = []
    with open(OUT, "w", encoding="utf-8") as sink:
        while time.time() < deadline:
            try:
                row = sample()
                row["agents_active"] = agents_active()
                sink.write(json.dumps(row, ensure_ascii=False) + "\n")
                sink.flush()
                rows.append(row)
            except Exception as ex:  # keep watching even if one sample fails
                sink.write(json.dumps({"ts": datetime.now().isoformat(),
                                       "error": str(ex)}) + "\n")
                sink.flush()
            time.sleep(INTERVAL)

    problems = []
    if not rows:
        problems.append("no samples collected")
    else:
        down = [r for r in rows if r.get("cp") != "200"]
        if down:
            problems.append(f"control plane not healthy in {len(down)}/{len(rows)} samples")
        low_agents = [r for r in rows if r.get("agents_active", 0) < 3]
        if low_agents:
            problems.append(f"agents inactive in {len(low_agents)}/{len(rows)} samples")
        # Before the 09:00 open there are no ticks, so indicator staleness is
        # expected. Only judge freshness once the session is running.
        def session_started(row) -> bool:
            try:
                return row["ts"][11:16] >= "09:00"
            except Exception:
                return False

        stale = [r for r in rows
                 if session_started(r) and r.get("indicator_max_ms", 0) < now_ms() - 180_000]
        if stale:
            problems.append(f"indicator data older than 3min in {len(stale)}/{len(rows)} samples")
        failed = [r for r in rows if r.get("deployments_failed", 0) > 0]
        if failed:
            problems.append(f"failed deployments present in {len(failed)}/{len(rows)} samples")
    verdict = "OK" if not problems else "CHECK"
    with open(SUMMARY, "w", encoding="utf-8") as out:
        out.write(f"verdict={verdict}\n")
        out.write(f"samples={len(rows)}\n")
        out.write(f"window_start={rows[0]['ts'] if rows else '-'}\n")
        out.write(f"window_end={rows[-1]['ts'] if rows else '-'}\n")
        if rows:
            out.write(f"runners_min={min(r.get('runners', 0) for r in rows)}\n")
            out.write(f"ors_max={max(r.get('ors_logged_in', 0) for r in rows)}\n")
            out.write(f"orders_today_max={max(r.get('orders_today', 0) for r in rows)}\n")
            out.write(f"trades_today_max={max(r.get('trades_today', 0) for r in rows)}\n")
            out.write(f"indicator_rows_5m_max={max(r.get('indicator_rows_5m', 0) for r in rows)}\n")
            out.write(f"positions_open_max={max(r.get('positions_open', 0) for r in rows)}\n")
        for problem in problems:
            out.write(f"problem={problem}\n")
    print(f"verdict={verdict} samples={len(rows)} report={SUMMARY}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
