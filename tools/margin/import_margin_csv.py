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
HEDGE_FLAGS = {
    "1": "SPECULATION",
    "2": "ARBITRAGE",
    "3": "HEDGE",
    "5": "MARKET_MAKER",
    "6": "SPEC_HEDGE",
    "7": "HEDGE_SPEC",
}


def get_json(url: str, auth: str):
    request = urllib.request.Request(url, headers={"Authorization": f"Basic {auth}"})
    with urllib.request.urlopen(request, timeout=15) as response:
        return json.load(response)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--file", required=True)
    parser.add_argument("--url", default="http://127.0.0.1:18081")
    parser.add_argument("--user", default="test_admin")
    parser.add_argument("--password", default="test")
    parser.add_argument("--account", default="SIMLOCAL-001")
    args = parser.parse_args()

    base = args.url.rstrip("/")
    auth = base64.b64encode(f"{args.user}:{args.password}".encode()).decode()
    existing = {
        (row.get("account_id"), row.get("instrument_id"), row.get("hedge_flag")): row
        for row in get_json(f"{base}/api/v1/instrument-margins", auth)
    }
    instruments = {
        row.get("id"): row
        for row in get_json(f"{base}/api/v1/instruments", auth)
    }

    rows = []
    with open(args.file, newline="", encoding="utf-8") as handle:
        for source in csv.DictReader(handle):
            row = {target: source.get(name, "")
                   for name, target in COLUMNS.items()}
            instrument_id = row.get("instrument_id")
            if not instrument_id:
                continue
            hedge = str(row.get("hedge_flag") or "SPECULATION").strip()
            hedge = HEDGE_FLAGS.get(hedge, hedge)
            old = existing.get((args.account, instrument_id, hedge), {})
            master = instruments.get(instrument_id, {})
            row["hedge_flag"] = hedge
            row["account_id"] = args.account
            row["exchange"] = (master.get("exchange") or old.get("exchange")
                               or row.get("exchange") or "")
            rows.append(row)
    request = urllib.request.Request(
        f"{base}/api/v1/instrument-margins/import",
        data=json.dumps(rows).encode(),
        headers={"Content-Type": "application/json", "Authorization": f"Basic {auth}"},
        method="POST")
    with urllib.request.urlopen(request, timeout=30) as response:
        print(response.read().decode())


if __name__ == "__main__":
    main()
