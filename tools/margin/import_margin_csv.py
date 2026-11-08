#!/usr/bin/env python3
"""Import a CTP instrument margin CSV into the control-plane static table."""
import argparse
import base64
import csv
import json
import urllib.request

COLUMNS = {
    "instrument": "instrument_id",
    "exchange": "exchange",
    "hedge_flag": "hedge_flag",
    "long_margin_ratio_by_money": "long_margin_ratio_by_money",
    "long_margin_ratio_by_volume": "long_margin_ratio_by_volume",
    "short_margin_ratio_by_money": "short_margin_ratio_by_money",
    "short_margin_ratio_by_volume": "short_margin_ratio_by_volume",
    "is_relative": "is_relative",
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--file", required=True)
    parser.add_argument("--url", default="http://127.0.0.1:18081")
    parser.add_argument("--user", default="test_admin")
    parser.add_argument("--password", default="test")
    parser.add_argument("--account", default="SIMLOCAL-001")
    args = parser.parse_args()
    rows = []
    with open(args.file, newline="", encoding="utf-8") as handle:
        for source in csv.DictReader(handle):
            row = {target: source.get(name, "") for name, target in COLUMNS.items()}
            if row.get("instrument_id"):
                row["account_id"] = args.account
                rows.append(row)
    auth = base64.b64encode(f"{args.user}:{args.password}".encode()).decode()
    req = urllib.request.Request(
        f"{args.url.rstrip('/')}/api/v1/instrument-margins/import",
        data=json.dumps(rows).encode(),
        headers={"Content-Type": "application/json", "Authorization": f"Basic {auth}"},
        method="POST")
    with urllib.request.urlopen(req, timeout=30) as response:
        print(response.read().decode())


if __name__ == "__main__":
    main()
