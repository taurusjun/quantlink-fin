#!/usr/bin/env python3
"""Dumps option expiry dates from the RDS warehouse into the file the panel reads.

The panel needs one thing from the instrument master: which day each product's
option series expires. Every exchange does it differently, so deriving it from a
calendar rule goes wrong outside SHFE — measured, CZCE's January options came
out two weeks late and GFEX's lc2701 was still shown after it had expired.

The warehouse already holds this: `wind_option_description.last_trade_date`,
refreshed every weekday around 19:03 by `server243_sync_wind_amc.py` through the
AMC DataGate API. This script only reshapes it, so no new export on the 5.7
server and no new dbtrade dependency is needed.

Output is a two-column CSV the panel's InstrumentMaster reads directly:

    instrument_id,expire_date,product_id
    ag2701,2026-12-25,ag
    MA2701,2026-12-11,MA
    lc2702,2027-01-08,lc

`instrument_id` is the product plus a four digit month, the same form the panel
uses internally, so the CZCE three digit codes and the dashed DCE/GFEX codes all
reduce to one spelling.

Credentials come from the environment, never from this file:

    QF_INSTRUMENT_DB_URL       postgresql://host:port/dbname
    QF_INSTRUMENT_DB_USER
    QF_INSTRUMENT_DB_PASSWORD

Usage:
    python tools/market-data/dump_option_expiry.py --out /var/lib/quantlink-fin/instrument_master.csv
    python tools/market-data/dump_option_expiry.py --out master.csv --dry-run
"""
from __future__ import annotations

import argparse
import csv
import os
import sys
import tempfile
import urllib.parse


def connect():
    url = os.environ.get("QF_INSTRUMENT_DB_URL", "")
    if not url:
        raise SystemExit("QF_INSTRUMENT_DB_URL is not set (postgresql://host:port/dbname)")
    user = os.environ.get("QF_INSTRUMENT_DB_USER", "")
    password = os.environ.get("QF_INSTRUMENT_DB_PASSWORD", "")
    if not user:
        raise SystemExit("QF_INSTRUMENT_DB_USER is not set")
    parsed = urllib.parse.urlparse(url)
    try:
        import psycopg2
    except ImportError:
        raise SystemExit("psycopg2 is required: pip install psycopg2-binary")
    return psycopg2.connect(
        host=parsed.hostname, port=parsed.port or 5432,
        dbname=parsed.path.lstrip("/"), user=user, password=password,
        connect_timeout=15,
    )


# One row per product and month. The warehouse spells the product in capitals
# and the month as six digits; the panel wants the four digit form.
#
# MAX, not MIN: CZCE lists weekly options beside the monthly one under the same
# month, and the weeklies expire earlier. The panel's chains are the monthly
# contracts, so the month expires on its latest date. CF2701 is the case that
# showed this: MIN gave 2026-11-11 (a weekly), MAX gives 2026-12-11 (the monthly).
QUERY = """
    SELECT upper(product) AS product,
           month,
           max(last_trade_date) AS expire_date
    FROM public.wind_option_description
    WHERE product IS NOT NULL
      AND month IS NOT NULL
      AND last_trade_date IS NOT NULL
    GROUP BY upper(product), month
"""


def rows(connection):
    with connection.cursor() as cursor:
        cursor.execute(QUERY)
        for product, month, expire_date in cursor.fetchall():
            month = str(month).strip()
            # '202701' -> '2701'; a three digit month is already yearless
            digits = month[2:] if len(month) == 6 else month
            if not digits.isdigit() or len(digits) not in (3, 4):
                continue
            # pad a three digit month so one spelling reaches the panel
            if len(digits) == 3:
                digits = "2" + digits
            yield f"{product}{digits}", expire_date.isoformat(), product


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

    connection = connect()
    try:
        lines = list(rows(connection))
    finally:
        connection.close()

    if not lines:
        # An empty file would silently make every expiry fall back to the wrong
        # calendar rule, so fail loudly and leave the previous file untouched.
        print("no expiry rows in wind_option_description; nothing written", file=sys.stderr)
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
