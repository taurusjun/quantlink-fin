#!/usr/bin/env bash
# 外部接入测试报告重测 — 一次性 API 脚本（配合 HANDOFF.md 第 4 节使用）
# 用法: bash retest_190_api.sh <step>
#   status   查看会话/对账/持仓/订单状态
#   tick     回注柜台最新真实行情（保持风控行情时效校验）
#   4-1      批注1: 超出涨跌停板价格报单 -> 客户端拦截
#   4-2a     批注2: 卖平今 -> CTP柜台拒单（平今仓位不足）
#   4-2b     批注2: 休市时段报单 -> 交易所返回错误（在 10:15-10:30 或 13:25 前执行）
#   3-1-set  批注0: 设置报单/撤单笔数窗口阈值（需控制面设 QF_BROKER_TEST_ACCOUNT，见 docs/runbooks/broker-test.md）
#   3-1-fire 批注0: 连续报单/撤单触发阈值预警
#   3-1-lim  降级方案: 账户挂单数限额=2 触发拦截（旧方法，审核员未认可）
#   3-1-restore 恢复账户风控限额原值
#   audit    查看审计日志（批注3 证据数据源）
# 注意: 请勿在真实交易时段盲目批量执行；执行前先 `bash retest_190_api.sh status`
set -euo pipefail

API="${QF_API:-https://101.43.54.190:8443}"
AUTH="${QF_AUTH:-test_admin:test}"
ACC="TEST-GUOSHENG"
INS="ag2702"
# 12-28 上午柜台最新真实行情（历史值，仅示例——先 status 取最新 tick 再回注）
LAST="${LAST:-14452}"; BID="${BID:-14451}"
JP="$(command -v python3 || command -v zcode-python)"   # 用于写 UTF-8 JSON（Git Bash 直接 -d 中文会坏编码）

json_post() { # json_post <path> <json-string>
  printf '%s' "$2" | "$JP" -c "import sys;sys.stdout.write(sys.stdin.read())" > /tmp/qf_payload.json
  curl -sk -u "$AUTH" -H 'Content-Type: application/json; charset=utf-8' -X POST "$API$1" --data-binary @/tmp/qf_payload.json
}
json_put() {
  printf '%s' "$2" > /tmp/qf_payload.json
  curl -sk -u "$AUTH" -H 'Content-Type: application/json; charset=utf-8' -X PUT "$API$1" --data-binary @/tmp/qf_payload.json
}
order() { # order <side B|S> <price> <qty> <offset>
  json_post /api/v1/manual/orders "{\"accountId\":\"$ACC\",\"instrumentId\":\"$INS\",\"side\":\"$1\",\"price\":$2,\"qty\":$3,\"confirm\":true,\"exchange\":\"SIMGUOSHENG\",\"offset\":\"$4\",\"orderType\":\"LIMIT\"}"
  echo
}

case "${1:-}" in
status)
  echo "== ORS 会话（要 LOGGED_IN）=="
  curl -sk -u "$AUTH" "$API/api/v1/execution/topology" | "$JP" -c "import json,sys;d=json.load(sys.stdin);[print(o['ors_id'],o.get('status'),o.get('login_status'),o.get('login_at'),o.get('error')) for o in d['orsInstances'] if o['ors_id']=='ors-guosheng-test-guosheng']"
  echo "== 柜台最新行情 =="
  curl -sk -u "$AUTH" "$API/api/v1/market/ticks?counterpartyId=SIMGUOSHENG&exchange=SHFE&instrumentId=$INS"; echo
  echo "== 对账 =="
  curl -sk -u "$AUTH" "$API/api/v1/reconciliation/venue" | head -c 600; echo
  echo "== 持仓 =="
  curl -sk -u "$AUTH" "$API/api/v1/positions" | "$JP" -c "import json,sys;[print(p) for p in json.load(sys.stdin) if p.get('account_id','').startswith('TEST-GUOSHENG')]"
  echo "== 最近订单 =="
  curl -sk -u "$AUTH" "$API/api/v1/orders/page?accountId=$ACC&limit=5" | "$JP" -c "import json,sys;[print(o['client_order_id'],o['status'],o.get('error_msg','')) for o in json.load(sys.stdin).get('items',[])]"
  ;;
tick)
  echo "== 先取最新柜台行情再回注（下面命令用 status 输出替换 LAST/BID 后执行）=="
  echo "LAST=xxx BID=xxx bash retest_190_api.sh tick-do"
  ;;
tick-do)
  json_post /api/v1/market/ticks "{\"instrumentId\":\"$INS\",\"lastPrice\":$LAST,\"bidPrice\":$BID,\"askPrice\":$LAST,\"bidQty\":959,\"askQty\":1,\"source\":\"external\",\"counterpartyId\":\"SIMGUOSHENG\",\"exchange\":\"SHFE\"}"; echo
  ;;
4-1)
  echo "== [批注1] 超涨跌停板报单（涨停约 $(printf '%.0f' "$(echo "$LAST * 1.1" | bc -l)") / 跌停约 $(printf '%.0f' "$(echo "$LAST * 0.9" | bc -l)")）=="
  echo "-- 买开 @30000（超涨停）:"; order B 30000 1 OPEN
  echo "-- 买开 @8000（低于跌停）:"; order B 8000 1 OPEN
  echo "预期: 422 risk rejected，理由含『价格偏离最新价超过 5%』(严于涨跌停板±10%)；截图并红框标注报价与拒单理由"
  ;;
4-2a)
  echo "== [批注2] 卖平今1手（仅昨仓1 -> 柜台拒单 平今仓位不足）=="
  order S 14400 1 CLOSE_TODAY
  sleep 4
  curl -sk -u "$AUTH" "$API/api/v1/orders/page?accountId=$ACC&limit=3" | "$JP" -c "import json,sys;[print(o['client_order_id'],o['status'],repr(o.get('error_msg',''))) for o in json.load(sys.stdin).get('items',[])]"
  echo "预期: 最新单 REJECTED，error_msg 为 CTP 错误码（如 50:CTP:平今仓位不足）；红框标注"
  ;;
4-2b)
  echo "== [批注2] 休市时段报单 -> 交易所错误（务必在 10:15-10:30 或午间休市执行）=="
  order B 14400 1 OPEN
  sleep 5
  curl -sk -u "$AUTH" "$API/api/v1/orders/page?accountId=$ACC&limit=3" | "$JP" -c "import json,sys;[print(o['client_order_id'],o['status'],repr(o.get('error_msg',''))) for o in json.load(sys.stdin).get('items',[])]"
  echo "预期: REJECTED 且 error_msg 为交易所侧错误（市场状态不允许/非交易时间）"
  ;;
3-1-set)
  echo "== [批注0] 窗口化阈值（需控制面设 QF_BROKER_TEST_ACCOUNT=$ACC）=="
  echo "-- 报单笔数 ORDER_COUNT 阈值2/窗口60s:";  json_put /api/v1/broker-test/rules/ORDER_COUNT '{"threshold":2,"windowSeconds":60,"enabled":true}'; echo
  echo "-- 撤单笔数 CANCEL_COUNT 阈值1/窗口60s:"; json_put /api/v1/broker-test/rules/CANCEL_COUNT '{"threshold":1,"windowSeconds":60,"enabled":true}'; echo
  ;;
3-1-fire)
  echo "== [批注0] 连续报单触发 ORDER_COUNT 预警（只预警不拦截）=="
  for i in 1 2 3; do order S $((LAST-i)) 1 CLOSE; sleep 2; done
  echo "== 查看预警记录 =="
  curl -sk -u "$AUTH" "$API/api/v1/broker-test/alerts?limit=10" | head -c 1200; echo
  ;;
3-1-lim)
  echo "== 降级方案: 挂单数限额=2 -> 第3笔拦截（v1 旧方法）=="
  json_put "/api/v1/account-risk-limits/$ACC" '{"max_open_orders":2,"max_traded_qty":1000000,"max_gross_position":1000000,"max_notional":1000000000.0,"max_daily_loss":1000000000.0}'; echo
  for i in 1 2 3; do order S $((LAST+i)) 1 CLOSE; sleep 1; done
  ;;
3-1-restore)
  echo "== 恢复账户风控限额原值（2026-12-25 时点值）=="
  json_put "/api/v1/account-risk-limits/$ACC" '{"max_open_orders":100,"max_traded_qty":1000000,"max_gross_position":1000000,"max_notional":1000000000.0,"max_daily_loss":1000000000.0}'; echo
  ;;
audit)
  curl -sk -u "$AUTH" "$API/api/v1/audit" | "$JP" -c "import json,sys;[print(r['created_at'],r['actor'],r['action'],r['target'],r['payload_json'][:60]) for r in json.load(sys.stdin)[:20]]"
  ;;
*)
  grep -E "^#   " "$0" | sed 's/^#   //'; echo "用法: bash $0 <step>";;
esac
