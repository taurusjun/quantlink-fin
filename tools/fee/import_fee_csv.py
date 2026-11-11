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
    "fee_money_open": "fee_money_open",
    "fee_money_close": "fee_money_close",
    "fee_money_close_today": "fee_money_close_today",
    "fee_volume_open": "fee_volume_open",
    "fee_volume_close": "fee_volume_close",
    "fee_volume_close_today": "fee_volume_close_today",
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
            # Accept the previous fee CSV shape as a migration input. The new
            # CTP writer emits open/close/close-today directly.
            if not mapped.get("fee_money_open"):
                mapped["fee_money_open"] = source.get("fee_money_buy", "0")
                mapped["fee_money_close"] = source.get("fee_money_sell", "0")
                mapped["fee_money_close_today"] = source.get("fee_money_sell", "0")
                mapped["fee_volume_open"] = source.get("fee_volume_buy", "0")
                mapped["fee_volume_close"] = source.get("fee_volume_sell", "0")
                mapped["fee_volume_close_today"] = source.get("fee_volume_sell", "0")
            # SimNow commonly returns 0 for close-today even when close has a
            # rate. Treat an all-zero close-today pair as "use close".
            try:
                close_today_money = float(mapped.get("fee_money_close_today") or 0)
                close_today_volume = float(mapped.get("fee_volume_close_today") or 0)
            except ValueError:
                close_today_money = close_today_volume = 0
            if close_today_money == 0 and close_today_volume == 0:
                mapped["fee_money_close_today"] = mapped.get("fee_money_close", "0")
                mapped["fee_volume_close_today"] = mapped.get("fee_volume_close", "0")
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
