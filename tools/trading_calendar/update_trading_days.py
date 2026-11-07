#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""update_trading_days.py — 交易日历更新工具 (add-trading-days-updater)

更新 backend/control-plane/src/main/resources/trading_days.txt (每行一个 8 位日期 YYYYMMDD, 升序)。

数据源:
  唯一路径  周一~周五 − 内嵌节假日列表 (HOLIDAYS), 推算结果需人工核对 (退出码 2)

  ⚠️ 2026-10-20 更正：旧版曾把 `https://www.shfe.com.cn/data/calendar/calendar_<YYYY>.dat`
  当作交易日历 —— **它是错误的来源**。该接口是上期所的「合约业务事件日历」：
  只有发生合约上市/最后交易日/个人持仓强平/保证金调整的日期才有记录
  （字段 tradeExit/tradeOnBoard/tradeLastDate/tradeAdjust...），
  2026 全年仅 134 条（真实交易日约 244 天）⇒ 生成的文件千疮百孔
  （2025 缺 94 天、2026 缺 105 天，含 10-13/14、10-20/21/22），
  门控把正常交易日当成节假日拒启。已删除该取数路径，只用推算。

用法:
  python3 update_trading_days.py                  # 更新到当年+1 年底 (写文件)
  python3 update_trading_days.py --year 2027      # 更新到指定年份年底
  python3 update_trading_days.py --check          # 只报告覆盖范围与缺口, 不写文件
  python3 update_trading_days.py --file PATH      # 指定日历文件路径

退出码: 0=成功无缺口  1=--check 发现缺口  2=降级推算需人工核对  3=写失败
"""

import argparse
import datetime as dt
import json
import re
import sys
import urllib.request
from pathlib import Path

# ---------------------------------------------------------------------------
# 官方节假日休市表 (含元旦/春节/清明/五一/端午/中秋/国庆; 期交所随国务院安排休市,
# 调休上班的周末交易所同样休市 → 一律排除全部周末即可, 无需单独处理调休)
# 每年 12 月 SHFE 发布下一年度日历公告后, 人工核对并更新此表。
# 格式: 年份 -> [休市日(YYYYMMDD) ...]  (仅列工作日位置的休市日, 周末不必列)
# ---------------------------------------------------------------------------
HOLIDAYS = {
    2025: [
        "20250101",                                              # 元旦
        "20250128", "20250129", "20250130", "20250131",           # 春节
        "20250203", "20250204",
        "20250404",                                              # 清明
        "20250501", "20250502", "20250505",                      # 劳动节
        "20250602",                                              # 端午
        "20251001", "20251002", "20251003", "20251006",           # 国庆+中秋
        "20251007", "20251008",
    ],
    2026: [
        "20260101", "20260102",                                  # 元旦
        "20260216", "20260217", "20260218", "20260219", "20260220",  # 春节
        "20260223",
        "20260406",                                              # 清明
        "20260501",                                              # 劳动节
        "20260619",                                              # 端午
        "20260925",                                              # 中秋
        "20261001", "20261002", "20261005", "20261006", "20261007",  # 国庆
    ],
    2027: [],  # 官方未发布 (2026-12 月公告后人工更新)
}

SHFE_URL = "https://www.shfe.com.cn/data/calendar/calendar_{year}.dat"
UA = ("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
      "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36")


def fetch_shfe_year(year: int) -> list[str]:
    """抓取 SHFE 官方某年交易日列表; 失败返回 [] (调用方走降级)。"""
    url = SHFE_URL.format(year=year)
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            if resp.status != 200:
                return []
            data = json.loads(resp.read().decode("utf-8", "replace"))
    except Exception as exc:  # 网络错误 / 404 / JSON 解析失败 → 降级
        print(f"[WARN] SHFE {year} 日历抓取失败 ({exc}), 该年份走降级推算")
        return []
    dates = sorted({
        str(item.get("tradeDate", "")).strip()
        for item in data
        if item.get("tradeDate")
    })
    return [d for d in dates if re.fullmatch(r"\d{8}", d)]


def fetch_online_holidays(year: int) -> set[str] | None:
    """从 timor.tech 公共节假日 API 抓取法定休市日。

    返回 None 表示抓取失败，调用方回退到内嵌 HOLIDAYS。
    只保留 holiday=true 的日期；补班日（holiday=false）仍按周末规则处理。
    """
    url = f"https://timor.tech/api/holiday/year/{year}"
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            if resp.status != 200:
                return None
            data = json.loads(resp.read().decode("utf-8", "replace"))
    except Exception as exc:
        print(f"[WARN] 在线节假日 {year} 抓取失败 ({exc}), 回退 HOLIDAYS")
        return None
    result: set[str] = set()
    for item in (data.get("holiday") or {}).values():
        if item.get("holiday") and item.get("date"):
            result.add(str(item["date"]).replace("-", ""))
    return result or None


def infer_year(year: int, holidays: set[str] | None = None) -> list[str]:
    """推算: 该年所有周一~周五 − 节假日。"""
    blocked = holidays if holidays is not None else set(HOLIDAYS.get(year, []))
    days, cur = [], dt.date(year, 1, 1)
    while cur.year == year:
        if cur.weekday() < 5 and cur.strftime("%Y%m%d") not in blocked:
            days.append(cur.strftime("%Y%m%d"))
        cur += dt.timedelta(days=1)
    return days


def build_range(first_year: int, last_year: int,
                online: bool = False) -> tuple[list[str], list[int]]:
    """构建 [first_year..last_year] 交易日全集。返回 (日期列表, 需人工核对的年份)。

    2026-10-20 起：SHFE calendar_*.dat 是合约事件日历而非交易日历，已弃用；
    一律用 周一~五 − HOLIDAYS 推算，HOLIDAYS 未发布的年份列入待核对。
    """
    out, degraded = [], []
    for y in range(first_year, last_year + 1):
        holidays = None
        if online:
            holidays = fetch_online_holidays(y)
        if holidays is None:
            if y not in HOLIDAYS or HOLIDAYS.get(y) is None:
                degraded.append(y)
            holidays = set(HOLIDAYS.get(y, []))
        out.extend(infer_year(y, holidays))
    return sorted(set(out)), degraded


def read_existing(path: Path) -> set[str]:
    if not path.exists():
        return set()
    return {
        line.strip() for line in path.read_text().splitlines()
        if re.fullmatch(r"\d{8}", line.strip())
    }


def backup(path: Path) -> Path:
    stamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    bak = path.with_name(f"{path.name}.bak.{stamp}")
    bak.write_bytes(path.read_bytes())
    return bak


def check(path: Path, target_last_year: int) -> tuple[list[str], str, str]:
    """返回 (告警列表, 覆盖起, 覆盖止)。

    [calendar-gap-check] 2026-10-20：除首尾范围外，**逐日核对内部空洞**。
    旧版只看 last<today / last<target_end —— 稀疏数据（缺 10-20/21/22，
    但 10-23 在）从首尾看完全正常，巡检永远报"无缺口"。
    """
    days = sorted(read_existing(path))
    warns = []
    if not days:
        return ["文件不存在或为空"], "", ""
    first, last = days[0], days[-1]
    today = dt.date.today().strftime("%Y%m%d")
    if last < today:
        warns.append(f"日历止于 {last}, 已落后今天 {today} (未来缺口)")
    target_end = f"{target_last_year}1231"
    if last < target_end:
        warns.append(f"未覆盖到目标年末 {target_end}")

    # 内部缺口：按推算基准逐日核对（只查文件覆盖范围内、不超过目标年末；
    # 仅查 HOLIDAYS 已维护的年份 —— 更早年份没有节假日表，推算会把真节假日误报成缺口）
    existing = set(days)
    lo_year = max(int(first[:4]), min(HOLIDAYS))
    hi_year = min(int(last[:4]), target_last_year)
    missing = []
    for y in range(lo_year, hi_year + 1):
        for d in infer_year(y):
            if d < first or d > last:
                continue
            if d not in existing:
                missing.append(d)
    if missing:
        sample = missing[:10]
        warns.append(f"日历内部缺 {len(missing)} 个交易日（如 {' '.join(sample)}"
                     f"{' …' if len(missing) > len(sample) else ''}）—— 门控会把这些日当成节假日")
    return warns, first, last


def main() -> int:
    ap = argparse.ArgumentParser(description="更新 trading_days.txt 交易日历")
    ap.add_argument("--year", type=int, default=None,
                    help="目标年份 (更新至该年 12-31, 默认当年+1)")
    ap.add_argument("--check", action="store_true",
                    help="只报告覆盖范围与缺口, 不写文件")
    ap.add_argument("--file", default=None,
                    help="日历文件路径 (默认 <repo>/data_cpp/data/trading_days.txt)")
    ap.add_argument("--online", action="store_true",
                    help="在线抓取法定节假日 (timor.tech)，失败回退 HOLIDAYS")
    args = ap.parse_args()

    repo = Path(__file__).resolve().parents[2]
    path = Path(args.file) if args.file else repo / "backend" / "control-plane" / "src" / "main" / "resources" / "trading_days.txt"
    target_year = args.year or (dt.date.today().year + 1)

    if args.check:
        warns, first, last = check(path, target_year)
        span = f"{first} .. {last}" if first else "(空)"
        print(f"trading_days: 文件={path}")
        print(f"trading_days: 覆盖范围 {span}, 共 {len(sorted(read_existing(path)))} 天")
        if warns:
            for w in warns:
                print(f"trading_days 缺口: {w}")
            return 1
        print("trading_days: 无缺口")
        return 0

    # --- 更新模式 ---
    existing = read_existing(path)
    new_days, degraded = build_range(2025, target_year, online=args.online)
    merged = sorted(existing | set(new_days))
    added = [d for d in merged if d not in existing]

    dropped = existing - set(new_days)  # 理论上应为空 (只追加不删除)
    if dropped:
        print(f"[WARN] 新日历不含原文件 {len(dropped)} 个历史日期, 按'只追加'规则保留")

    if not added and not degraded:
        print(f"无新增 ({len(merged)} 天, 覆盖 {merged[0]}..{merged[-1]}), 文件不变")
        return 0

    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists():
        bak = backup(path)
        print(f"已备份: {bak}")
    path.write_text("\n".join(merged) + "\n")
    print(f"写入 {path}: 共 {len(merged)} 天 ({merged[0]}..{merged[-1]}), 新增 {len(added)} 天")

    if degraded:
        print(f"[需人工核对] 降级推算年份: {degraded} (SHFE 未发布或抓取失败)")
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
