#!/usr/bin/env python3
"""Exports trading days of one option chain at L1 for replaying through the panel.

The panel's curve and centre have to be checked on real quotes, not only on
the frames the golden fixtures pin down. The natural source is ClickHouse, but
its 8123 port is bound to 127.0.0.1 on the 190 host and this workstation cannot
open the SSH tunnel right now. The research checkout already holds the same
sessions as frame snapshots (`data/l1mult/` and, for the warm-up days of a
segment, `data/l1mult_warm/`), so this script reshapes them into a plain CSV
the Java side can read without a parquet dependency.

The CSV has one row per quote:

    frame,ts_ms,trading_day,code,cp,strike,bid,ask,forward

`frame` is the research snapshot id: all rows sharing it were the market at the
same instant, which is exactly the state a live panel would have received by
then. `ts_ms` is real epoch milliseconds (the research's own column is Beijing
wall-clock time written as UTC and is shifted back by eight hours). `forward` rides on every row because the research values each quote
against the forward of its own frame. Frame ids are made unique across days.

Next to it, `<out>.meta.json` carries what the panel would otherwise get from
the control plane: the chain id, the expiry, the trading calendar and the
intraday phases (from the research's `quoting/sessions.py`). For the strategy
replay (`VolRevReplayMain`) it also carries, per exported day, the futures'
previous settlement price (`preSettle`, the anchor of the day's fixed pool),
its settlement price (`futSettle`) and the futures price tick (`futTick`).

    # one day
    python tools/market-data/export_panel_replay.py --root <research> \
        --product al --contract 2610 --days 20260825 \
        --out backend/runtime-runner/build/replay/al2610_20260825.csv
    # the research segment's whole plan, warm-up days included
    python tools/market-data/export_panel_replay.py --root <research> \
        --product pl --contract 2612 --days segment \
        --out backend/runtime-runner/build/replay/pl2612.csv
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
from datetime import date
from pathlib import Path

# The research stores Beijing wall-clock time as if it were UTC (`ts_ms` of
# 21:00:00 is 21:00 in Shanghai). The panel keys sessions, trading days and
# centre minutes on real epoch milliseconds, so the export shifts it back.
BEIJING_MS = 8 * 3600 * 1000


def phases_of(product: str, sessions) -> list[dict]:
    """The research session table as the panel's phases, breaks included."""
    spans = sorted(sessions.PRODUCT_SESSIONS[product], key=lambda s: (s[0] < 18 * 60, s[0]))
    merged: list[list[int]] = []
    for start, end in spans:
        # a night that runs past midnight is two research spans: 21:00-24:00, 00:00-01:00
        if merged and merged[-1][1] == 24 * 60 and start == 0:
            merged[-1][1] = end
            continue
        merged.append([start, end])

    def hhmm(minutes: int) -> str:
        minutes %= 24 * 60
        return f"{minutes // 60:02d}:{minutes % 60:02d}"

    out = []
    previous_end = None
    for start, end in merged:
        if previous_end is not None and start > previous_end and start >= 9 * 60:
            out.append(dict(type="BREAK", start=hhmm(previous_end), end=hhmm(start), tradable=False))
        night = start >= 18 * 60
        out.append(dict(type="NIGHT" if night else "DAY", start=hhmm(start), end=hhmm(end),
                        tradable=True))
        previous_end = None if night else end
    return out


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--product", default="al")
    parser.add_argument("--contract", default="2610")
    parser.add_argument("--days", required=True,
                        help="comma separated yyyymmdd, or 'segment' for the research plan")
    parser.add_argument("--out", required=True)
    parser.add_argument("--option-tick", type=float, default=None,
                        help="the options' price tick the centre's band uses; defaults to the "
                             "research's quoting.d_center.OPT_TICK, so a replay is compared "
                             "with the research on the tick the research ran with")
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))

    import pandas as pd
    from backtest.data import expiry_map, fut_settle_on, prev_settle, tick_sizes
    from quoting import sessions
    from quoting.d_center import OPT_TICK

    if args.days == "segment":
        import d_build_v3 as v3
        calendar = list(v3.plan_segment(args.product, args.contract).all)
        days = calendar
    else:
        days = [d.strip() for d in args.days.split(",") if d.strip()]
        calendar = days

    expiry = expiry_map(args.product)[args.contract]
    target = Path(args.out)
    target.parent.mkdir(parents=True, exist_ok=True)

    rows = 0
    frames = 0
    exported = []
    evenings: set[str] = set()
    with target.open("w", encoding="utf-8", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(["frame", "ts_ms", "trading_day", "code", "cp", "strike",
                         "bid", "ask", "forward"])
        for day in days:
            name = f"l1_{args.product}_{args.contract}_{day}.parquet"
            source = next((p for p in (root / "data" / "l1mult" / name,
                                       root / "data" / "l1mult_warm" / name) if p.exists()), None)
            if source is None:
                print(f"missing {name}; the replay skips {day}", file=sys.stderr)
                continue
            exported.append(day)
            frame = pd.read_parquet(source)
            # the research's own loader (fit_history_svi_l1.load_day_l1): the last
            # tick of a contract within a frame wins, and rows go in (ts, code) order;
            # the order decides which contract a merged strike takes its k from
            frame = (frame.sort_values(["ts", "ts_ms"])
                     .drop_duplicates(["frame_id", "code"], keep="last")
                     .sort_values(["ts", "code"], kind="stable"))
            # The night session of `day` opens on an earlier evening. The panel
            # finds a night's trading day through that evening, so the evening
            # has to be in the calendar even when it falls before the segment.
            first = pd.Timestamp(int(frame["ts_ms"].min()), unit="ms")
            if first.hour >= 18:
                evenings.add(first.strftime("%Y%m%d"))
            for _, group in frame.groupby("frame_id", sort=False):
                ts_ms = int(group["ts_ms"].iloc[0]) - BEIJING_MS
                forward = float(group["F"].iloc[0])
                if not forward > 0:
                    continue
                for row in group.itertuples(index=False):
                    # a row with neither side is kept: it is the contract's
                    # latest state and takes its old quote out of the frame
                    writer.writerow([frames, ts_ms, day, row.code, row.cp,
                                     float(row.K), max(float(row.bid), 0.0),
                                     max(float(row.ask), 0.0), forward])
                    rows += 1
                frames += 1

    pre_settle, fut_settle = {}, {}
    for day in exported:
        d = date(int(day[:4]), int(day[4:6]), int(day[6:]))
        try:
            pre_settle[day] = prev_settle(d, args.contract, args.product, fetch=False)
            fut_settle[day] = fut_settle_on(args.contract, d, args.product, fetch=False)
        except Exception as ex:          # the panel replay does not need them
            print(f"no settlement prices for {day}: {ex}", file=sys.stderr)
    try:
        fut_tick = float(tick_sizes(args.product)[0])
    except Exception as ex:
        print(f"no futures tick for {args.product}: {ex}", file=sys.stderr)
        fut_tick = None

    meta = dict(product=args.product, contract=args.contract,
                chainId=f"{args.product}{args.contract}",
                expiry=date.fromisoformat(str(expiry)[:10]).isoformat()
                if not isinstance(expiry, date) else expiry.isoformat(),
                days=exported, calendar=sorted(set(calendar) | evenings),
                phases=phases_of(args.product, sessions),
                optionTick=args.option_tick if args.option_tick is not None else float(OPT_TICK),
                preSettle=pre_settle, futSettle=fut_settle, futTick=fut_tick)
    meta_path = target.with_name(target.name + ".meta.json")
    meta_path.write_text(json.dumps(meta, indent=1), encoding="utf-8")
    print(f"{rows} quotes, {frames} frames, {len(exported)} days, expiry {meta['expiry']} "
          f"-> {target} (+ {meta_path.name})")
    return 0 if exported else 1


if __name__ == "__main__":
    sys.exit(main())
