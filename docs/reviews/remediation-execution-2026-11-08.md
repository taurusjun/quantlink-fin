# 修复执行报告（2026-11-08）

输入：

```text
docs/reviews/architecture-review-2026-11-08.md
docs/reviews/ui-design-review-2026-11-08.md
docs/reviews/remediation-plan-2026-11-08.md
```

## 1. 已完成

### 1.1 Mock / 假数据

```text
web/src 中 mock/MOCK 常量与 API 失败静默回退已删除
useVenues 不再伪造场所
Dashboard/Orders/Audit/Indicators/Strategies 失败进入 ERROR/只读
Java 代码审查规则增加“禁止生产 Mock/Fake/静默回退”
```

### 1.2 UI 安全

```text
手工单默认价改为实时最新价
价格偏离 >0.5% 提示
预检与提交强制两段
订单页单笔撤单
策略/执行/柜台/合约危险动作确认
策略详情不再自动 ack 提醒
Dashboard 删除第二套 /positions 竞态覆盖
期权链不再过滤 ATM 行
```

### 1.3 环境与健康

```text
新增 /api/v1/system/status
顶栏显示 SHADOW、control/ORS/行情年龄
底部账户从当前场所上下文读取
```

### 1.4 SimLocal 执行语义

```text
tradeId 唯一化
撤单保留 filledQty
filledQty 累计语义
account/offset/reduce-only 校验
CLOSE 不得反向开仓
价格-时间优先撮合
```

### 1.5 控制面故障与应急

```text
control-plane UNKNOWN 不再触发 runner cancelAll
stop-all 同步暂停 strategy_deployments
stop-all 触发 cancel-all
PAUSED 策略允许 EMERGENCY_FLATTEN
```

### 1.6 风控与账务

```text
交易日历门禁（runner + 手工/策略入口）
行情龄门禁
手续费按 instrument_fees 计算并扣账户
audit_log append-only trigger
新增 instrument_margins 静态保证金表 + import API
保证金与手续费分表：CTP ReqQryInstrumentMarginRate / CommissionRate 两套查询
```

### 1.7 场所对账

```text
SimLocal venue snapshot reconciler
QF_RECON_SIMLOCAL_ENABLED=true
当前 reconciliationScope=SIMLOCAL_VENUE
venueReconciliationPass=true
```

## 2. 验证结果

```text
./gradlew test        PASS
web build             PASS
system status         SHADOW / control UP / ORS RUNNING / market fresh
manual preview        non-trading-day OPEN rejected
SimLocal cancel       gateway cancel -> CANCELED verified
venue reconciliation  passed=true
```

当前风险快照：

```text
tradingDay=false
calendarAvailable=true
reconciliationScope=SIMLOCAL_VENUE
venueReconciliationPass=true
reconciliationPass=true
```

## 3. 未完成/阻塞

### 3.1 Aeron Archive

```text
状态：IN PROGRESS
已完成：安装 aeron-archive-1.54.0，启动 quantlink-fin-aeron-archive.service
已完成：ArchiveRecorder 控制通道连接修复（aeron.archive.control.stream.id）
已完成：quantlink-fin-archive-recorder.service 持续录制 1001/2001-2004/2120-2123
未完成：replay 与消费位点
```

### 3.2 完整账本/保证金/结算

```text
状态：部分完成 / 数据阻塞
已完成：手续费计算、成交扣费、instrument_margins 静态表、import API
未完成：margin_refresh CTP 生产者、double-entry、逐日盯市、today/yesterday 结算
阻塞：非交易日无法查询 CTP 保证金率；margin_refresh 待接入 CTP ReqQryInstrumentMarginRate
```

### 3.3 R-P0-15

```text
已完成：stop-all 暂停 deployments + cancel-all；flatten 允许 PAUSED
已完成：Pair runner SIGTERM drain（cancel → flatten → flat 确认）
已完成：agent 等待策略进程 drain，默认 180s 后才强杀
已验证：kill -TERM pair runner 日志出现 drain start/complete，agent 自动拉起
未完成：generic runner drain、本地 kill switch、cancel-on-disconnect
```

### 3.4 R-P0-18 / R-P0-19

```text
已完成：交易日历、行情龄
已完成：PAIR 两腿时段取交集；任一腿关闭则停止新开仓/对冲；closeout 按较早收盘
已完成：价格笼子（maxPriceDeviationPct）、可选开仓间隔（minOpenOrderIntervalMillis）、本地自成交防护
已完成：risk snapshot 下发 market.lastPrice/bid/ask，gateway 用实时参考价拒绝偏离单
未完成：账户级聚合限额
```

### 3.5 R-P0-08

```text
已完成：删除合成期权行；标的/到期从 instruments 绑定；行来自真实合约 + 实时 ticks
已完成：ATM 按标的实时价计算；无真实报价显示 —；未启用合约禁止下单
未完成：IV/Greeks/OI/成交量真实数据源；sticky strike/列布局细化
```

### 3.6 P1/P2

```text
信息架构重组、策略健康板、监控看板、通知收件箱、
统一设计 token、可访问性、响应式、CI/HA 等仍未完成
```

## 4. 下一步

```text
1. 安装/配置 Aeron Archive（阻塞）
2. 获取 CTP 保证金率/结算口径，完成账本（阻塞）
3. drain / local kill switch / cancel-on-disconnect
4. 账户级聚合风控 / 价格笼子 / 频率限制
5. UI 信息架构与设计系统改造
6. 交易日：SimShengli/CTP/手续费/5 日长稳
```
