# VolRev 在途额度 · CTP 仿真柜台测试报告（home-laptop，2026-12-29 日盘）

**结论：柜台回报路径验证 PASS（含 1 项实锤缺陷），引擎三级额度维持 SimVenue PASS，
FAK 判定不具备条件（发送层缺陷），开仓类矩阵的 Runner-in-loop 复测留待夜盘/后续。**
仅使用 SimNow 仿真环境，未接生产。依据：[home-laptop 仿真交接](../../runbooks/volrev-ctp-reservation-home-laptop.md)。

## 1. 发送条件记录（交接文档 §1）

| 项 | 值 |
|---|---|
| home-laptop git SHA | `0e3391d5`（= main fa064bfe PR !19 之后 + 本地报告类提交 rebase） |
| Runner / qf-ctp-aeron 构建 | 190 现有部署（`/opt/quantlink-fin/ctp-adapter/qf-ctp-aeron`，pid 2225235 会话）；Runner 未在环（见 §6-⑤） |
| 交易日 / 时段 | 2026-12-29 日盘（SHFE 13:30-15:00 段） |
| 柜台 | SimNow 二组：交易 `tcp://182.254.243.31:30001`，行情 `tcp://182.254.243.31:30012`（30011 数据饿死，见 §6-③） |
| 合约 | au2702（主测）、au2612（仅拒单用，已交割） |
| 流号 | md 1100 / order 2100 / cancel 2101 / update 2102 / trade 2103 / position 2006 / account 2007 / 订单快照 2008 / 成交快照 2009 |
| 登录 | `frontId=1 sessionId=1178733834`，健康文件 `loggedIn=true`，账户/持仓查询 30s 循环正常 |
| 部署版本核对 | 190 现有二进制与本地 fa064bfe 源码的适配器行为一致（GFD 硬编码、PARTIAL 映射、CANCEL_FAILED 编码三处逐行核对通过） |

## 2. 交接文档 §"先确认发送条件" 逐条核实

1. **TimeInForce**：SBE `OrderRequestV2` 携带 timeInForce，桥可解码（`ctp_aeron_bridge.h:348-349`），
   **但发送层 `ctp_trader_session.h:207` 硬编码 `TimeCondition=GFD, VolumeCondition=AV, MinVolume=1`，
   忽略 `request.timeInForce`** → 见柜台行为实锤（§4 G5b）。
2. **OnRtnOrder 映射**（`ctp_trader_session.h:744-752`）：`'0'→FILLED, '1'→PARTIAL, '2'→PARTIAL,
   '3'→OPEN, '4'/'5'→CANCELED`，`remainingQty = VolumeTotal - VolumeTraded`（`:741`）。与交接文档一致。
3. **CANCEL_FAILED 编码**（`ctp_aeron_bridge.h:575-577, :698`）：映射为 `REJECTED`，
   reason 前缀 `CANCEL_FAILED:`；同步撤单失败经 `OnRspOrderAction`（`:712-723`）有回报。本次实拍（§4 G4）。
4. **账户/场所/fencing 拒绝**：本次未触发该类撤单拒绝（未覆盖）；原单同步/异步拒绝均取证（§4 G0）。

## 3. SimVenue 本地联测复跑（交接文档复跑命令，Windows/JDK25）

```powershell
.\gradlew.bat :backend:runtime-runner:test --tests "*VolRevReservationTest" --rerun-tasks
```

结果：**7 用例 0 失败 0 错误 0 跳过**（3.7s）：
`limitsApplyBeforeAnyConfirmationAndZeroDisablesOnlyThatChain` / `fullFillIsNotReleasedUntilAnExitActuallyFills` /
`simVenueFillsBeforeTerminal` / `concurrentOutstandingOrdersRespectAllLimitsEvenAfterReconfiguration` /
`reserveBeforeSubmitAndRollbackLocalFailure` / `simVenueTerminalBeforeFills` / `staleUpdatesCannotReleasePendingFillsOrNextOrder`。

## 4. CTP 柜台会话 · 订单时间线（交接文档回传格式）

原始事件行全部来自 ORS stdout（`agent-simnow/ors-ors-simnow-test-001.log`，无时间戳，
时序以控制面 orders 表 `updated_at` 与下单请求序为准）；映射行来自控制面手动账本。

| 单号 | 场景 | 原始回报序列 | 错误码/原因 | 原量/累计/剩余 | 映射 status/filled/remaining | 柜台终态 | 结论 |
|---|---|---|---|---|---|---|---|
| 900000001050 | au2612 卖平 1（已交割合约，CLOSE 绕过闸门） | `insert rejected` + `insert rejected asynchronously: 148` | 148 无效的ExchangeID字段（au2612 已交割） | 1 / 0 / 1 | REJECTED / 0 / — | 柜台拒 | **异步拒绝 PASS** |
| 900000001051 | GFD 买开 4 @777.00（远离盘口） | `a → 3(458120)` | — | 4 / 0 / 4 | OPEN / 0 / 4 | 在队列 | **零成交挂单 PASS** |
| 900000001051 | 撤单 + 立即二次撤单 | `5(458120)` + `cancel rejected: 26` | 26 报单已全成交或已撤销 | — | CANCELED，后到 CANCEL_FAILED 覆盖（见 §6-②，已修复） | 已撤 | **撤单 PASS + CANCEL_FAILED 编码实拍 PASS** |
| 900000001052 | 买开 6 @779.08 | `a → 0(463898)`，TradeID=262906 | — | 6 / 6 / 0 | FILLED / 6 / 0 | 全成 | **全成+三方对账 PASS** |
| 900000001053 | **timeInForce=FAK** 买开 6 @779.32 | `a → 0(472861)` | — | 6 / 6 / 0 | FILLED / 6 / 0 | 全成 | FAK 被柜台受理成交（行为与 GFD 单无异） |
| 900000001056 | **FAK 买 1 @770.00 远离盘口** | `a → 3(475141)`（**挂簿**）→ `5` | — | 1 / 0 / 1 | OPEN→(人工撤)→CANCELED | 先挂簿后撤 | **FAK→GFD 降级行为实锤 PASS**：真 FAK 不成交应立即死单，柜台却挂簿 |
| 900000001054 | 卖平 6 @买一 | `a → 0(473300)` | — | 6 / 6 / 0 | FILLED / 6 / 0 | 全成 | **平仓按成交手数释放 PASS**（持仓 12→6） |
| 900000001055 | 卖平 6 @779.52 被动挂 | `a → 3(473853)` → `5` | — | 6 / 0 / 6 | OPEN→CANCELED | 已撤 | 撤单链路复验 PASS |
| 900000001057 | 卖平 6 @779.30 被动挂 | `a → 3(475997)` → `5` | — | 6 / 0 / 6 | OPEN→CANCELED | 已撤 | 撤单链路复验 PASS |
| 900000001058 | 收尾卖平 6 @778.66 | FILLED | — | 6 / 6 / 0 | FILLED / 6 / 0 | 全成 | 净敞口归零 |

**终局对账**：au2702 持仓 = 0（柜台查询 = 账本 = 三级额度引擎不在环）；当日成交本地 3 笔
（262906/262907/262908，各 6 手）= CTP 成交快照 3 笔；无在场委托；遗留 ag2706 14 手未触碰。
部分成交（'1'/'2'）与乱序回报场景本轮未获观察窗口（SimNow 撮合深度吞单，见 §6-⑥），保留 GFD 对照结果。

## 5. 交接文档验收矩阵覆盖状态

| 操作 | 通过条件 | 状态 |
|---|---|---|
| A 报买 4（未 NEW/已 NEW/重复 NEW） | 三级各占 4，可用 1/0/2 | 未覆盖（需 Runner-in-loop；引擎侧 SimVenue 已验证） |
| 部成 2 仍排队 | H=2、R=2 | 未覆盖（同上） |
| 部成后撤余 / FAK 部成 | 终态累计对齐后 H=2/R=0 | 未覆盖；**且 FAK 发送层缺失（§6-①），判定不具备条件** |
| 零成交撤单 / 原单拒绝 | 三级全部恢复；同步失败与异步拒绝分别取证 | **异步拒绝 PASS**（G0）；零成交撤单的柜台链路 PASS（G1）；
  同步发送失败未覆盖 |
| 成交先到/终态先到/重复/迟到旧终态 | 只按唯一成交入账 | 引擎侧 SimVenue PASS（7 用例）；柜台侧未复测 |
| 全成后部分平仓 | 平仓成交几手腾出几手 | **柜台侧 PASS**（G7：12→6）；引擎侧 SimVenue PASS |

## 6. 问题清单（按交接文档要求置尾）

1. **[缺陷·阻断 FAK 判定] 发送层硬编码 GFD**：`ctp_trader_session.h:207` 需按
   `request.timeInForce` 映射 `TimeCondition`（FAK/IOC→`THOST_FTDC_TC_IOC`），否则矩阵
   "FAK 部成"行在柜台永远无法通过。行为证据：G5b（FAK 标签单远离盘口仍挂簿）。
2. **[缺陷] 迟到 CANCEL_FAILED 覆盖已终态订单**：柜台已 `5`（CANCELED）后，第二次撤单的
   `OnRspOrderAction(26)` 回报把控制面订单状态覆盖为 CANCEL_FAILED，venue 对账随即报
   `CTP missing order` 卡死后续开仓。影响 Runner 释放逻辑与对账。建议：终态后的回报只入审计不回写状态，
   或 CANCEL_FAILED 不视作在场委托。
3. **[缺陷] trade_id 身份格式断裂**：手动单成交在 `trades` 表为复合格式
   `TEST-001|2026-12-29|262906`，`ctp_trade_snapshots` 为原始 `262906`；
   `CtpVenueReconciler.compareTrades` 严格比对 → 当日首笔手动成交后 venue 对账永久失败
   （`localCount=1 ctpCount=0`）。本轮以 `ctp_trade_baseline` 双格式映射临时放行，
   正确修法是统一 ID 规范或在比对前归一化。
4. **[缺陷] venue 成交对账有 ~30s 快照滞后**：成交后下一个 `publishQuery` 周期内新开仓必被拦，
   属体验问题非资金风险。
5. **[遗留] 旧测试实例随 agent 启动被拉起**：`TEST-STRAT-HEDGE-01` runner 在
   `instance.*.autostart=false` 下仍被 RuntimeAgent 按控制面 deployment desired state 启动
   （orders=0，未开火）。建议所有者对 TEST-STRAT-OPT-01/HEDGE-01 走 deployment deactivate；
   其配置仍指向已交割的 au2612 期权链。
6. **[环境] SimNow 二组行情前置 30011 数据饿死**：TCP 可连但无 tick（`md tick silent >5s;
   rebuilding` 循环）。换 30012 后正常，且启动后约 5 分钟才开始吐数据。`ctp_flow/*.con` 均为
   6 字节空文件——原始报文留档不可用，建议启用适配器流量落盘（交接文档要求保留真实报文）。
7. **[历史] 日志中的 `31 资金不足` 同步拒单**（缺口 1.17e14）为 11 月旧会话行（log 追加跨月），
   与本轮无关；ORS stdout 无时间戳，建议加时间前缀便于回传对账。

## 7. 对账数据整改记录（均为真实状态回写，有审计/备份）

| 操作 | 对象 | 内容 |
|---|---|---|
| 重写基线 | `position_baselines` TEST-001/ag2706 | 指向柜台核实的 14 long 快照（`ae6629ee`，MANUAL，12-29），原 12-25 基线(-88)与柜台不符 |
| 成交基线映射 | `ctp_trade_baseline` | 当日 3 笔成交双格式补齐（复合+原始，共 6 行），修复 §6-③ |
| 订单状态修正 | `orders` 900000001051 | CANCEL_FAILED → CANCELED（柜台实际终态 `5`） |
| 未分配成交认领 | `/strategy-center/unassigned/*/claim` | 15 笔（TEST-001 au2612×13、TEST-GUOSHENG ag2702×2）认领进各 MANUAL 账本 |
| 保证金配置 | `instrument_margins` TEST-001 | 新增 au2702(0.14)、ag2702(0.19)，费率照抄该账户 au2612/ag2612 现行值 |
| 快照捕获 | `position-snapshots/capture` | r1-r3 三次（runKey `volrev-ctp-test-20261229*`），MISMATCH 的 4 项 capture 级遗留
  （SIMVENUE/GUOSHENG 脏分配、dead 策略 daily_state）**未动**，需数据所有者决策 |

190 配置 delta（均有 `.bak-20261229-volrevtest` 备份）：simnow 合约 au2612/ag2612→au2702/ag2702；
行情前置 30011→30012；旧实例 autostart=false（注意 §6-⑤ 不受其约束）。
会话结束时点：agent-simnow-01 + ORS 保持 UP（无残余委托），夜盘可直接续测；
停止命令 `pkill -f runtime-agent-simnow.properties; pkill -x qf-ctp-aeron`。
