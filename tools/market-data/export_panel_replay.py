#!/usr/bin/env python3
"""Exports one trading day of one product at L1 for replaying through the panel.

The panel's curve has to be checked on real quotes, not only on the twelve
frames the golden fixture pins down. The natural source is ClickHouse, but its
8123 port is bound to 127.0.0.1 on the 190 host and this workstation cannot open
the SSH tunnel right now. The research worktree already holds the same session
as frame snapshots (`data/l1mult/l1_<product>_<contract>_<day>.parquet`), so this
script reshapes it into a plain CSV the Java side can read without a parquet
dependency.

The output is one row per quote:

    frame,ts_ms,trading_day,code,cp,strike,bid,ask,forward

`frame` is the research snapshot id: all rows sharing it were the market at the
same instant, which is exactly the state a live panel would have received by
then. `forward` rides on every row because the research values each quote
against the forward of its own frame.

    python tools/market-data/export_panel_replay.py \
        --root D:/Research/.claude/worktrees/opt-bt/option_market_making_bt \
        --product al --contract 2610 --day 20260825 \
        --out backend/runtime-runner/build/replay/al2610_20260825.csv
"""
from __future__ import annotations

import argparse
import csv
import sys
from datetime import date
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--product", default="al")
    parser.add_argument("--contract", default="2610")
    parser.add_argument("--day", required=True, help="trading day, yyyymmdd")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))

    import pandas as pd
    from backtest.data import expiry_map

    source = root / "data" / "l1mult" / f"l1_{args.product}_{args.contract}_{args.day}.parquet"
    if not source.exists():
        print(f"missing {source}", file=sys.stderr)
        return 1
    frame = pd.read_parquet(source)
    expiry = expiry_map(args.product)[args.contract]
    trading_day = date(int(args.day[:4]), int(args.day[4:6]), int(args.day[6:]))

    rows = 0
    target = Path(args.out)
    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open("w", encoding="utf-8", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(["frame", "ts_ms", "trading_day", "code", "cp", "strike",
                         "bid", "ask", "forward"])
        for snapshot, group in frame.groupby("frame_id", sort=True):
            ts_ms = int(group["ts_ms"].iloc[0])
            forward = float(group["F"].iloc[0])
            if not forward > 0:
                continue
            for row in group.itertuples(index=False):
                if not (row.bid > 0 or row.ask > 0):
                    continue
                writer.writerow([int(snapshot), ts_ms, args.day, row.code, row.cp,
                                 float(row.K), max(float(row.bid), 0.0),
                                 max(float(row.ask), 0.0), forward])
                rows += 1

    print(f"{rows} quotes, {frame['frame_id'].nunique()} frames, "
          f"expiry {expiry} (trading day {trading_day}) -> {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
