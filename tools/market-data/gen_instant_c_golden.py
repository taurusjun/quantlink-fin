#!/usr/bin/env python3
"""Generates the golden fixture for the Java port of the instant-C curve (m17).

The panel's fit must reproduce the research repo's B1 + B2 stages exactly
(`scripts/d_build.py::fit_b1` and `b2_residual`), so the port is checked
against the reference implementation itself: this script imports it, it does
not carry a copy. It replays the same L1 parquet the research uses and dumps,
for a handful of frames per day:

  * the raw quotes handed to the fitter (cp, K, bid, ask, F) and tau
  * the merged points after merge_cp + classify, with their weights
  * the warm start `prev` and the thin-gate reference `spRef` that frame received
  * every output of b2_residual: gate counters, alpha, s_raw, s_inst on the
    161-point KG grid, and the in-domain points with their leave-one-out errors

`spRef` is the median of every earlier frame's med_sp/scale on the replayed
days (d_build_v3.stage_b2), taken once THIN_MIN_HIST frames exist. A thin
product (pl) covers the relative gate, al the absolute one.

The research repo is read-only reference input. Nothing is written there.

    python tools/market-data/gen_instant_c_golden.py \
        --root D:/Research/option_market_making_bt \
        --out backend/runtime/src/test/resources/panel/instant_c_golden.json
"""
from __future__ import annotations

import argparse
import json
import sys
from datetime import date
from pathlib import Path

# How many reference frames to keep from each sampled day.
PER_DAY = 6
# Frames are taken from the middle of the session, so no auction edge effects.
SKIP_HEAD = 3
# product:contract:day,day,...
DEFAULT_SEGMENTS = "al:2610:20260825,20260917;pl:2612:20261009,20261016"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--out", required=True, help="JSON fixture to write")
    parser.add_argument("--segments", default=DEFAULT_SEGMENTS)
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))

    import numpy as np

    import d_build as db
    import d_build_v3 as v3
    from backtest.data import expiry_map
    from quoting.surface_iv import production_tau

    def num(value):
        # NaN is not JSON; a one-sided point has no vol and no spread
        return float(value) if value is not None and np.isfinite(value) else None

    def nums(values):
        return [num(v) for v in values]

    frames_out = []
    for segment in args.segments.split(";"):
        product, contract, days = segment.split(":")
        exp = expiry_map(product).get(contract)
        prev_params = None
        sp_hist: list[float] = []
        for tag in days.split(","):
            d = date(int(tag[:4]), int(tag[4:6]), int(tag[6:]))
            tau = production_tau(d, exp)
            n_fr = 0
            taken = 0
            for _T, _Tn, F, sel in v3._iter_frames(product, contract, tag, exp):
                if sel is None:
                    continue
                prev_in = None if prev_params is None else prev_params.tolist()
                ok, params = db.fit_b1(sel, tau, prev_params, db.KP)
                if ok and params is not None:
                    prev_params = params.copy()
                sp_ref = float(np.median(sp_hist)) if len(sp_hist) >= db.THIN_MIN_HIST else None
                cfg = db.CFG if sp_ref is None else dict(db.CFG, sp_ref=sp_ref)
                ii = db.b2_residual(sel, tau, params if ok else None, cfg)
                if np.isfinite(ii["med_sp"]) and ii["scale"] > 0:
                    sp_hist.append(float(ii["med_sp"]) / float(ii["scale"]))
                n_fr += 1
                if n_fr <= SKIP_HEAD or taken >= PER_DAY:
                    continue
                # Keep the first frame of each kind, plus evenly spaced normal
                # frames, so the fixture covers every branch of the gate.
                kind = None
                if not ii["ok"]:
                    kind = "fit_failed"
                elif ii["res_off"]:
                    kind = "res_off"
                elif ii["alpha"] < 0.999:
                    kind = "shrunk"
                if kind and any(f["kind"] == kind and f["day"] == tag for f in frames_out):
                    continue
                if kind is None and (n_fr - SKIP_HEAD) % 25 != 0:
                    continue
                # the gate is only evaluated once the skeleton exists
                gated = bool(ii["ok"] and ii["s_raw"] is not None and ii["ks"].size)
                med_cap = None
                if gated:
                    base = db.MED_SP_CAP0
                    if ii["thin"]:
                        base = max(db.MED_SP_CAP0, db.THIN_REL * sp_ref)
                    med_cap = ii["scale"] * base
                ks = ii["ks"]
                liq_cap = None
                if gated:
                    base = db.SPREAD_CAP0
                    if ii["thin"]:
                        base = max(db.SPREAD_CAP0, db.THIN_REL * sp_ref)
                    liq_cap = ii["scale"] * base
                liq = (2.0 * ii["hs"] <= liq_cap) if liq_cap is not None else np.zeros(ks.size, bool)
                frames_out.append(dict(
                    product=product, day=tag, kind=kind or "normal", tau=float(tau), forward=F,
                    spRef=sp_ref,
                    rows=[[str(q[0]), float(q[1]), float(q[2]), float(q[3]), float(q[4])]
                          for q in _rows(v3, product, contract, tag, exp, _T)],
                    points=[dict(K=num(q.K), x=num(q.x), iv=num(q.iv),
                                 spreadIv=num(q.spread_iv), kind=q.kind,
                                 isCall=bool(q.is_call), w=num(q.w),
                                 lower=num(q.lower), upper=num(q.upper))
                            for q in sel],
                    prevIn=prev_in,
                    expect=dict(
                        ok=bool(ii["ok"]), resOff=bool(ii["res_off"]),
                        alpha=float(ii["alpha"]), nUsed=int(ii["n_used"]),
                        nAtm=int(ii["n_atm"]), frameNormal=bool(ii["frame_normal"]),
                        thin=bool(ii["thin"]),
                        nLiq=int(liq.sum()), nLiqL=int((liq & (ks < 0)).sum()),
                        nLiqR=int((liq & (ks > 0)).sum()),
                        medSp=num(ii["med_sp"]), medCap=med_cap,
                        sRaw=None if ii["s_raw"] is None else [float(v) for v in ii["s_raw"]],
                        sInst=None if ii["s_inst"] is None else [float(v) for v in ii["s_inst"]],
                        ks=nums(ks), iv=nums(ii["iv"]), hs=nums(ii["hs"]),
                        ksDom=nums(ii["ks_dom"]), ivDom=nums(ii["iv_dom"]),
                        looDom=nums(ii["loo_dom"]))))
                taken += 1
            print(f"  {product}{contract} {tag} tau={tau:.4f} {n_fr} frames, kept {taken}, "
                  f"spRef={np.median(sp_hist) if sp_hist else float('nan'):.5f}", file=sys.stderr)

    payload = dict(
        source="scripts/d_build.py::fit_b1 + b2_residual (imported, m17)",
        segments=args.segments,
        notes="every sRaw/sInst array is sampled on the 161 point KG grid ln(0.80)..ln(1.20)",
        frames=frames_out)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(payload), encoding="utf-8")
    print(f"wrote {len(frames_out)} frames to {out}")
    return 0


_ROW_CACHE: dict = {}


def _rows(v3, product, contract, tag, exp, at):
    """The quote rows the frame at `at` saw, rebuilt the way `_iter_frames` builds them."""
    import numpy as np
    import d_build as db
    from fit_history_svi_l1 import load_day_l1

    key = (product, contract, tag)
    if key not in _ROW_CACHE:
        d = date(int(tag[:4]), int(tag[4:6]), int(tag[6:]))
        opt, _frames = load_day_l1(product, d, contract)
        _ROW_CACHE[key] = opt
    opt = _ROW_CACHE[key]
    tn = np.datetime64(at, "ns").astype("int64")
    c_ts = np.asarray(opt["ts"].values, dtype="datetime64[ns]").astype("int64")
    upto = opt.iloc[: int(np.searchsorted(c_ts, tn, side="right"))]
    latest = upto.groupby("code", sort=False).tail(1)
    # _iter_frames keeps dict insertion order: first appearance of each code
    first = upto.drop_duplicates("code")["code"].tolist()
    by_code = {r.code: r for r in latest.itertuples(index=False)}
    return [(by_code[c].cp, by_code[c].K, by_code[c].bid, by_code[c].ask, by_code[c].F)
            for c in first]


if __name__ == "__main__":
    sys.exit(main())
