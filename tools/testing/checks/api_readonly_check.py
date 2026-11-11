#!/usr/bin/env python3
"""只读 API 契约探测（B6/B7/B8/B9/B11 的回归入口）。

只发 GET，不写任何数据，可以安全地打在 SHADOW 环境。
断言的是“管理面只读模型的结构与自洽性”，不做任何衍生计算。

用法
  QF_BASE_URL=https://101.43.54.190:8443 python3 tools/testing/checks/api_readonly_check.py
  python3 tools/testing/checks/api_readonly_check.py --suite strategy --json
  python3 tools/testing/checks/api_readonly_check.py --suite all --user test_admin --password test

环境变量
  QF_BASE_URL     控制面地址，默认 https://101.43.54.190:8443
  QF_BASE_USER    默认 test_admin
  QF_BASE_PASSWORD 默认 test
  QF_INSECURE_TLS 默认 1（SHADOW 自签证书）

退出码
  0  全部通过
  1  有断言失败
  3  不可达（SKIP，由 run-regression.sh 识别）
"""

from __future__ import annotations

import argparse
import base64
import json
import math
import os
import re
import ssl
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime

DEFAULT_BASE = os.environ.get("QF_BASE_URL", "https://101.43.54.190:8443")
DEFAULT_USER = os.environ.get("QF_BASE_USER", os.environ.get("QF_CONTROL_USER", "test_admin"))
DEFAULT_PASSWORD = os.environ.get(
    "QF_BASE_PASSWORD", os.environ.get("QF_CONTROL_PASSWORD", "test"))

EXIT_OK, EXIT_FAIL, EXIT_SKIP = 0, 1, 3

# 已确认的系统缺陷：在修复前把对应检查降级为 XFAIL，避免回归脚本长期红灯。
# 缺陷记录见 docs/testing/04-e2e-test-plan.md「已知缺陷」。
KNOWN_DEFECTS = {
    "启用指标要么有 value 要么 status=NO_DATA": "DEF-2026-11-11-01",
    "status 在 OK/WARN/CRIT/NO_DATA/STALE 内": "DEF-2026-11-11-01",
    "NEW 告警同键不超过 3 条（去重生效）": "DEF-2026-11-11-02",
}


class Skip(Exception):
    pass


class Checker:
    def __init__(self, base, user, password, timeout, insecure):
        self.base = base.rstrip("/")
        self.user = user
        self.password = password
        self.auth = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.timeout = timeout
        self.insecure = insecure
        self.context = ssl.create_default_context()
        if insecure:
            self.context.check_hostname = False
            self.context.verify_mode = ssl.CERT_NONE
        self.results = []

    def get(self, path):
        request = urllib.request.Request(
            self.base + path,
            headers={"Authorization": "Basic " + self.auth, "Accept": "application/json"},
            method="GET")
        try:
            with urllib.request.urlopen(request, timeout=self.timeout,
                                        context=self.context) as response:
                body = response.read().decode("utf-8", "replace")
                return response.status, (json.loads(body) if body.strip() else None)
        except urllib.error.HTTPError as error:
            body = error.read().decode("utf-8", "replace")
            return error.code, body
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise Skip("无法连接 %s: %s" % (self.base, error))

    def check(self, name, predicate, detail=""):
        try:
            ok = bool(predicate())
        except Exception as error:  # noqa: BLE001 - 断言里的任何异常都算失败
            ok = False
            detail = "%s (%s)" % (detail, error)
        self.results.append({"name": name, "ok": ok, "detail": detail})
        return ok

    def expect(self, path, *, name=None, predicate=None, keys=None):
        status, body = self.get(path)
        label = name or path
        if status != 200:
            self.check(label, lambda: False, "HTTP %s %s" % (status, str(body)[:200]))
            return None
        if keys:
            missing = [key for key in keys if not isinstance(body, dict) or key not in body]
            if missing:
                self.check(label, lambda: False, "缺少字段: " + ", ".join(missing))
                return body
        if predicate is not None:
            self.check(label, lambda: predicate(body))
        else:
            self.check(label, lambda: True)
        return body


def iso_ok(value):
    if not isinstance(value, str) or not value:
        return False
    # PostgreSQL/Java 会输出 9 位纳秒，fromisoformat 只接受最多 6 位。
    text = re.sub(r"(\.\d{6})\d+", r"\1", value.replace("Z", "+00:00"))
    try:
        datetime.fromisoformat(text)
        return True
    except ValueError:
        return False


# --------------------------------------------------------------------------- #
# 价格不变量
#
# CTP 用 DBL_MAX 表示空档位，未清洗时会一路传到 API/WS，让价差变成 1.79e308。
# 这里统一断言：有限、非负、小于 1e12。lastPrice 额外要求 > 0。
# 0 是清洗后的“无报价”哨兵（见 ctp-adapter/src/price_sanitize.h），
# 对 bid/ask 强制 > 0 会把合法的单边盘口误判成故障，所以只对 lastPrice 收紧。
# --------------------------------------------------------------------------- #

PRICE_LIMIT = 1.0e12


def finite_price(value):
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return False
    number = float(value)
    return math.isfinite(number) and 0.0 <= number < PRICE_LIMIT


def positive_price(value):
    return finite_price(value) and float(value) > 0.0


def bad_prices(mapping, keys, strict_positive=False):
    """返回 (key, value) 列表，元素都是违反价格不变量的字段。"""
    bad = []
    for key in keys:
        if key not in mapping:
            continue
        value = mapping[key]
        ok = positive_price(value) if strict_positive else finite_price(value)
        if not ok:
            bad.append((key, value))
    return bad


def suite_health(checker):
    body = checker.expect("/api/v1/health", keys=["status", "service"])
    if body:
        checker.check("health.status == UP", lambda: body["status"] == "UP")


def suite_ops(checker):
    suite_health(checker)
    body = checker.expect(
        "/api/v1/system/status",
        keys=["environment", "controlPlane", "agentOnline", "orsRunning",
              "marketFresh", "marketAgeMs", "serverTime"])
    if body:
        checker.check("system.status.controlPlane == UP",
                      lambda: body["controlPlane"] == "UP")
        checker.check("system.status.environment in SHADOW/LIVE",
                      lambda: body["environment"] in ("SHADOW", "LIVE"),
                      str(body.get("environment")))
        checker.check("system.status.marketAgeMs 是整数或 -1",
                      lambda: body["marketAgeMs"] == -1 or body["marketAgeMs"] >= 0)
        checker.check("system.status.marketFresh 与 marketAgeMs 自洽",
                      lambda: body["marketFresh"] == (0 <= body["marketAgeMs"] < 5000),
                      "marketFresh=%s age=%s" % (body["marketFresh"], body["marketAgeMs"]))
        checker.check("system.status.orsRunning 布尔",
                      lambda: isinstance(body["orsRunning"], bool))
    market = checker.expect("/api/v1/market/status", keys=["instruments", "sessions"])
    if market:
        checker.check("market.status.instruments > 0", lambda: market["instruments"] > 0)
    jobs = checker.expect("/api/v1/scheduled-jobs")
    if isinstance(jobs, list):
        checker.check("scheduled-jobs 非空", lambda: len(jobs) > 0)
        checker.check("scheduled-jobs 字段完整",
                      lambda: all("jobKey" in job and "nextRunAt" in job
                                  and "lastStatus" in job for job in jobs))


def suite_strategy(checker):
    body = checker.expect(
        "/api/v1/strategy-center/overview",
        keys=["generatedAt", "bookCentric", "strategies", "accounts", "unassigned",
              "summary"])
    if not body:
        return
    checker.check("overview.generatedAt 是 ISO 时间", lambda: iso_ok(body["generatedAt"]))
    checker.check("overview.bookCentric == true", lambda: body["bookCentric"] is True)
    strategies = body["strategies"] or []
    accounts = body["accounts"] or []
    unassigned = body["unassigned"] or []
    summary = body["summary"] or {}
    checker.check("overview.summary.strategyCount == len(strategies)",
                  lambda: summary.get("strategyCount") == len(strategies),
                  "%s vs %s" % (summary.get("strategyCount"), len(strategies)))
    checker.check("overview.summary.accountCount == len(accounts)",
                  lambda: summary.get("accountCount") == len(accounts))
    checker.check("overview.summary.unassignedCount == len(unassigned)",
                  lambda: summary.get("unassignedCount") == len(unassigned))
    checker.check("overview.summary.unassignedQty == sum(unassigned.qty)",
                  lambda: summary.get("unassignedQty") == sum(
                      int(row.get("qty") or 0) for row in unassigned))
    checker.check("每个策略都有 id/name/strategyType/status",
                  lambda: all(row.get("id") and row.get("name")
                              and row.get("strategyType") and row.get("status")
                              for row in strategies))

    unassigned_body = checker.expect(
        "/api/v1/strategy-center/unassigned", keys=["items", "count", "qty"])
    if unassigned_body:
        items = unassigned_body["items"] or []
        checker.check("unassigned.count == len(items)",
                      lambda: unassigned_body["count"] == len(items))
        checker.check("unassigned.qty == sum(items.qty)",
                      lambda: unassigned_body["qty"] == sum(
                          int(row.get("qty") or 0) for row in items))

    deployments = checker.expect("/api/v1/strategy-deployments")
    if isinstance(deployments, list):
        checker.check("deployment.generation >= 1",
                      lambda: all(int(row.get("generation") or 0) >= 1
                                  for row in deployments))
        allowed = {"ACTIVE", "INACTIVE", "FAILED", "STOPPED", "BOUND"}
        checker.check("deployment.status 在允许集合内",
                      lambda: all(row.get("status") in allowed for row in deployments),
                      str({row.get("status") for row in deployments} - allowed))

    if strategies:
        strategy_id = strategies[0]["id"]
        detail = checker.expect(
            "/api/v1/strategy-center/strategies/" + urllib.parse.quote(strategy_id),
            name="strategy-detail", keys=["strategy"])
        if detail:
            row = detail["strategy"]
            checker.check("detail.strategy.id == 请求 id",
                          lambda: row.get("id") == strategy_id)
            checker.check("detail 带 orders/trades/positions 容器",
                          lambda: any(key in detail
                                      for key in ("orders", "trades", "positions")))


def suite_market(checker):
    """价格合法性：柜台 tick、策略报价、pair_state 三处必须一致且有限。"""
    status, overview = checker.get("/api/v1/strategy-center/overview")
    if status != 200 or not isinstance(overview, dict):
        checker.check("market.overview 可读", lambda: False, "HTTP %s" % status)
        return
    strategies = [row for row in (overview.get("strategies") or [])
                  if row.get("id")][:6]

    sampled = 0
    violations = []
    tick_mismatch = []
    pair_violations = []
    pair_states = 0

    for row in strategies:
        strategy_id = urllib.parse.quote(str(row["id"]))
        code, detail = checker.get("/api/v1/strategy-center/strategies/" + strategy_id)
        if code != 200 or not isinstance(detail, dict):
            continue
        quotes = detail.get("quotes") or {}
        for instrument, quote in quotes.items():
            if not isinstance(quote, dict):
                continue
            sampled += 1
            for key, value in (bad_prices(quote, ["lastPrice"], strict_positive=True)
                               + bad_prices(quote, ["bidPrice", "askPrice"])):
                violations.append("%s.%s=%r" % (instrument, key, value))
            bid = quote.get("bidPrice")
            ask = quote.get("askPrice")
            if (isinstance(bid, (int, float)) and isinstance(ask, (int, float))
                    and bid > 0 and ask > 0 and ask < bid):
                violations.append("%s ask<bid (%s<%s)" % (instrument, ask, bid))

            counterparty = quote.get("counterpartyId")
            exchange = quote.get("exchange")
            if counterparty and exchange:
                query = urllib.parse.urlencode({
                    "counterpartyId": counterparty,
                    "exchange": exchange,
                    "instrumentId": instrument,
                })
                code, tick = checker.get("/api/v1/market/ticks?" + query)
                if code == 200 and isinstance(tick, dict):
                    left = tick.get("lastPrice")
                    right = quote.get("lastPrice")
                    # The two endpoints are read seconds apart; require the same
                    # venue scope and a tolerance instead of exact equality.
                    if (isinstance(left, (int, float)) and isinstance(right, (int, float))
                            and float(right) > 0
                            and abs(float(left) - float(right)) > max(1e-9, abs(float(right)) * 0.02)):
                        tick_mismatch.append("%s %s vs %s" % (instrument, left, right))
                    for key, value in bad_prices(tick, ["lastPrice"], strict_positive=True):
                        violations.append("ticks.%s.%s=%r" % (instrument, key, value))

        if detail.get("pairConfig"):
            code, state = checker.get("/api/v1/strategy/pair-state/" + strategy_id)
            if code == 200 and isinstance(state, dict):
                raw = state.get("state_json")
                if isinstance(raw, str) and raw.strip():
                    try:
                        parsed = json.loads(raw)
                    except ValueError:
                        parsed = None
                    if isinstance(parsed, dict):
                        pair_states += 1
                        for key, value in bad_prices(
                                parsed, ["leg1Bid", "leg1Ask", "leg2Bid", "leg2Ask"]):
                            pair_violations.append("%s %s=%r" % (row["id"], key, value))

    checker.check("market.quotes 采样数 > 0", lambda: sampled > 0, "sampled=%d" % sampled)
    checker.check("market.quotes 价格不变量 (0<=v<1e12, last>0)",
                  lambda: not violations, "; ".join(violations)[:300])
    checker.check("market.ticks 与策略报价一致", lambda: not tick_mismatch,
                  "; ".join(tick_mismatch)[:300])
    checker.check("market.pair_state 价格不变量", lambda: not pair_violations,
                  "; ".join(pair_violations)[:300])
    if pair_states == 0:
        checker.check("market.pair_state 无样本（跳过）", lambda: True,
                      "没有带 pairConfig 的策略")


def suite_risk(checker):
    body = checker.expect(
        "/api/v1/strategy-runtime/risk?strategyId=" + urllib.parse.quote("__none__"),
        name="risk.unknown-strategy",
        keys=["strategyId", "limits", "positions", "pnlKnown", "pnlSource",
              "openOrders", "reduceOnly"])
    if body:
        checker.check("risk.pnlKnown 布尔（未知策略也必须显式）",
                      lambda: isinstance(body["pnlKnown"], bool))
        checker.check("risk.pnlSource in AGENT/NO_AGENT_DATA",
                      lambda: body["pnlSource"] in ("AGENT", "NO_AGENT_DATA"),
                      str(body.get("pnlSource")))
        checker.check("risk.limits 是对象", lambda: isinstance(body["limits"], dict))
        checker.check("risk.positions 是数组", lambda: isinstance(body["positions"], list))


def suite_indicators(checker):
    rows = checker.expect("/api/v1/indicators")
    if not isinstance(rows, list):
        return
    checker.check("indicators 是数组", lambda: True)
    checker.check("每条指标含 id/indicator_type/enabled",
                  lambda: all(row.get("id") and row.get("indicator_type")
                              and "enabled" in row for row in rows))
    enabled = [row for row in rows if row.get("enabled")]
    checker.check("启用指标要么有 value 要么 status=NO_DATA",
                  lambda: all(row.get("value") is not None
                              or str(row.get("status", "")).upper() == "NO_DATA"
                              for row in enabled),
                  "缺值: " + ", ".join(row.get("id", "") for row in enabled
                                      if row.get("value") is None
                                      and str(row.get("status", "")).upper() != "NO_DATA")[:200])
    checker.check("有 value 的指标必须带可解析 value_ts",
                  lambda: all(iso_ok(row.get("value_ts"))
                              for row in rows if row.get("value") is not None),
                  "缺时间戳: " + ", ".join(row.get("id", "") for row in rows
                                          if row.get("value") is not None
                                          and not iso_ok(row.get("value_ts")))[:200])
    checker.check("status 在 OK/WARN/CRIT/NO_DATA/STALE 内",
                  lambda: all(str(row.get("status", "")).upper() in
                              {"OK", "WARN", "CRIT", "NO_DATA", "STALE", ""}
                              for row in rows),
                  str({row.get("status") for row in rows})[:200])


def suite_alerts(checker):
    rows = checker.expect("/api/v1/strategy/alerts?status=ALL&limit=50")
    if not isinstance(rows, list):
        return
    checker.check("alerts 每条含 alert_id/strategy_id/status/created_at",
                  lambda: all(row.get("alert_id") and row.get("strategy_id")
                              and row.get("created_at") for row in rows))
    checker.check("alerts.status 在 NEW/ACK/SILENCED 内",
                  lambda: all(str(row.get("status")) in ("NEW", "ACK", "SILENCED")
                              for row in rows),
                  str({row.get("status") for row in rows}))
    checker.check("alerts.created_at 可解析",
                  lambda: all(iso_ok(row.get("created_at")) for row in rows))
    new_rows = [row for row in rows if str(row.get("status")) == "NEW"]
    duplicates = {}
    for row in new_rows:
        key = (row.get("strategy_id"), row.get("instrument_id"), row.get("side"),
               str(row.get("reason", ""))[:40])
        duplicates[key] = duplicates.get(key, 0) + 1
    worst = max(duplicates.values()) if duplicates else 0
    checker.check("NEW 告警同键不超过 3 条（去重生效）", lambda: worst <= 3,
                  "同一去重键有 %d 条 NEW" % worst)


def suite_access(checker):
    me = checker.expect("/api/v1/me", keys=["username", "role", "canTrade"])
    if me:
        checker.check("me.role in ADMIN/TRADER/VIEWER",
                      lambda: me["role"] in ("ADMIN", "TRADER", "VIEWER"), str(me.get("role")))
        checker.check("me.username 非空", lambda: bool(me["username"]))
    audit = checker.expect("/api/v1/audit")
    if isinstance(audit, list):
        checker.check("audit 每条含 actor/action/target/created_at",
                      lambda: all(row.get("actor") and row.get("action")
                                  and row.get("target") and row.get("created_at")
                                  for row in audit))
    approvals = checker.expect("/api/v1/approvals?status=ALL")
    if isinstance(approvals, list):
        checker.check("approvals 是数组", lambda: True)
    emergency = checker.expect("/api/v1/emergency/state", keys=["aeronConnected"])
    if emergency:
        checker.check("emergency.state 暴露 reduce_only",
                      lambda: any(str(key).startswith("reduce_only")
                                  for key in emergency))
    suite_viewer_scope(checker)


def suite_viewer_scope(checker):
    """可选：提供 VIEWER 凭据后，验证账户范围与越权 403（R9）。

    只发 GET，不写数据。未提供 QF_VIEWER_USER 时整段跳过。
    """
    viewer_user = os.environ.get("QF_VIEWER_USER", "").strip()
    viewer_password = os.environ.get("QF_VIEWER_PASSWORD", "").strip()
    if not viewer_user:
        checker.check("access.viewer 未配置（跳过账户范围检查）", lambda: True,
                      "设置 QF_VIEWER_USER/QF_VIEWER_PASSWORD 后生效")
        return

    viewer = Checker(checker.base, viewer_user, viewer_password,
                     checker.timeout, checker.insecure)
    code, overview = viewer.get("/api/v1/strategy-center/overview")
    if code != 200 or not isinstance(overview, dict):
        checker.check("viewer.overview 可读", lambda: False, "HTTP %s" % code)
        return
    granted = {str(row.get("id")) for row in (overview.get("accounts") or [])
               if row.get("id")}

    # 找一个 viewer 看不到的策略，读详情应 403（AccountAccessService.checkAccount）。
    admin_code, admin_overview = checker.get("/api/v1/strategy-center/overview")
    if admin_code != 200 or not isinstance(admin_overview, dict):
        checker.check("viewer 越权检查需要 admin overview", lambda: False,
                      "HTTP %s" % admin_code)
        return
    admin_accounts = {str(row.get("id")) for row in (admin_overview.get("accounts") or [])
                      if row.get("id")}
    phantom = granted - admin_accounts
    checker.check("viewer.overview 只含真实账户（⊆ admin）", lambda: not phantom,
                  "多出: " + ", ".join(sorted(phantom)))

    outside = [row for row in (admin_overview.get("strategies") or [])
               if row.get("accountId") and row["accountId"] not in granted]
    if not outside:
        checker.check("viewer 越权样本存在", lambda: True,
                      "没有未授权账户的策略，跳过 403 检查")
        return
    target = urllib.parse.quote(str(outside[0]["id"]))
    status, body = viewer.get("/api/v1/strategy-center/strategies/" + target)
    checker.check("viewer 读未授权策略返回 403",
                  lambda: status == 403,
                  "HTTP %s %s" % (status, str(body)[:120]))


SUITES = {
    "health": suite_health,
    "ops": suite_ops,
    "strategy": suite_strategy,
    "market": suite_market,
    "risk": suite_risk,
    "indicators": suite_indicators,
    "alerts": suite_alerts,
    "access": suite_access,
}


def main(argv=None):
    parser = argparse.ArgumentParser(description="只读 API 契约探测")
    parser.add_argument("--suite", default="all",
                        help="all 或逗号分隔: " + ",".join(SUITES))
    parser.add_argument("--base-url", default=DEFAULT_BASE)
    parser.add_argument("--user", default=DEFAULT_USER)
    parser.add_argument("--password", default=DEFAULT_PASSWORD)
    parser.add_argument("--timeout", type=float, default=20.0)
    parser.add_argument("--secure", action="store_true", help="校验 TLS 证书")
    parser.add_argument("--strict", action="store_true",
                        help="已知缺陷也按失败处理")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)

    selected = list(SUITES) if args.suite == "all" else [
        name.strip() for name in args.suite.split(",") if name.strip()]
    unknown = [name for name in selected if name not in SUITES]
    if unknown:
        sys.exit("未知 suite: %s（可选 %s）" % (", ".join(unknown), ", ".join(SUITES)))

    checker = Checker(args.base_url, args.user, args.password, args.timeout,
                      not args.secure)
    try:
        for name in selected:
            SUITES[name](checker)
    except Skip as skip:
        payload = {"status": "SKIPPED", "reason": str(skip), "suite": selected}
        if args.json:
            print(json.dumps(payload, ensure_ascii=False, indent=2))
        else:
            print("SKIP  %s" % skip)
        return EXIT_SKIP

    failures = []
    xfails = []
    for row in checker.results:
        if row["ok"]:
            continue
        defect = KNOWN_DEFECTS.get(row["name"])
        if defect and not args.strict:
            row["defect"] = defect
            xfails.append(row)
        else:
            failures.append(row)
    payload = {
        "status": "PASS" if not failures else "FAIL",
        "baseUrl": args.base_url,
        "suite": selected,
        "checks": len(checker.results),
        "failed": len(failures),
        "knownFailures": len(xfails),
        "results": checker.results,
    }
    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        for row in checker.results:
            if row["ok"]:
                mark = "PASS"
            elif row.get("defect"):
                mark = "XFAIL"
            else:
                mark = "FAIL"
            suffix = "" if row["ok"] or not row["detail"] else "  <- " + row["detail"]
            if row.get("defect"):
                suffix += "  [%s]" % row["defect"]
            print("%s  %s%s" % (mark, row["name"], suffix))
        print()
        print("%d 项检查，%d 项失败，%d 项已知缺陷(XFAIL)"
              % (len(checker.results), len(failures), len(xfails)))
    return EXIT_OK if not failures else EXIT_FAIL


if __name__ == "__main__":
    sys.exit(main())
