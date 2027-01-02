#!/usr/bin/env python3
"""Dumps option expiry dates from the warehouse into the file the panel reads.

The panel needs one thing from the instrument master: which day each product's
option series expires. Every exchange does it differently, so deriving it from a
calendar rule goes wrong outside SHFE — measured, CZCE's January options came
out two weeks late and GFEX's lc2701 was still shown after it had expired.

The warehouse already holds this: `wind_option_description.last_trade_date`,
refreshed every weekday around 19:03 by `server243_sync_wind_amc.py` through the
AMC DataGate API. This script only reshapes it.

Output is a three-column CSV the panel's InstrumentMaster reads directly:

    instrument_id,expire_date,product_id
    ag2701,2026-12-25,ag
    MA2701,2026-12-11,MA
    lc2702,2027-01-08,lc

`instrument_id` is the product plus a four digit month, the same form the panel
uses internally, so the CZCE three digit codes and the dashed DCE/GFEX codes all
reduce to one spelling.

Two ways to reach the warehouse, chosen by what the environment provides:

  A. the quantlink MCP server, over HTTP — no database credential of its own
     QUANTLINK_MCP_URL / QUANTLINK_MCP_BASIC   (both live in
     ~/.quantlink/credentials.env, the project's usual place for secrets)

  B. the database directly
     QF_INSTRUMENT_DB_URL / _USER / _PASSWORD

A is preferred: it needs no new account, and the MCP server already restricts
the call to read-only SQL against whitelisted tables.

Usage:
    python tools/market-data/dump_option_expiry.py --out /var/lib/quantlink-fin/shadow/instrument_master.csv
    python tools/market-data/dump_option_expiry.py --out master.csv --dry-run
"""
from __future__ import annotations

import argparse
import base64
import csv
import json
import os
import pathlib
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request

# How far back to keep expired months. The panel only builds chains for months
# that have not expired yet, so a window is enough and keeps the result well
# under the MCP server's 1000 row cap: 180 days is 775 rows, a year is 1128 and
# would be silently truncated.
LOOKBACK_DAYS = 180
# The MCP server appends LIMIT 1000 to every query. Refuse to write a file that
# may have been cut short rather than let a truncated list look like the truth.
ROW_LIMIT = 1000

# product + month -> the expiry the panel uses.
#
# The MS filter is not cosmetic. CZCE lists a combination series beside the
# standard options under the same month — CF701MSC13600 against CF701C13600 —
# and the combination expires a whole month earlier:
#
#     CF 202701   combination 2026-11-11   standard 2026-12-11
#     CF 202703   combination 2027-01-13   standard 2027-02-11
#     OI, RM, SR  the same pattern
#
# The panel trades the standard series (its contract regex does not even match a
# combination code), so the combination's date must not be picked up. Taking
# min() or max() instead of filtering would be a coincidence, not a rule: min
# lands on the combination, and max only happens to work because the
# combination is always the earlier one.
#
# The warehouse has no flag for it: the combination rows carry the same
# product_class and options_type as the standard ones, so only the code shape
# tells them apart.
QUERY = f"""
    SELECT upper(product) AS product,
           month,
           max(last_trade_date)::text AS expire_date
    FROM public.wind_option_description
    WHERE product IS NOT NULL
      AND month IS NOT NULL
      AND last_trade_date IS NOT NULL
      AND option_code !~* '[0-9]+MS[CP][0-9]'
      AND last_trade_date >= current_date - interval '{LOOKBACK_DAYS} days'
    GROUP BY upper(product), month
    ORDER BY 1, 2
"""


# ---------------------------------------------------------------- backends

def query_via_mcp(sql: str) -> list[dict]:
    """Runs the query on the quantlink MCP server over HTTP."""
    url = os.environ.get("QUANTLINK_MCP_URL", "")
    basic = os.environ.get("QUANTLINK_MCP_BASIC", "")
    if not url or not basic:
        raise LookupError("QUANTLINK_MCP_URL / QUANTLINK_MCP_BASIC are not set")

    def post(payload: dict, session: str | None = None) -> tuple[dict, dict | None]:
        request = urllib.request.Request(url, data=json.dumps(payload).encode(), method="POST")
        request.add_header("Content-Type", "application/json")
        request.add_header("Accept", "application/json, text/event-stream")
        request.add_header("Authorization", "Basic " + basic)
        if session:
            request.add_header("Mcp-Session-Id", session)
        with urllib.request.urlopen(request, timeout=60) as response:
            raw = response.read().decode("utf-8", "replace")
            headers = dict(response.headers)
        # a streamed reply carries its payload on the last data: line
        if "data: " in raw:
            lines = [line[5:] for line in raw.splitlines() if line.startswith("data: ")]
            if lines:
                raw = lines[-1]
        try:
            return headers, json.loads(raw)
        except json.JSONDecodeError:
            return headers, None          # notifications have no body

    headers, _ = post({
        "jsonrpc": "2.0", "id": 1, "method": "initialize",
        "params": {"protocolVersion": "2024-11-05", "capabilities": {},
                   "clientInfo": {"name": "dump_option_expiry", "version": "1"}},
    })
    session = headers.get("mcp-session-id") or headers.get("Mcp-Session-Id")
    if not session:
        raise RuntimeError("MCP server did not return a session id")
    post({"jsonrpc": "2.0", "method": "notifications/initialized"}, session)
    _, reply = post({"jsonrpc": "2.0", "id": 2, "method": "tools/call",
                     "params": {"name": "run_readonly_sql", "arguments": {"sql": sql}}}, session)
    if reply is None:
        raise RuntimeError("MCP returned no result")
    if "error" in reply:
        raise RuntimeError("MCP error: " + json.dumps(reply["error"])[:300])
    text = (reply.get("result", {}).get("content") or [{}])[0].get("text", "")
    payload = json.loads(text)
    total = payload.get("total")
    rows = payload.get("rows") or []
    if isinstance(total, int) and total >= ROW_LIMIT:
        # the server's own LIMIT would have cut the result
        raise RuntimeError(f"{total} rows, at the server's {ROW_LIMIT} row cap; "
                           f"narrow LOOKBACK_DAYS")
    return rows


def query_via_database(sql: str) -> list[dict]:
    """Runs the query on the warehouse directly, when a credential is provided."""
    url = os.environ.get("QF_INSTRUMENT_DB_URL", "")
    user = os.environ.get("QF_INSTRUMENT_DB_USER", "")
    password = os.environ.get("QF_INSTRUMENT_DB_PASSWORD", "")
    if not url or not user:
        raise LookupError("QF_INSTRUMENT_DB_URL / QF_INSTRUMENT_DB_USER are not set")
    try:
        import psycopg2
    except ImportError:
        raise LookupError("psycopg2 is not installed")
    parsed = urllib.parse.urlparse(url)
    connection = psycopg2.connect(
        host=parsed.hostname, port=parsed.port or 5432,
        dbname=parsed.path.lstrip("/"), user=user, password=password,
        connect_timeout=15,
    )
    try:
        with connection.cursor() as cursor:
            cursor.execute(sql)
            columns = [description[0] for description in cursor.description]
            return [dict(zip(columns, row)) for row in cursor.fetchall()]
    finally:
        connection.close()


def fetch(sql: str) -> list[dict]:
    """MCP first: it needs no account of its own. The database is the fallback."""
    try:
        return query_via_mcp(sql)
    except LookupError as mcp_missing:
        try:
            return query_via_database(sql)
        except LookupError as db_missing:
            raise SystemExit(
                "no warehouse access: set QUANTLINK_MCP_URL / QUANTLINK_MCP_BASIC "
                f"({mcp_missing}) or QF_INSTRUMENT_DB_URL / _USER / _PASSWORD ({db_missing})")


# ---------------------------------------------------------------- shaping

def to_rows(records: list[dict]):
    for record in records:
        product = str(record.get("product") or "").strip()
        month = str(record.get("month") or "").strip()
        expire = str(record.get("expire_date") or "").strip()
        if not product or not month or not expire:
            continue
        # '202701' -> '2701'; a three digit month is already yearless
        digits = month[2:] if len(month) == 6 else month
        if not digits.isdigit() or len(digits) not in (3, 4):
            continue
        # pad a three digit month so one spelling reaches the panel
        if len(digits) == 3:
            digits = "2" + digits
        yield f"{product}{digits}", expire, product


def write(target: str, lines) -> int:
    directory = os.path.dirname(os.path.abspath(target)) or "."
    os.makedirs(directory, exist_ok=True)
    # Write beside the target and rename, so a reader never sees half a file
    handle, temporary = tempfile.mkstemp(dir=directory, prefix=".master-", suffix=".csv")
    count = 0
    try:
        with os.fdopen(handle, "w", encoding="utf-8", newline="") as out:
            writer = csv.writer(out)
            writer.writerow(["instrument_id", "expire_date", "product_id"])
            for line in lines:
                writer.writerow(line)
                count += 1
        os.replace(temporary, target)
    except BaseException:
        if os.path.exists(temporary):
            os.unlink(temporary)
        raise
    return count


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", required=True, help="CSV the panel reads")
    parser.add_argument("--dry-run", action="store_true", help="print the first rows only")
    args = parser.parse_args()

    lines = list(to_rows(fetch(QUERY)))
    if not lines:
        # An empty file would silently make every expiry fall back to the wrong
        # calendar rule, so fail loudly and leave the previous file untouched.
        print("no expiry rows came back; nothing written", file=sys.stderr)
        return 1

    if args.dry_run:
        for line in lines[:10]:
            print(",".join(str(part) for part in line))
        print(f"... {len(lines)} rows in total")
        return 0

    count = write(args.out, lines)
    products = len({line[2] for line in lines})
    print(f"wrote {count} expiry rows for {products} products to {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
