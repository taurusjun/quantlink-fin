#!/usr/bin/env python3
"""Exports the per-product IV-change prior the centre's band floors come from.

The research sets the band's sigma floors from each product's robust sigma of
the daily change of its 1M ATM implied vol (`data/portfolio_prior/
iv_prior_all.parquet`, column `sigma_iv`, in vol points):

    floor_lag = max(2e-4, 0.25 * sigma_iv / 100)
    floor_loo = max(2e-4, 0.03 * sigma_iv / 100)

The panel reads the same numbers from `backend/runtime/src/main/resources/panel/
iv_prior.csv`. Re-run this script whenever the research refreshes the prior;
the research repo is read-only input, nothing is written there.

    python tools/market-data/export_iv_prior.py \
        --root D:/Research/option_market_making_bt \
        --out backend/runtime/src/main/resources/panel/iv_prior.csv
"""
from __future__ import annotations

import argparse
import math
import sys
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--out", required=True, help="CSV to write")
    args = parser.parse_args()

    import pandas as pd

    source = Path(args.root) / "data" / "portfolio_prior" / "iv_prior_all.parquet"
    frame = pd.read_parquet(source)
    rows = []
    for product, value in frame["sigma_iv"].items():
        value = float(value)
        if not math.isfinite(value) or value <= 0:
            print(f"skip {product}: sigma_iv={value}", file=sys.stderr)
            continue
        rows.append((str(product).lower(), value))
    rows.sort()
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write("# sigma_iv: robust sigma of the daily change of 1M ATM IV, vol points\n")
        handle.write("# source: research data/portfolio_prior/iv_prior_all.parquet\n")
        handle.write("product,sigma_iv\n")
        for product, value in rows:
            handle.write(f"{product},{value!r}\n")
    print(f"wrote {len(rows)} products to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
