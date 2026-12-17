#!/usr/bin/env python3
"""Generates the golden fixture for the Java port of the scheme-D centre (m17 B34).

The centre and its band calibration must be the research's
`scripts/d_build_v3.py::stage_b34`, so this script runs that very function on
the research's own m17 B2 products (the per-frame instant curves and the
calibration points) and records what it persists: the centre grid and the
band's z / s_lag / s_loo for every frame of the engine days.

To keep the fixture small:

  * only the first `--days` replayed days of the segment are used (warm-start
    days included), and the last `--engine` of them are persisted;
  * every input number is rounded to `DIGITS` significant digits *before* the
    research runs, so both sides see bit-identical inputs;
  * the centre grid is kept for every `CEN_EVERY`-th persisted frame, the band
    profile for all of them.

stage_b34 writes its npz and manifest through `quoting.d_store`; both are
redirected into a temporary directory. The research repo is read-only input.

    python tools/market-data/gen_center_golden.py \
        --root D:/Research/option_market_making_bt \
        --out backend/runtime/src/test/resources/panel/center_golden.json.gz
"""
from __future__ import annotations

import argparse
import gzip
import json
import sys
import tempfile
from pathlib import Path

DIGITS = 9
CEN_EVERY = 7
DEFAULT_SEGMENTS = "pl:2612:4:2,al:2610:3:1"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--out", required=True, help="gzipped JSON fixture to write")
    parser.add_argument("--segments", default=DEFAULT_SEGMENTS,
                        help="product:contract:days:engine,...")
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))

    import numpy as np
    import pandas as pd

    import d_build as db
    import d_build_v3 as v3
    from quoting import d_store

    def rnd(values):
        return np.array([float(f"{v:.{DIGITS}g}") if np.isfinite(v) else v
                         for v in np.asarray(values, float)])

    segments_out = []
    for spec in args.segments.split(","):
        product, ym, n_days, n_eng = spec.split(":")
        plan = v3.plan_segment(product, ym)
        days = plan.all[: int(n_days)]
        eng = days[-int(n_eng):]
        tmp = Path(tempfile.mkdtemp(prefix="center-golden-"))
        frames_in = []
        scols = [f"s_{j}" for j in range(v3.NPAR)]
        for di, tag in enumerate(days):
            fr = pd.read_parquet(d_store.b2_frames_path(plan.fp_b2, ym, tag))
            pt = pd.read_parquet(d_store.b2_points_path(plan.fp_b2, ym, tag))
            for col in scols + ["F"]:
                fr[col] = rnd(fr[col].to_numpy(float))
            for col in ("kk", "loo", "iv"):
                pt[col] = rnd(pt[col].to_numpy(float))
            # x is ks/sqrt(tau) of the rounded ks, as the Java side recomputes it
            pt["x"] = pt["kk"].to_numpy(float) / np.sqrt(np.maximum(pt["tau"].to_numpy(float), 1e-12))
            fr.to_parquet(tmp / f"f_{tag}.parquet", index=False)
            pt.to_parquet(tmp / f"p_{tag}.parquet", index=False)
            by_ts: dict = {}
            for r in pt.itertuples(index=False):
                by_ts.setdefault(int(r.ts), []).append([float(r.kk), float(r.loo), float(r.iv)])
            for r in fr.itertuples(index=False):
                valid = bool(r.valid)
                frames_in.append(dict(
                    day=tag, di=di, ts=int(r.ts), tau=float(pt["tau"].iloc[0]) if len(pt) else None,
                    hasData=bool(r.has_data), valid=valid, normal=bool(valid and r.frame_normal),
                    F=float(r.F) if np.isfinite(r.F) else None,
                    s=[float(getattr(r, c)) for c in scols] if valid else None,
                    pts=by_ts.get(int(r.ts), [])))

        from datetime import date
        from backtest.data import expiry_map
        from quoting.surface_iv import production_tau
        exp = expiry_map(product).get(ym)
        taus = {t: float(production_tau(date(int(t[:4]), int(t[4:6]), int(t[6:])), exp)) for t in days}
        for f in frames_in:
            f["tau"] = taus[f["day"]]

        # run the research's stage_b34 on the rounded copies
        saved = (d_store.b2_frames_path, d_store.b2_points_path, d_store.npz_path,
                 d_store.write_manifest)
        d_store.b2_frames_path = lambda fp, ym_, tag: tmp / f"f_{tag}.parquet"
        d_store.b2_points_path = lambda fp, ym_, tag: tmp / f"p_{tag}.parquet"
        d_store.npz_path = lambda fp, ym_, tag: tmp / f"dgrid_{tag}.npz"
        d_store.write_manifest = lambda *a, **k: None
        try:
            v3.stage_b34(days, product, ym, plan.fp_b2, "golden", eng)
        finally:
            (d_store.b2_frames_path, d_store.b2_points_path, d_store.npz_path,
             d_store.write_manifest) = saved

        expect = []
        for tag in eng:
            npz = np.load(tmp / f"dgrid_{tag}.npz")
            for i in range(len(npz["ts"])):
                item = dict(ts=int(npz["ts"][i]), z=float(npz["z"][i]),
                            sLag=[float(v) for v in npz["s_lag"][i]],
                            sLoo=[float(v) for v in npz["s_loo"][i]])
                if i % CEN_EVERY == 0 or i == len(npz["ts"]) - 1:
                    item["cen"] = [float(v) for v in npz["cen"][i]]
                expect.append(item)
        sig = db.sigma_iv_frac(product)
        segments_out.append(dict(product=product, ym=ym, days=days, engine=eng,
                                 sigmaIv=sig, frames=frames_in, expect=expect))
        print(f"  {product}{ym} days={days} engine={eng} frames={len(frames_in)} "
              f"persisted={len(expect)}", file=sys.stderr)

    payload = dict(source="scripts/d_build_v3.py::stage_b34 (imported, m17 _B34_VER=5)",
                   digits=DIGITS, cenEvery=CEN_EVERY,
                   notes="frames[].s is the instant curve on the 161-point KG grid; "
                         "pts are [kk, loo, mid iv] of the frame's calibration points; "
                         "expect.cen is float32, as the research persists it",
                   segments=segments_out)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    with gzip.open(out, "wt", encoding="utf-8") as handle:
        json.dump(payload, handle, separators=(",", ":"))
    print(f"wrote {out} ({out.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
