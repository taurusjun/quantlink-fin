# 架构师审查修复状态（新分支）

分支：`feature/architect-review-fixes`  
基线：`main@5bbd044`（包含 sim-venue、7x24、场所对账等新代码）

## 已修复/部分修复

| 编号 | 状态 | 修复 |
|---|---|---|
| P0-01 stop-all | 已改 | deployment 改 `PAUSED`，Agent 不再把 INACTIVE 当应运行；取消状态补齐 `SENT/ACK_TIMEOUT/CANCEL_FAILED`；stop-all 顺序改为 pause→cancel→flatten→stop |
| P0-02 auto-sim | 已修 | `qf.market.auto` 默认 false；模拟/回放不得覆盖 `aeron/ctp/external`；仓库模板补 `QF_MARKET_AUTO=false` |
| P0-03 HTTP 行情 | 已修 | 策略配置补 `mdStream`；Aeron order mode 缺 `mdStream` 且未显式允许 HTTP 时启动失败 |
| P0-04 Archive | 部分 | Recorder 增加 CTP 流；Runner tradeId 持久化去重；replay 已读取 consumer checkpoint，但 stopped recording 会回退到起点 |
| P0-05 OrderUpdate | 已修 | `filled_qty` GREATEST、终态不被旧事件回退；SimLocal/CTP 改用 epoch 纳秒时间戳；跨重启 sequence 未做 |
| P0-06 consumer 位点 | 部分 | 订单/成交 DB 失败已内存重试；持久化死信/checkpoint 恢复仍未做 |
| P0-07 账本键 | 已修 | trades 物理主键已迁移 `(account_id,trading_day,trade_id)`；ledger 唯一键含 account；settlement reference 含 account |
| P0-08 本地持仓 | 部分 | 每次 risk 刷新都按控制面快照重置；replay trade 去重仍只看进程内 |
| P0-09 结算 | 部分 | 同日重复结算直接返回历史结果；ledger 现金只在插入成功时变动；多空并存/盘中保证金未做 |
| P0-10 场所对账 | 部分 | 快照 TTL 5s、按 account 过滤、写快照 temp+rename；trades/accounts/CTP 仍缺 |
| P0-11 手工/canary | 部分 | 手工单已接入账户限额与 5% 价格笼子；canary 非 TEST 禁用；统一账本仍未完全收敛 |
| P0-12 CTP orderMeta | 部分 | orderMeta 已落盘并在启动恢复；仍需 CTP 未完成订单查询回填 |
| P0-13 持仓快照 | 已修 | 整快照事务化 + timestamp 防旧快照 + 与最新成交时间比较；CTP 交易日验证待做 |

## 新 main 代码影响

```text
P0-03 报告基线已过时：190 实际策略配置已有 mdStream=1001/1100。
P0-10 main 新增 SimVenueReconciler/场所级对账，但原 SimLocal reconciler 缺 TTL/account，已补。
P0-02 main 仍未默认关闭 auto-sim，已修。
P0-01 main 仍未修 stop-all 语义，已修。
```

## 验证

```text
./gradlew test PASS
control-plane/runtime-runner/sim-exchange 已部署
market ticks source=aeron，marketFresh=true
Archive recorder 已录制 2006/2100-2103/2110-2113
```

## 仍待

```text
P0-04 replay checkpoint 起点 / Runner 持久化去重
P0-05 跨重启订单 sequence
P0-06 消费失败重试/位点
P0-07 trades 复合主键迁移
P0-09 多空并存/盘中保证金/CTP 权益
P0-11 手工单/canary 统一风控
P0-12 CTP Adapter orderMeta 恢复
P0-13 成交位点与快照顺序
P1/P2 剩余项
交易日真实验证
```
