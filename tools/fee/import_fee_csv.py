#!/usr/bin/env python3
"""Import a fee CSV (fee_refresh output) into the control-plane DB API.

CTP commission replies contain open/close/close-today rates, not multiplier or
exchange. Preserve the existing account/instrument metadata and take multiplier
from the instrument master instead of writing the placeholder 1.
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


def get_json(url: str, auth: str):
    request = urllib.request.Request(url, headers={"Authorization": f"Basic {auth}"})
    with urllib.request.urlopen(request, timeout=15) as response:
        return json.load(response)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--file", required=True)
    parser.add_argument("--url", default="http://127.0.0.1:18081")
    parser.add_argument("--user", default="test_admin")
    parser.add_argument("--password", default="test")
    parser.add_argument("--account", default="TEST-001")
    args = parser.parse_args()

    base = args.url.rstrip("/")
    auth = base64.b64encode(
        f"{args.user}:{args.password}".encode()).decode()
    existing = {
        (row.get("account_id"), row.get("instrument_id")): row
        for row in get_json(f"{base}/api/v1/instrument-fees", auth)
    }
    instruments = {
        row.get("id"): row
        for row in get_json(f"{base}/api/v1/instruments", auth)
    }

    rows = []
    with open(args.file, newline="", encoding="utf-8") as handle:
        for source in csv.DictReader(handle):
            mapped = {target: source.get(name, "")
                      for name, target in COLUMNS.items()}
            instrument_id = mapped.get("instrument_id")
            if not instrument_id:
                continue
            old = existing.get((args.account, instrument_id), {})
            master = instruments.get(instrument_id, {})
            multiplier = mapped.get("multiplier")
            try:
                multiplier_value = float(multiplier or 0)
            except ValueError:
                multiplier_value = 0
            if multiplier_value <= 1:
                multiplier_value = float(old.get("multiplier")
                    or master.get("multiplier") or 1)
            exchange = (master.get("exchange") or old.get("exchange")
                        or mapped.get("exchange") or "")
            prev_settle = mapped.get("prev_settle")
            try:
                prev_settle_value = float(prev_settle or 0)
            except ValueError:
                prev_settle_value = 0
            if prev_settle_value == 0:
                prev_settle_value = float(old.get("prev_settle") or 0)
            mapped["instrument_id"] = instrument_id
            mapped["account_id"] = args.account
            mapped["exchange"] = exchange
            mapped["multiplier"] = multiplier_value
            mapped["prev_settle"] = prev_settle_value
            rows.append(mapped)

    request = urllib.request.Request(
        f"{base}/api/v1/instrument-fees/import",
        data=json.dumps(rows).encode(),
        headers={"Content-Type": "application/json", "Authorization": f"Basic {auth}"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        print(response.read().decode())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
