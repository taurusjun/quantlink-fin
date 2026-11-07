#!/usr/bin/env python3
"""Import a fee CSV (fee_refresh output) into the control-plane DB API.

Example:
  python3 tools/fee/import_fee_csv.py --file /tmp/fee.csv \
    --url http://127.0.0.1:18081 --user test_admin --password test
"""
import argparse
import base64
import csv
import json
import urllib.request

COLUMNS = {
    "instrument": "instrument_id",
    "exchange": "exchange",
    "fee_money_buy": "fee_money_buy",
    "fee_money_sell": "fee_money_sell",
    "fee_volume_buy": "fee_volume_buy",
    "fee_volume_sell": "fee_volume_sell",
    "multiplier": "multiplier",
    "prevSettle": "prev_settle",
}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--file", required=True)
    parser.add_argument("--url", default="http://127.0.0.1:18081")
    parser.add_argument("--user", default="test_admin")
    parser.add_argument("--password", default="test")
    parser.add_argument("--account", default="TEST-001")
    args = parser.parse_args()

    rows = []
    with open(args.file, newline="", encoding="utf-8") as handle:
        for row in csv.DictReader(handle):
            mapped = {}
            for source, target in COLUMNS.items():
                mapped[target] = row.get(source, "")
            if mapped.get("instrument_id"):
                mapped["account_id"] = args.account
                rows.append(mapped)

    auth = base64.b64encode(
        f"{args.user}:{args.password}".encode()).decode()
    request = urllib.request.Request(
        f"{args.url.rstrip('/')}/api/v1/instrument-fees/import",
        data=json.dumps(rows).encode(),
        headers={"Content-Type": "application/json", "Authorization": f"Basic {auth}"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        print(response.read().decode())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
