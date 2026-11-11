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
        self.auth = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.timeout = timeout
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


SUITES = {
    "health": suite_health,
    "ops": suite_ops,
    "strategy": suite_strategy,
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
