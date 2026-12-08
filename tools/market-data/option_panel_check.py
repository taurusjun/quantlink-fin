#!/usr/bin/env python3
"""Checks the option panel end to end against a running control plane.

It reads the stored chain snapshots and reports what the panel would show: how
many options have both sides, what the implied vols look like near the money,
whether any quote is crossed, and whether the snapshots are still being
published.

Everything it needs comes from the environment, so no address or credential is
stored in the repository:

    QF_PANEL_URL       http://host:port      (default http://127.0.0.1:8080)
    QF_PANEL_USER      basic-auth user
    QF_PANEL_PASSWORD  basic-auth password

Usage:
    python tools/market-data/option_panel_check.py
    python tools/market-data/option_panel_check.py --chain ag2701 --seconds 20

Exit codes: 0 every chain looks sane, 1 something to look at, 2 the check could
not run.
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import statistics
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("QF_PANEL_URL", "http://127.0.0.1:8080").rstrip("/")
USER = os.environ.get("QF_PANEL_USER", "")
PASSWORD = os.environ.get("QF_PANEL_PASSWORD", "")

# a snapshot older than this is not being published any more
STALE_MS = 5_000
# the share of a chain's options that should have both sides quoted
MIN_TWO_SIDED = 0.30


def get(path: str) -> object:
    request = urllib.request.Request(BASE + path)
    if USER:
        token = base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()
        request.add_header("Authorization", "Basic " + token)
    with urllib.request.urlopen(request, timeout=10) as response:
        return json.load(response)


def pct(value) -> str:
    return "—" if value is None else f"{value * 100:.2f}%"


def check(chain: dict) -> list[str]:
    problems: list[str] = []
    rows = chain.get("options") or []
    futures = chain.get("futures") or {}
    if not rows:
        return [f"{chain.get('chainId')}: 没有任何期权报价"]
    if not futures.get("mid"):
        problems.append(f"{chain.get('chainId')}: 期货没有双边报价，无法反解 IV")

    both = [row for row in rows if row.get("bidVol") and row.get("askVol")]
    if len(both) < len(rows) * MIN_TWO_SIDED:
        problems.append(
            f"{chain.get('chainId')}: 双边 IV 只有 {len(both)}/{len(rows)}，低于 {MIN_TWO_SIDED:.0%}")
    if any(row["askVol"] < row["bidVol"] for row in both):
        problems.append(f"{chain.get('chainId')}: 存在卖 IV 低于买 IV 的合约")
    if (chain.get("ageMs") or 0) > STALE_MS:
        problems.append(f"{chain.get('chainId')}: 快照已 {chain['ageMs']}ms 未更新")
    if not chain.get("expectedTicks", True) and chain.get("alarms"):
        pass  # a silent futures off-hours is not a fault
    for alarm in chain.get("alarms") or []:
        if alarm.get("code") == "FUTURES_FEED_LOST" and not chain.get("expectedTicks", True):
            continue
        problems.append(f"{chain.get('chainId')}: 告警 {alarm.get('code')} {alarm.get('detail') or ''}".strip())
    return problems


def report(chain: dict) -> None:
    rows = chain.get("options") or []
    futures = chain.get("futures") or {}
    both = [row for row in rows if row.get("bidVol") and row.get("askVol")]
    one_sided = [row for row in rows if (row.get("bid") is None) != (row.get("ask") is None)]
    no_vol = [row for row in rows if not row.get("bidVol") and not row.get("askVol")]
    crossed = [row for row in rows if row.get("crossed")]

    print(f"\n== {chain.get('chainId')} ==")
    print(f"  版本 {chain.get('version')} · 快照龄 {chain.get('ageMs')}ms · "
          f"交易日 {chain.get('tradingDay')} · 到期 {chain.get('expiryDate')} "
          f"({chain.get('years')} 年)")
    print(f"  期货 mid {futures.get('mid')} (买 {futures.get('bid')} / 卖 {futures.get('ask')}) "
          f"· 盘口龄 {futures.get('ageMs')}ms · 逐笔 {futures.get('ticks')}")
    print(f"  期权 {len(rows)} 张：双边 {len(both)}，单边 {len(one_sided)}，无 IV {len(no_vol)}，交叉 {len(crossed)}")

    if both:
        bids = [row["bidVol"] for row in both]
        asks = [row["askVol"] for row in both]
        print(f"  买 IV 中位 {pct(statistics.median(bids))} · 卖 IV 中位 {pct(statistics.median(asks))}")

    mid = futures.get("mid")
    if mid:
        nearest = sorted(rows, key=lambda row: abs(row["strike"] - mid))[:4]
        print("  最近 ATM 的几档：")
        for row in nearest:
            side = "C" if row.get("call") else "P"
            print(f"    {row['strike']:>9} {side}  买 {row.get('bid')}@{row.get('bidQty')} "
                  f"{pct(row.get('bidVol'))}   卖 {row.get('ask')}@{row.get('askQty')} "
                  f"{pct(row.get('askVol'))}   龄 {row.get('ageMs')}ms")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--chain", action="append", default=[],
                        help="chain id to check (default: every stored chain)")
    parser.add_argument("--seconds", type=float, default=0,
                        help="watch for this long, then check again")
    args = parser.parse_args()

    try:
        summaries = get("/api/v1/option-panel")
    except (urllib.error.URLError, ValueError) as ex:
        print(f"cannot read the panel: {ex}", file=sys.stderr)
        return 2
    if not summaries:
        print("控制面还没有任何面板快照：运行侧进程是否在发布？", file=sys.stderr)
        return 1

    wanted = args.chain or [row["chain_id"] for row in summaries]
    problems: list[str] = []
    for chain_id in wanted:
        try:
            chain = get(f"/api/v1/option-panel/{chain_id}")
        except (urllib.error.URLError, ValueError) as ex:
            problems.append(f"{chain_id}: 读取失败 {ex}")
            continue
        report(chain)
        problems.extend(check(chain))

    if args.seconds > 0:
        print(f"\n观察 {args.seconds:.0f} 秒，看版本是否在推进…")
        before = {row["chain_id"]: row.get("version") for row in summaries}
        time.sleep(args.seconds)
        after = {row["chain_id"]: row.get("version")
                 for row in get("/api/v1/option-panel")}
        for chain_id, version in after.items():
            if chain_id in before and version == before[chain_id]:
                problems.append(f"{chain_id}: 版本停在 {version}，运行侧没有发布新内容")

    print()
    if problems:
        print("需要处理：")
        for item in problems:
            print(f"  - {item}")
        return 1
    print("全部链的数据看起来正常。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
