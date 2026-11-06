#!/usr/bin/env python3
"""Parse CTP adapter stdout ticks and POST them to the control plane.

Usage:
  ssh root@190 '/tmp/qf-ctp-live ... --stream 300' | python3 tools/ctp_tick_bridge.py
"""
import base64
import json
import os
import re
import sys
import urllib.request

URL = os.getenv("QF_MARKET_URL", "http://127.0.0.1:8080/api/v1/market/ticks")
USER = os.getenv("QF_CONTROL_USER", "test_admin")
PASSWORD = os.getenv("QF_CONTROL_PASSWORD", "test")
TOKEN = base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()

PATTERN = re.compile(
    r"\[(?:ctp|sim)\] tick (?P<instrument>\S+) last=(?P<last>[0-9.]+) "
    r"bid=(?P<bid>[0-9.]+) ask=(?P<ask>[0-9.]+) "
    r"bidQty=(?P<bidQty>-?[0-9]+) askQty=(?P<askQty>-?[0-9]+) volume=(?P<volume>-?[0-9]+)"
)


def post(tick):
    payload = json.dumps(tick).encode()
    request = urllib.request.Request(
        URL,
        data=payload,
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Basic {TOKEN}",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=2) as response:
            response.read()
    except Exception as exc:  # noqa: BLE001
        print(f"bridge error: {exc}", file=sys.stderr)


def main():
    for line in sys.stdin:
        match = PATTERN.search(line)
        if not match:
            continue
        tick = {
            "instrumentId": match.group("instrument"),
            "lastPrice": float(match.group("last")),
            "bidPrice": float(match.group("bid")),
            "askPrice": float(match.group("ask")),
            "bidQty": max(0, int(match.group("bidQty"))),
            "askQty": max(0, int(match.group("askQty"))),
            "source": "external",
        }
        post(tick)
        print(f"bridged {tick['instrumentId']} {tick['lastPrice']}", flush=True)


if __name__ == "__main__":
    main()
