#!/usr/bin/env python3
"""Compare control-plane open orders/positions with the SimLocal gateway snapshot.

This is a non-trading-hours drill for the T-022 reconciliation gate. It is not
a substitute for CTP venue reconciliation.
"""
import base64
import json
import sys
import urllib.request

CONTROL = "http://127.0.0.1:18081"
SNAPSHOT = sys.argv[1] if len(sys.argv) > 1 else "/var/lib/quantlink-fin/shadow/sim-exchange-snapshot.json"
OPEN = {"NEW", "OPEN", "PARTIAL", "SENT"}


def get(path):
    token = base64.b64encode(b"test_admin:test").decode()
    request = urllib.request.Request(CONTROL + path, headers={"Authorization": "Basic " + token})
    with urllib.request.urlopen(request, timeout=5) as response:
        return json.load(response)


def main():
    venue = json.load(open(SNAPSHOT))
    local = get("/api/v1/reconciliation/local")
    diffs = []

    local_orders = {o["clientOrderId"]: o for o in local["orders"] if o["status"] in OPEN}
    venue_orders = {o["clientOrderId"]: o for o in venue["orders"]}
    for client_id in sorted(set(local_orders) - set(venue_orders)):
        diffs.append(f"missing_at_venue order={client_id}")
    for client_id in sorted(set(venue_orders) - set(local_orders)):
        diffs.append(f"missing_locally order={client_id}")
    for client_id in sorted(set(local_orders) & set(venue_orders)):
        ours = local_orders[client_id]
        theirs = venue_orders[client_id]
        remaining = int(ours["qty"]) - int(ours["filledQty"])
        if int(ours["qty"]) != int(theirs["qty"]):
            diffs.append(f"qty order={client_id} local={ours['qty']} venue={theirs['qty']}")
        if remaining != int(theirs["remaining"]):
            diffs.append(f"remaining order={client_id} local={remaining} venue={theirs['remaining']}")
        if abs(float(ours["price"]) - float(theirs["price"])) > 1e-6:
            diffs.append(f"price order={client_id} local={ours['price']} venue={theirs['price']}")
        if ours["side"] != theirs["side"]:
            diffs.append(f"side order={client_id} local={ours['side']} venue={theirs['side']}")
        if ours["instrumentId"] != theirs["instrumentId"]:
            diffs.append(f"instrument order={client_id} local={ours['instrumentId']} venue={theirs['instrumentId']}")

    local_positions = {
        p["instrumentId"]: int(p["longQty"]) - int(p["shortQty"]) for p in local["positions"]
    }
    venue_positions = {p["instrumentId"]: int(p["netQty"]) for p in venue["positions"]}
    for instrument in sorted(set(local_positions) | set(venue_positions)):
        ours = local_positions.get(instrument, 0)
        theirs = venue_positions.get(instrument, 0)
        if ours != theirs:
            diffs.append(f"position instrument={instrument} local={ours} venue={theirs}")

    print(json.dumps({
        "passed": not diffs,
        "openOrders": len(local_orders),
        "venueOrders": len(venue_orders),
        "positions": len(local_positions),
        "differences": diffs,
    }, ensure_ascii=False, indent=2))
    return 0 if not diffs else 1


if __name__ == "__main__":
    sys.exit(main())
