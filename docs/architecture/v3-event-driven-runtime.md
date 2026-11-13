# V3 事件驱动运行时设计

- 状态：DRAFT — 待 ADR-004 Ports 收口后进入实现
- 日期：2026-11-14
- 依赖：ADR-004、`venue-freeze-2026-11-12`、`venue-contract.md`
- 范围：runtime / runtime-runner / shared-aeron 消费侧

## 1. 结论先行

V3 不新增进程或消息总线，只重排 runner 内部职责：**Aeron 的 poll 只留在 I/O 线程，策略侧只有一个 `StrategyEventLoop` 线程，所有回调串行，决策链路上没有 5 秒轮询。**

目标（可验收）：

1. `subscription.poll` 只出现在 venue adapter 的 I/O 线程；runtime/strategy 不接触 Aeron subscription。
2. 行情、成交、订单、持仓、组合 delta、timer、control 均为事件，按明确优先级进入同一入口。
3. `Portfolio`、`OrderBookView`、`RiskView` 只由策略线程写；I/O 线程只写自己的队列和最新值槽。
4. 成交后同一轮循环内更新持仓并触发策略回调，不再等 `positionRefreshMillis`。
5. 风险快照过期、行情 gap、对账不一致时，开仓 fail-closed。

边界：runner 进程内运行面、`VenuePorts` 消费侧投递语义、`Strategy` SPI 扩展和 `SimpleHedgingStrategy` 改造。

非目标：不合并 CTP/SimVenue 进程，不采用 C++ trading 的单进程共享内存，不改冻结的 venueId/accountId/exchange/orsId/stream/SBE 字段，不做撮合、UI、跨机事件总线。

**与 ADR-004 的依赖**：V3 是 ADR-004 运行面的下游。现有 `AeronVenueMarketDataPort`、`AeronVenueExecutionPort` 与四个 envelope、`VenuePorts` typed callback 是唯一接缝；V3 不新增身份/字段/stream，也不假设 Ports 已完工——`VenueExecutionPort.subscribe` 的顺序保证、`VenueAccountPort.subscribePositions` 的 adapter 支持按 M0 退出条件补齐。冻结值一个都不能动。

## 2. 现状问题

| 问题 | 代码事实 | 后果 |
|---|---|---|
| 双持仓账本 | gateway 本地 `positions` 由 `onTrade` 即时更新；`Portfolio` 另有 fill/cash 账，且每 5s `clearPositions()` 后全量覆盖 | 两本账口径不同（gateway 只有 net/avg，Portfolio 有 cash/realized/fees）；`clear` 当轮出现 0 持仓窗口；全量覆盖会掩盖 drift |
| 5 秒 risk | `refreshRisk` 每 5000ms HTTP `riskSnapshot`；`ready()` 上限 15s | 决策依赖周期快照；过期拒 OPEN 正确，但成交后无法立即收紧 |
| latest map | `AeronMarketData.accept` 在 I/O 线程写 `ConcurrentHashMap latest`；主循环 `ticks()` 复制全量；每合约只留最后一笔 | 策略看到采样而非事件流；无 gap 事件；`ticks()` 夹带 fallback 拉取；合约多时复制开销线性增长 |
| pending 不可见 | `orders` 私有；runner 的 `onOrderUpdate` 是空实现；策略只能间接看 `openOrders()` | 在途数量进不了敞口，重复发单靠 gateway 去重；对冲/平仓判断偏乐观 |
| 线程边界 | 主循环做策略、下单、持仓覆盖、PnL、drain；`qf-order-events`、`qf-local-risk`、`qf-venue-md-*`、`qf-runner-state`、`qf-closeout`、shutdown hook 各自触碰共享状态 | 无单写者不变量；`lastTicks`/`liveFills` 靠并发容器拼接；hook 线程直接 `drain`/`submit`，与主循环并发 |
| 热加载 | `replaceStrategies` 同步 stop/start，新策略先吃一遍 `marketData` 缓存 | 缓存是最新值不是事件，重放与实时不一致；旧 timer/挂单无统一清理点 |

根因是**状态所有权**：持仓/订单有多个写者和刷新周期，一次故障就会放大成“策略以为 flat、实际有仓”。

## 3. trading 对照

C++ trading 的 `ShmManager.loopMD` 轮询共享内存后调 strategy callback，本质仍是 **poll 包装成 callback**，不是内核 push。可借鉴分层，不是共享内存。

可借鉴：poll 固定在 I/O 层，策略层只看到 callback/事件；单策略线程串行、策略内无锁；session/epoch/fencing、closeout、drain 是一等生命周期；队列满/断流显式降级，不静默跳过。

不可照搬：单进程共享内存与策略直接读写 SHM 环（Aeron 是跨进程日志，有 backpressure/重放/sequence，用这些能力，不复制 head/tail）；所有线程 busy-spin（Java 用 `BackoffIdleStrategy`/park）；I/O 线程直接执行策略或写组合；“回调即成交确认”（`submit` 只表示已发布）。

## 4. 目标架构与线程模型

```text
 CTP_CPP / SIM_JAVA / REPLAY_JAVA adapter
        │  Aeron + SBE（ADR-004 冻结的 channel/stream/字段）
        ▼
 ┌──────────────────── I/O 层（只 poll/解码/校验/入队）────────────────────┐
 │ qf-venue-md-<stream>     qf-order-events        qf-venue-account       │
 │  decode + seq/gap        order/trade + dedup    snapshot 轮询(仅对账)   │
 └───────────────┬──────────────────┬──────────────────────┬──────────────┘
                 ▼                  ▼                      ▼
          MdSlot(每合约最新)    ExecInbox(有界,不丢)    PositionInbox
                 └──────────────────┴──────────┬───────────┘
                                               ▼
                              StrategyEventLoop（唯一策略线程）
                 ┌─────────────────────────────┼─────────────────────────────┐
                 ▼                             ▼                             ▼
          PositionKeeper/Portfolio       OrderBookView                  RiskView
                 └─────────────── Strategy callbacks（串行）───────────────┘
                                               │
                                               ▼
                                 OrderSink → VenueExecutionPort.submit
                                               │
                                               ▼  Aeron order/cancel（单写者）
```

| 线程 | 拥有 | 禁止 |
|---|---|---|
| `qf-venue-md-*` | subscription、seq tracker、MdSlot | 写 Portfolio、调策略、发单 |
| `qf-order-events` | order/trade subscription、trade dedup、epoch 过滤 | 改持仓、改订单簿（V3 起订单簿归 loop） |
| `qf-venue-account` | 账户/持仓快照轮询（默认 5s，仅对账） | 参与决策、写 Portfolio |
| `qf-strategy-loop` | Portfolio、OrderBookView、RiskView、策略实例、order publication | 阻塞等待 HTTP、sleep 长于 1ms |
| `qf-control-plane` | 配置/部署状态拉取、指标上报 | 直接改策略状态；只投 ControlEvent |
| `qf-alerts` | 告警 HTTP | 发单 |

关键不变量：`Portfolio`/`OrderBookView`/`RiskView` 的每个公开方法入口断言 `Thread.currentThread() == loopThread`；Aeron publication 的 `offer` 只在 loop 线程调用。事件入口是唯一跨线程边界。

```java
// single thread, no locks on Portfolio/OrderBookView
while (running) {
    drainControlAndExecution(64);          // Control > Fill > OrderUpdate > Position
    drainOneMarketDataPerInstrument();     // last-wins, gap-gated
    fireDueTimers();
    publishDeltas();                       // PortfolioDelta after each applied batch
}
```

## 5. 事件模型

```java
sealed interface RuntimeEvent permits Md, Fill, OrderUpdate, Position,
        Delta, Timer, Control, Health, Gap {}

record Md(MarketDataEnvelope e) {}
record Fill(TradeEnvelope e) {}
record OrderUpdate(OrderUpdateEnvelope e) {}
record Position(PositionEnvelope e) {}
record Delta(PortfolioDelta e) {}
record Timer(long nowNanos, Kind kind) {}     // 100ms / 1s / session
record Control(ControlCommand cmd) {}          // RELOAD/DRAIN/CLOSEOUT/SHUTDOWN/MODE
record Health(VenueHealth h) {}
record Gap(String venueId, String instrumentId, long expectedSeq, long actualSeq) {}
```

**优先级**（同一轮循环内）：`Control`（shutdown/drain/closeout 最高，RELOAD 在批次边界应用）→ `Fill`（绝不丢）→ `OrderUpdate`（同一 `clientOrderId` 的 `sequence` 单调，旧序/回退丢弃）→ `Position`/`Gap`/`Health` → `Timer`（到期才投递，合并同 kind）→ `Md`（每合约只保留最新，按 `(venueId, instrumentId)` 合并）。

批次预算：每轮最多 64 条执行事件，必须处理一次行情，防止成交风暴饿死行情；控制事件不设预算。

**顺序与不丢**：

- 行情：`seq` 作用域按 ADR-004 §5.1；重复/旧序丢弃并计数；gap 产生 `Gap`，该合约进入 WARMUP，恢复前不回调策略、不允许开仓。
- 成交：按 `tradeId` 幂等，durable dedup 文件保留；重复投递只计数不重复记账。
- 订单：`filledQty` 是累计值，乱序到达取 max；终态粘滞，终态后不回到 NEW。
- 跨流无全序：成交/回报可能乱序，记账必须可交换（tradeId、累计 filledQty），策略不得假设先成交后回报。
- 行情可合并；成交、订单、持仓、控制不可合并、不可静默丢弃。

入口伪代码：

```java
final class EventInbox {
    private final MpscArrayQueue<RuntimeEvent> exec = new MpscArrayQueue<>(1 << 16);
    private final ConcurrentHashMap<String, MarketDataEnvelope> md = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<String> dirty = new ConcurrentLinkedQueue<>();

    void publishExec(RuntimeEvent e) {           // Fill/OrderUpdate/Position/Control
        int spins = 0;
        while (!exec.offer(e)) {                 // 不丢：短暂自旋，超时则 fail-stop
            if (++spins > 20_000) throw new FatalQueueOverflow();
            LockSupport.parkNanos(50_000);
        }
    }
    void publishMd(MarketDataEnvelope e) {       // 可合并：同合约覆盖
        md.put(e.venueId() + '|' + e.instrumentId(), e);
        dirty.offer(e.venueId() + '|' + e.instrumentId());
    }
}
```

## 6. 持仓与组合 delta

**scope**：`PositionKey(venueId, accountId, instrumentId)`；账户间不净额，`Portfolio` 按 key 存，多账户只读聚合、不跨账户对冲。

**启动**：`BOOTSTRAP` 先取 `VenueAccountPort.positions()`；`asOf` 超过 `staleAfterMs` 或本地无持久账本则进 `WARMUP`，只允许撤单/平仓；与本地一致后 `READY`。

**增量**：成交在 loop 立即 `applyFill`，同批次更新 `netQty/avgPrice/realized/cash/fees` 并产生 `PortfolioDelta`；策略先见新持仓，再见下一笔行情。`PositionEnvelope` 只对账/补齐，不覆盖已确认成交（drift 超阈值除外）。

**pending**：`OrderBookView` 以 `(venueId, accountId, clientOrderId)` 为键，保存 `remainingQty`、`status`、`offset`。敞口必须含在途：

```text
netExposure(i)    = netQty(i)
pendingExposure(i)= Σ signedRemaining(order, i)
totalExposure(i)  = netExposure(i) + pendingExposure(i)
```

下单前看 `totalExposure`；`OPEN` 被拒时不得退回无 pending 的估算。

**对账**：每 30s 或 session 事件比对快照；`|local - snapshot| > driftTolerance` 产生 `Health(DRIFT)`，进 `RECONCILING`（只 reduce/cancel），补齐回 `READY`。本地账本为空可 seed；非空只能报 drift，不能静默覆盖。

**stale fail-closed**：risk/position 快照由控制面线程拉取后投事件，loop 不发起 HTTP；`RiskView.fresh(now)` 不满足（age 超限、session 非 READY、gap、对账中）时拒 `OPEN`，`CLOSE`/`CANCEL` 始终允许；原因写指标和回调。

**delta 不放在 venue 层**：venue 只发 `TradeEnvelope`/`OrderUpdateEnvelope`/`PositionEnvelope`；`PortfolioDelta` 由 runtime 的 `PositionKeeper` 计算，字段至少：

```java
record PortfolioDelta(String venueId, String accountId, String instrumentId,
                      int netQty, int pendingQty, double avgPrice,
                      double realized, double cash, double fees,
                      long version, long asOfNanos) {}
```

`version` 单调递增，策略可用它做幂等/去重；delta 只在 loop 线程产生和消费。

## 7. SimpleHedging 示例

现状 `SimpleHedgingStrategy` 只在对冲合约行情到达时计算 `portfolio.netDelta(deltas)`，`|Δ| > threshold` 就以 `ceil(|Δ|)` 发单。问题：不含 pending、不在成交后重算、无迟滞、每次行情都可能重复发单。

目标公式（`h` 为对冲合约，`i ≠ h` 为风险合约）：

```text
E = Σ_i netQty_i * delta_i * multiplier_i          // 已成交净敞口
P = Σ_i signedRemaining_i * delta_i * multiplier_i // 在途敞口
R = E + P + netQty_h * delta_h                     // 残差
|R| > θ_open 且 armed  →  q = lotRound(min(maxOrderQty, |R| / |delta_h|))
side = sign(R) > 0 ? SELL : BUY
|R| < θ_close → armed = true                        // 迟滞，防止抖动
```

改造要点：

- 触发源改为 `onFill`、`onPortfolioDelta`、`onOrderUpdate`（终态）和 200ms timer；不再只依赖对冲合约行情。
- 计算使用 `context.exposure(deltaSet)`，内部含 pending；`OrderBookView` 暴露 `signedRemaining`。
- 发单前检查 `risk.allowsOpen()`、`orders.canOpen()`、`maxPosition`；不满足则只记录 `HEDGE_BLOCKED`。
- `armed/cooldown` 状态归策略线程所有；同一 `(instrument, side, price)` 的重复 intent 由 `clientOrderId`/requestId 幂等，gateway 去重只作最后防线。
- `onStart` 用当前快照重建 `armed`，不重放历史成交；`onStop` 撤销未成交的 hedge 单或交给 drain。

## 8. 恢复与故障

| 故障 | 检测 | 动作 | 恢复 |
|---|---|---|---|
| MD image 丢失/重连 | `imageUnavailable`、2s 无 tick | 该 venue 进 WARMUP，拒 `OPEN` | 新 image + 新 `sourceSessionId/epoch`，seq 重建 scope，补快照后 READY |
| seq gap | `SequenceTracker` | 发 `Gap`，该合约停止回调 | 快照/重放补齐；禁止“跳过继续” |
| epoch/fencing 变化 | envelope `sourceSessionId/epoch/fencingToken` | 旧 epoch 事件丢弃并计数 | 新 session READY 后恢复 |
| exec 队列满 | `remainingCapacity()` | I/O 短暂自旋，超时 fail-stop；绝不丢 | 重启并从 dedup/快照恢复 |
| MD 队列满 | dirty 长度/覆盖计数 | 同合约覆盖，计数 `md_dropped` | 下一 seq gap 触发 WARMUP |
| 控制面不可用 | 状态/风险 HTTP 超时 | 保持最后配置；lease 过期转 INACTIVE，只平仓 | 控制面恢复后重放状态 |
| 订单 publication 断连 | `isConnected=false` | 立即禁 `OPEN` | 重连先撤全部本地 working，再恢复 |

Aeron 重连不重置本地订单账本：`clientOrderId` 由持久 block 分配，重连先 cancel 本地 working，再接受新回报；旧 epoch 迟到回报只更新审计，不更新 `OrderBookView`。

## 9. 生命周期

状态机：`BOOTSTRAP → WARMUP → READY → RECONCILING/DEGRADED → DRAINING → CLOSED`。

- **hot reload**：控制面线程解析配置并构建新策略（不碰运行态）；投 `Control(RELOAD)`；loop 在批次边界 `old.onStop` → 替换 → `new.onStart(snapshot)`；`Portfolio/OrderBookView` 不重置；`deploymentGeneration` 递增，旧 generation 的成交/回报丢弃；构建失败保留旧实例。
- **closeout**：session timer 产生 `Control(CLOSEOUT)`，loop 内用 `OrderBookView` + 最新行情发 CLOSE；不再由独立线程读 Portfolio 决策。
- **drain**：`Control(DRAIN)` → 禁 OPEN → 撤全部 working → 按 `totalExposure` 平仓 → 等 terminal + 新快照；超时 `DRAIN_TIMEOUT` 并 fail-stop；查询失败视为 UNKNOWN，不当作 flat。
- **shutdown**：hook 只置 atomic 并投 `Control(SHUTDOWN)`，join loop（30s）；loop drain 后关闭 port/gateway/publication；hook 不再直接 `submit`。
- **单写者**：`applySubmit` 在 loop 内先记 PENDING 再 publish；`Fill/OrderUpdate` 只由 loop 应用；跨线程只读导出不可变 snapshot。

## 10. 观测与测试

延迟预算（p99，单机）：

| 段 | 预算 |
|---|---|
| Aeron fragment → inbox | 200µs |
| inbox 排队 | 2ms |
| 策略决策（含指标） | 5ms |
| order publish | 500µs |
| fill → Portfolio 更新 | 1ms |
| fill → 策略回调 | 5ms |
| timer 抖动 | 2ms |

指标：`md_gap_total`、`md_duplicate_total`、`md_dropped_total`、`exec_queue_depth`、`exec_queue_block_ms`、`event_loop_lag_ms`、`decision_latency`、`order_publish_latency`、`risk_age_ms`、`snapshot_age_ms`、`position_drift`、`pending_orders`、`delta_version`、`warmup_seconds`。

测试：

- 单元：seq/gap/重复、coalescer 覆盖、`applyFill` 幂等、`filledQty` 回退、RiskView 过期、drain 状态机。
- 集成：fake venue port 回放录制帧；队列打满；gap 注入；控制面超时；hot reload 期间成交。
- E2E：SimVenue + runner，覆盖开仓→成交→对冲→closeout→drain→重启。
- conformance：同一套用例跑 CTP 录制帧、SimVenue、Replay（ADR-004 §9）。
- 确定性：同一事件日志重放，Portfolio/决策序列逐字节一致。

## 11. 迁移顺序

| 阶段 | 内容 | 退出条件 |
|---|---|---|
| M0 Ports 收口 | 现有 `AeronVenueMarketDataPort`/`AeronVenueExecutionPort` 作为 I/O 起点；补 `subscribe` 顺序保证、`VenueAccountPort` 快照、envelope 全量校验；gateway 隐藏到 port 后 | conformance 绿；runtime 不直接依赖 `AeronOrderGateway`；冻结哈希不变 |
| M1 事件总线 | `RuntimeEvent`/`EventInbox`/`MdCoalescer`/指标；MD 双写 shadow（旧 latest + 新事件） | 事件计数与 poll 计数一致；shadow 零丢；延迟达标 |
| M2 StrategyEventLoop | 把 `RuntimeEngine.onMarketData/onTimer` 迁到 loop；Portfolio/OrderBookView/RiskView 单写者；Strategy 增加 default 回调 | 线程断言通过；replay 决策与旧路径一致 |
| M3 runner | 去掉 5s `refreshPositions`、`latest` map、HTTP 风险轮询入决策；fill/order/position/control 全部事件化 | 决策路径无 HTTP；pending 可见；24h shadow 零 drift |
| M4 simple_hedging | 含 pending 的残差、fill/timer 触发、迟滞、幂等 | 同一行情不重复对冲；回放 PnL 与手工计算一致 |
| M5 live | shadow → 单账户 canary → 全量；保留 feature flag 回滚 | 连续 5 个交易日无 P0；drain 100% flat 或显式失败 |

每阶段双读/双订阅，回滚开关独立；M3 前不删旧 `MarketDataMessage` 适配层。

## 12. 风险、开放问题、验收

风险：

- loop 瓶颈：coalescer + 批次预算，压测 10x 峰值。
- 执行队列反压 Aeron：确认 C++ publisher 行为，避免拖垮行情流。
- 跨流乱序：策略若假设成交先于回报会算错，SPI 需写死。
- 热加载：旧 timer/未撤单不清理会留下幽灵仓位。
- 多账户：单 loop 或每账户一个，待定。
- `subscribePositions` 在 CTP adapter 的可用性（TODO：M0 确认；不支持则保留 5s 快照对账，但不得进入决策）。

开放问题：

1. `PortfolioDelta` 的 `realized` 是否分账户暴露？
2. MD coalescer 在千合约下的内存上限。
3. timer 100ms 是否满足 closeout；更细需 busy-spin 预算。
4. 保留 `MarketDataMessage` 兼容层，还是全量迁到 envelope。

验收标准：

1. `grep` 证明 `subscription.poll` 只出现在 `shared/aeron` 的 I/O 实现中。
2. 所有策略回调运行在同一命名线程；跨线程调用触发断言。
3. 成交到持仓可见 p99 < 1ms；决策链路无 5s 轮询、无同步 HTTP。
4. 在途订单计入敞口，重复 intent 不产生重复成交。
5. risk/snapshot 过期后一个事件内拒绝 OPEN，CLOSE 仍可用。
6. seq gap 后该合约不交易，恢复需快照，不能静默跳过。
7. drain 结束要么 flat，要么显式失败并告警。
8. 同一事件日志 replay 结果确定。
9. ADR-004 冻结项（身份/stream/SBE 字段与哈希）零变更。
