"""Export the research's per-minute quote centre (m17 d-grid) for the vol_reversion parity replay.

The research backtest (`scripts/run_d_bt_all.py`) trades each day on the frames of
`data/svi_d/v{fp}/dgrid_{ym}_{yyyymmdd}.npz`. This writes them as one CSV that
`VolRevReplayMain --centre-csv` reads in place of its own centre, so the strategy
engine can be compared with the research trade by trade without the centre's
warm-up history in the way.

    python tools/market-data/export_research_centre.py --root D:/Research/option_market_making_bt \
        --product pl --contract 2612 --out backend/runtime-runner/build/replay/pl2612_centre.csv

Columns: day, ts_ms (epoch ms), F, tau, z, cen_0..cen_{n-1} (on KGRID), slag_0.., sloo_0..
The npz `ts` is local (Asia/Shanghai) time without a zone.
"""
from __future__ import annotations

import argparse
import csv
from pathlib import Path

import numpy as np
import pandas as pd


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", required=True, help="research repository")
    ap.add_argument("--product", required=True)
    ap.add_argument("--contract", required=True, help="yymm, e.g. 2612")
    ap.add_argument("--fp", help="d-grid fingerprint; default: m17/_summary.csv fp_b34")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    root = Path(args.root)
    fp = args.fp
    if not fp:
        summary = pd.read_csv(root / "data" / "bt_all" / "m17" / "_summary.csv", dtype=str)
        row = summary[(summary["product"] == args.product) & (summary["ym"] == args.contract)]
        if row.empty:
            raise SystemExit(f"no m17 run for {args.product}{args.contract}")
        fp = row.iloc[0]["fp_b34"]
    files = sorted((root / "data" / "svi_d" / f"v{fp}").glob(f"dgrid_{args.contract}_*.npz"))
    if not files:
        raise SystemExit(f"no d-grid files under v{fp}")
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    frames = 0
    with out.open("w", newline="") as handle:
        writer = csv.writer(handle)
        header = None
        for path in files:
            day = path.stem.rsplit("_", 1)[1]
            grid = np.load(path)
            local = pd.to_datetime(grid["ts"])
            epoch_ms = (local - pd.Timedelta(hours=8)).astype("int64") // 1_000_000
            if header is None:
                ncen = grid["cen"].shape[1]
                nbk = grid["s_lag"].shape[1]
                header = (["day", "ts_ms", "F", "tau", "z"] + [f"cen_{i}" for i in range(ncen)]
                          + [f"slag_{i}" for i in range(nbk)] + [f"sloo_{i}" for i in range(nbk)])
                writer.writerow(header)
            tau = float(np.asarray(grid["tau"]).ravel()[0])
            for i in range(len(local)):
                writer.writerow([day, int(epoch_ms[i]), repr(float(grid["F"][i])), repr(tau),
                                 repr(float(grid["z"][i]))]
                                + [repr(float(v)) for v in grid["cen"][i]]
                                + [repr(float(v)) for v in grid["s_lag"][i]]
                                + [repr(float(v)) for v in grid["s_loo"][i]])
                frames += 1
    print(f"{frames} frames, {len(files)} days, fingerprint {fp} -> {out}")


if __name__ == "__main__":
    main()
