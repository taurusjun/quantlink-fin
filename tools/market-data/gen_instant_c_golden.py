#!/usr/bin/env python3
"""Generates the golden fixture for the Java port of the instant-C curve.

The panel's fit must reproduce the research repo's `instant_curve` exactly, so the
port is checked against the reference implementation rather than against my own
reading of it. This script replays the same L1 parquet files the report uses and
dumps, for a handful of frames:

  * the raw quotes handed to the fitter (cp, K, bid, ask, F) and tau
  * the merged points after merge_cp + classify, with their weights
  * the warm start `prev` that frame received
  * every output field of instant_curve, including s_raw and s_inst on the
    161-point KG grid

The Java test then rebuilds the points from the quotes, fits with the given warm
start and compares curve for curve. Emitting `prev` per frame means a divergence
in one frame cannot silently poison the next: every frame is checked against the
reference instead of against the previous Java frame.

The research repo is read-only reference input. Nothing is written there.

    python tools/market-data/gen_instant_c_golden.py \
        --root D:/Research/.claude/worktrees/opt-bt/option_market_making_bt \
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


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--out", required=True, help="JSON fixture to write")
    parser.add_argument("--product", default="al")
    parser.add_argument("--contract", default="2610")
    parser.add_argument("--days", default="20260825,20260917")
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))

    import numpy as np
    import pandas as pd

    from backtest.data import expiry_map
    from quoting import c_smile
    from quoting.live_smile import SmileParams, classify, alpha_of_dt
    from quoting.sessions import day_seconds, session_seconds, in_session as _in_session
    from quoting.surface_iv import production_tau
    from fit_history import points_from_raw
    from fit_history_svi_l1 import load_day_l1, frame_points_rowF

    # These mirror make_d_band_html.py verbatim. If the reference changes, this
    # script has to change with it — the fixture is only as good as the match.
    KG = np.asarray(c_smile.KGRID, float)
    TAU0 = 0.082
    SPREAD_CAP0 = 0.005
    MED_SP_CAP0 = 0.0035
    NORM_N_LIQ = 10
    NORM_SIDE = 3
    NORM_N_ATM = 5
    ENV = dict(step=60.0, max_f_age=60.0, carry_age=0.0)
    CFG = dict(lam=1e-3, gate_n=int(c_smile.NB + 2), min_side=2,
               clip_iv=0.02, h0=5, alpha_dom=True,
               tau0=TAU0, spread_cap0=SPREAD_CAP0, med_sp_cap0=MED_SP_CAP0,
               norm_n_liq=NORM_N_LIQ, norm_side=NORM_SIDE, norm_n_atm=NORM_N_ATM)
    KP = SmileParams(a_spread_cap=0.05, ema_half_life_s=1.0 * day_seconds(args.product),
                     spread_drop_cap=0.05, wmin_nonneg=True)

    def _g_arr(k, w):
        k = np.asarray(k, float); w = np.maximum(np.asarray(w, float), 1e-12)
        w1 = np.gradient(w, k); w2 = np.gradient(w1, k)
        return ((1.0 - k * w1 / (2.0 * w)) ** 2
                - w1 ** 2 / 4.0 * (1.0 / w + 0.25) + w2 / 2.0)

    def shrink_dom(kchk, wraw_chk, c, dom_mask, n_grid=21):
        d = c_smile.c_delta(kchk, c)
        g_raw = _g_arr(kchk, wraw_chk)
        if not dom_mask.any():
            return 1.0
        crit = min(float(g_raw[dom_mask].min()), 0.0) - 1e-9
        for a in np.linspace(1.0, 0.0, n_grid):
            if float(_g_arr(kchk, wraw_chk + a * d)[dom_mask].min()) >= crit:
                return float(a)
        return 0.0

    def instant_curve(sel, tau, prev, p, cfg):
        """Copied from scripts/tmp/make_d_band_html.py; kept identical on purpose."""
        from quoting.svi_smile import fit_svi, svi_w
        out = dict(ok=False, res_off=True, alpha=1.0, n_used=0, n_atm=0,
                   params=None, ks=np.array([]), iv=np.array([]), hs=np.array([]),
                   s_raw=None, s_inst=None, c_raw=None,
                   frame_normal=False, n_liq=0, n_liq_l=0, n_liq_r=0,
                   med_sp=np.nan, med_cap=np.nan)
        if len(sel) < 4:
            return out
        fr = fit_svi(sel, tau, prev=prev, p=p)
        params = np.asarray(fr.params, float)
        ok = bool(np.all(np.isfinite(params)))
        out["ok"] = ok; out["params"] = params
        mkt = [(q.x * np.sqrt(tau), q.iv, q.spread_iv) for q in sel if np.isfinite(q.iv)]
        if mkt:
            out["ks"] = np.array([m[0] for m in mkt], float)
            out["iv"] = np.array([m[1] for m in mkt], float)
            out["hs"] = 0.5 * np.array([m[2] for m in mkt], float)
        if not ok:
            return out
        w_raw = svi_w(KG, params)
        out["s_raw"] = np.sqrt(np.maximum(w_raw, 1e-12) / tau)
        ks, iv, hsv = out["ks"], out["iv"], out["hs"]
        if ks.size == 0:
            out["s_inst"] = out["s_raw"].copy(); return out
        spread = 2.0 * hsv
        scale = float(np.sqrt(cfg["tau0"] / max(tau, 1e-6)))
        sc = cfg["spread_cap0"] * scale
        mc = cfg["med_sp_cap0"] * scale
        liq = spread <= sc
        dom = np.abs(ks) <= c_smile.DOM
        out["n_used"] = int(dom.sum()); out["n_atm"] = int((np.abs(ks) <= 0.05).sum())
        n_left = int((ks[dom] < 0).sum()); n_right = int((ks[dom] > 0).sum())
        out["n_liq"] = int(liq.sum())
        out["n_liq_l"] = int((liq & (ks < 0)).sum())
        out["n_liq_r"] = int((liq & (ks > 0)).sum())
        out["med_sp"] = float(np.median(spread)) if spread.size else np.inf
        out["med_cap"] = mc
        frame_normal = (out["n_liq"] >= cfg["norm_n_liq"]
                        and out["n_liq_l"] >= cfg["norm_side"]
                        and out["n_liq_r"] >= cfg["norm_side"]
                        and out["n_atm"] >= cfg["norm_n_atm"]
                        and out["med_sp"] <= mc)
        out["frame_normal"] = bool(frame_normal)
        tech_ok = (out["n_used"] >= cfg["gate_n"]
                   and n_left >= cfg["min_side"] and n_right >= cfg["min_side"])
        gate_ok = tech_ok and frame_normal
        c = None
        if gate_ok:
            w_ref = svi_w(ks, params)
            c, _ = c_smile.fit_c(w_ref, ks, iv, tau, lam=cfg["lam"])
        if c is None:
            out["s_inst"] = out["s_raw"].copy(); return out
        out["c_raw"] = c
        wraw_chk = np.maximum(svi_w(c_smile.KCHK, params), 1e-12)
        alpha = shrink_dom(c_smile.KCHK, wraw_chk, c, np.abs(c_smile.KCHK) <= c_smile.DOM) \
            if cfg.get("alpha_dom", True) else c_smile.shrink(c_smile.KCHK, wraw_chk, c)
        delta = alpha * c_smile.c_delta(KG, c)
        cap = cfg["clip_iv"] * 2.0 * np.sqrt(np.maximum(w_raw, 1e-12) * tau)
        delta = np.clip(delta, -cap, cap)
        w_inst = np.maximum(w_raw + delta, 1e-12)
        out.update(res_off=False, alpha=float(alpha), s_inst=np.sqrt(w_inst / tau))
        return out

    def num(value):
        # NaN is not JSON; a one-sided point has no vol and no spread
        return float(value) if value is not None and np.isfinite(value) else None

    exp_all = expiry_map(args.product)
    wanted = [d for d in args.days.split(",") if d]
    frames_out = []
    prev_params = None
    day_s = float(day_seconds(args.product))

    for di, tag in enumerate(wanted):
        d = date(int(tag[:4]), int(tag[4:6]), int(tag[6:]))
        exp = exp_all.get(args.contract)
        tau = production_tau(d, exp)
        opt, frames = load_day_l1(args.product, d, args.contract)
        fts = np.asarray(frames["ts"].values, dtype="datetime64[ns]").astype("int64")
        fmid = frames["F"].values
        grid = pd.date_range(opt["ts"].min().ceil("60s"), opt["ts"].max().floor("60s"),
                             freq=f"{ENV['step']}s")
        grid = pd.DatetimeIndex([t for t in grid if _in_session(t, args.product)])
        c_ts = np.asarray(opt["ts"].values, dtype="datetime64[ns]").astype("int64")
        c_code = opt["code"].to_numpy(); c_cp = opt["cp"].to_numpy()
        c_K = opt["K"].to_numpy(float); c_bid = opt["bid"].to_numpy(float)
        c_ask = opt["ask"].to_numpy(float); c_F = opt["F"].to_numpy(float)
        latest = {}; ptr = 0; n_fr = 0; taken = 0
        for T in grid:
            Tn = np.datetime64(T, "ns").astype("int64")
            k = int(np.searchsorted(fts, Tn, side="right")) - 1
            if k < 0 or (Tn - fts[k]) / 1e9 > ENV["max_f_age"]:
                continue
            F = float(fmid[k])
            if not F > 0:
                continue
            while ptr < len(c_ts) and c_ts[ptr] <= Tn:
                latest[c_code[ptr]] = ptr; ptr += 1
            if not latest:
                continue
            sel_rows = []
            for pos in latest.values():
                if ENV["carry_age"] > 0 and (Tn - c_ts[pos]) / 1e9 > ENV["carry_age"]:
                    continue
                sel_rows.append((c_cp[pos], c_K[pos], c_bid[pos], c_ask[pos], c_F[pos]))
            if not sel_rows:
                continue
            raw = frame_points_rowF(sel_rows, tau, KP, F)
            pts = points_from_raw(raw, F, KP)
            sel, _st = classify(pts, KP)

            ii = instant_curve(sel, tau, prev_params, KP, CFG)
            prev_in = None if prev_params is None else prev_params.tolist()
            if ii["ok"] and ii["params"] is not None:
                prev_params = ii["params"].copy()
            n_fr += 1
            if n_fr <= SKIP_HEAD or taken >= PER_DAY:
                continue
            # Keep the first frame of each of these kinds, plus evenly spaced
            # normal frames, so the fixture covers both branches of the gate.
            wanted_kind = None
            if not ii["ok"]:
                wanted_kind = "fit_failed"
            elif ii["s_raw"] is None:
                wanted_kind = "no_raw"
            elif ii["res_off"]:
                wanted_kind = "res_off"
            elif ii["alpha"] < 0.999:
                # the Durrleman shrink actually bit: without such a frame the
                # alpha path would pass the test by never being taken
                wanted_kind = "shrunk"
            elif ii["c_raw"] is None and ii["frame_normal"]:
                wanted_kind = "no_c"
            if wanted_kind and any(f["kind"] == wanted_kind for f in frames_out
                                   if f["day"] == tag):
                continue
            if wanted_kind is None and (n_fr - SKIP_HEAD) % 25 != 0:
                continue
            frames_out.append(dict(
                day=tag, kind=wanted_kind or "normal", tau=float(tau), forward=F,
                rows=[[str(cp), float(K), float(bid), float(ask), float(Fq)]
                      for cp, K, bid, ask, Fq in sel_rows],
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
                    nLiq=int(ii["n_liq"]), nLiqL=int(ii["n_liq_l"]),
                    nLiqR=int(ii["n_liq_r"]), medSp=num(ii["med_sp"]),
                    medCap=num(ii["med_cap"]),
                    params=None if ii["params"] is None else [float(v) for v in ii["params"]],
                    cRaw=None if ii["c_raw"] is None else [float(v) for v in ii["c_raw"]],
                    sRaw=None if ii["s_raw"] is None else [float(v) for v in ii["s_raw"]],
                    sInst=None if ii["s_inst"] is None else [float(v) for v in ii["s_inst"]],
                    ks=[num(v) for v in ii["ks"]], iv=[num(v) for v in ii["iv"]],
                    hs=[num(v) for v in ii["hs"]])))
            taken += 1
        print(f"  {tag} tau={tau:.4f} {n_fr} frames, kept {taken}", file=sys.stderr)

    payload = dict(
        source="scripts/tmp/make_d_band_html.py::instant_curve (copied verbatim)",
        product=args.product, contract=args.contract, days=wanted,
        config=dict(tau0=TAU0, spreadCap0=SPREAD_CAP0, medSpCap0=MED_SP_CAP0,
                    normNLiq=NORM_N_LIQ, normSide=NORM_SIDE, normNAtm=NORM_N_ATM,
                    lam=CFG["lam"], gateN=CFG["gate_n"], minSide=CFG["min_side"],
                    clipIv=CFG["clip_iv"], aSpreadCap=0.05, spreadDropCap=0.05,
                    wminNonneg=True),
        notes="every sRaw/sInst array is sampled on the 161 point KG grid "
              "ln(0.80)..ln(1.20)",
        frames=frames_out)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(payload), encoding="utf-8")
    print(f"wrote {len(frames_out)} frames to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
