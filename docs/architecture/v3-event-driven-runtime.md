# V3 事件驱动运行时设计

**Revision 2（2026-11-14）** · 状态：DRAFT — 设计层 P0 已按独立评审重写，待复审；实现进行中（评审后仅有缓解补丁，核心 P0 未关闭）

- 前版：Revision 1（sha256 `91af16334af6a45c197dcd6192818d471d2fbed1282bb666f0eb7710aca60abd`，290 行，评审结论 REJECT）
- 评审：`docs/reviews/2026-11-14-v3-architecture-review.md`
- 依赖：ADR-004、`venue-freeze-2026-11-12.md`、`venue-contract.md`
- 范围：runtime / runtime-runner / shared-aeron 消费侧
- 边界：只描述运行面语义。ADR-004 冻结的 venueId/accountId/exchange/orsId、stream 分配、SBE 字段 ID 一个都不改。

## 0. 本版如何关闭 review P0

本版不是给 Rev1 追加一段“回应”，而是重写与评审冲突的表述：

- 把“端到端绝不丢”拆成四层可证明的契约（adapter → transport → ingress → ledger），明确哪一层由谁保证，以及保证不了时如何显式失败。
- 把“唯一账本”写成所有权 + WAL + 恢复点 + 快照水位，而不是一句原则。
- 把 gateway 降级为纯 I/O（解码/去重/seq/epoch），删除它的 positions/orders 决策路径。
- 把 control 与 exec 拆成两条独立有界队列，删除 I/O 线程秒级自旋。
- 把热加载改成“旧 generation 只限制命令、不限制真实成交；先撤旧 working 再切换”。
- 把行情拆成 lossless `MdEvent` 与可合并 `LatestQuote`，并重写 replay 等价性口径。
- 把迁移顺序改成 M0a（契约/字段/快照）→ M0b（单账本/WAL）→ M1（事件总线）→ M2（loop 无 HTTP/JDBC）→ M3（cutover）→ M4（hedging）→ M5（live），每阶段给可执行退出证据。

| P0 | 评审问题 | 本版落点 | 关闭证据所在阶段 |
|---|---|---|---|
| P0-1 | 端到端“成交/订单绝不丢”只在 runner 内部成立 | §1.2 分层保证、§5.2–§5.3 队列与 fatal、§8.3 adapter no-drop 契约 | M0a、M1、M5 |
| P0-2 | Fill/Position 记账不可交换，refresh 与 live fill 双重记账 | §6.3–§6.5 唯一账本、`filledQty=max()`、顺序语义 | M0b |
| P0-3 | 快照 asOf/stale 本地伪造，WARMUP/READY/drain flat 不可信 | §7 快照字段与 `trusted()` 谓词 | M0a（V-08/V-09） |
| P0-4 | 热加载/epoch 丢弃真实成交，旧挂单不清理 | §9.1–§9.3 事件分类与 reload 状态机 | M2、M3 |
| P0-5 | 单写者只在设计里，gateway 账本与重连撤单跨线程 | §4.2–§4.3 所有权表与 buffer 独占 | M0b |
| P0-6 | 队列自旋 1 秒、control 饿死、异常被吞 | §5.2–§5.4 独立 control 队列与 fatal handler | M1 |
| P0-7 | 决策链路仍有同步 HTTP/JDBC | §11 loop 调用点清单与缓存策略 | M2 |
| P0-8 | sequence/tradeId 语义与 wire 不一致 | §5.5、§6.3、§10.3 | M0a（V-04/V-06/V-11） |
| P0-9 | MD 合并改变指标语义，replay 确定性口径错误 | §10 双流语义与 replay 等价规则 | M1、M2 |
| P0-10 | 迁移顺序不可证明，M2 在账本拆分前要求单写者 | §14 重排与逐阶段退出证据 | M0a–M5 |

**边界说明**：本表只表示“设计层已给出可实施、可验收的规则”。代码关闭状态见 §2.2 与 §16；本版不声称 Ports、CTP adapter、WAL、控制面 flatten 已经完成。

## 1. 结论先行

V3 把 runner 从“主循环 + 多个后台线程各自改共享状态”改为：**每个 venue 一个 I/O 线程 + 一个策略 loop + 一个账本线程**。所有影响仓位/敞口/订单簿状态的写操作只在 loop 线程发生；I/O 线程只做解码、身份过滤、去重、sequence/epoch 校验和入队。

### 1.1 三条不变量

1. **状态单写者**：`PositionKeeper`、`OrderBookView`、`RiskView`、`Closeout`、`deploymentGeneration` 只有 loop 线程能写；I/O、control、risk、shutdown hook 都只能投事件或写不可变快照槽。
2. **成交只应用一次**：幂等键 `(venueId, tradingDay, tradeId)`；先 WAL 后改内存；重启按 checkpoint + WAL 重放，重放本身也走同一幂等路径。
3. **不可信就不决策**：行情 gap、risk 过期、快照不可信、session 非 READY、对账 drift 时，开仓 fail-closed；平仓/撤单始终允许。

### 1.2 分层保证（说清楚“绝不丢”到底保证到哪一层）

V3 **不承诺** wire 层 exactly-once。承诺的是：**exec 传输 at-least-once 或显式 fatal，账本按幂等键应用，最终效果 exactly-once。**

| 层 | 承诺 | 实现机制 | 承诺不成立时 |
|---|---|---|---|
| L0 adapter 出站 | exec 事件不得静默丢 | 有界队列满 → 有限阻塞 → durable spool → 仍失败则进程 fatal | 正常 `exec_dropped_total=0`；>0 禁止 live |
| L1 Aeron transport | 可重放/可检测 | stream + seq + session/epoch；retention 由 Aeron 配置保证 | 检测 gap，进入 `ExecGap` 对账 |
| L2 runner ingress | 不静默丢、不阻塞 I/O | 有界 exec 队列；满则 `FatalExecutionException`，不做秒级自旋 | 进程 fatal，重启后从 WAL + 快照恢复 |
| L3 ledger | 成交效果 exactly-once | `(venueId, tradingDay, tradeId)` 去重 + WAL + 幂等 apply | 重复事件只计数，不重复记账 |
| L4 snapshot | 不伪造新鲜度 | `asOf/stale/staleAfterMs/snapshotId/source` 全部来自 venue/控制面 | 缺字段即 `stale=true`，WARMUP |
| L5 recovery | 重启后账本可解释 | checkpoint + WAL + dedup journal + venue 快照 | 无法解释 → REDUCE_ONLY，不报 flat |

CTP adapter 当前 `kMaxOutbound=8192` 且队列满 `outboundDropped_++`，只满足“可检测丢失”，不满足 L0。**L0 未通过前，V3 不得接 live；该改造是 M5 的前置条件，不属于 M0a。**

### 1.3 目标（可验收）

1. `subscription.poll` 只出现在 `com.quantlink.fin.aeron.io` / `runner.io` / adapter 实现；strategy loop 内为零。
2. control、exec、MD 三条路径分离；control 独立有界队列，每轮优先 drain。
3. `PositionKeeper`/`PortfolioView`/`OrderBookView`/`RiskView` 每个公开方法入口断言 loop 线程。
4. 成交进入 loop 后同轮更新仓位并触发 `onFill`，不再等 `positionRefreshMillis`。
5. 订单发布只有 loop 一个 writer；每个 publication 一个独占 buffer。
6. 重启后从 checkpoint + WAL 恢复到崩溃前最后一条已应用记录，重复/缺失可解释。
7. 决策链路无 HTTP、无 JDBC、无文件 IO、无同步日志刷盘。
8. 行情 gap 后该 scope 停止回调，直到 snapshot/reset；不允许“跳过继续”。

### 1.4 非目标与 ADR-004 冻结边界

非目标：

- 不合并 CTP/SimVenue 进程；不采用 C++ trading 的单进程共享内存。
- 不做撮合、UI、跨机事件总线。
- 不改变 `venueId/accountId/exchange/orsId` 映射、stream 表、SBE message/field ID。
- 不把 control plane 变成交易热路径的一部分。

冻结项检查（本版不引入任何 wire 变更）：

| 冻结项 | 本版处理 |
|---|---|
| `venueId = venue_configs.id`、`accountId = accounts.id`、`exchange = instruments.exchange`、`orsId = ors_instances.ors_id` | 原样引用，不新增别名 |
| stream 分配（可选值见 `venue-freeze-2026-11-12.md` §2） | 原样引用；本版只规定 reader/writer 角色，不改值 |
| SBE message/field ID 与冻结哈希 | 不改；`intentId` 是运行时字段，不进 wire |
| `OrderUpdateV2.sequence` | 明确为 `(venueId, sourceSessionId, sourcePublicationEpoch)` 的 **stream-global** 单调序号，不能推断 per-order gap |
| Position/Account/Session 字段 | 使用 ADR-004 §5.3/§5.4 已定义字段；本版只增加消费侧语义，不新增 SBE 字段 |

## 2. 现状基线与评审后状态

### 2.1 评审时的问题（Rev2 要消除的对象）

| 问题 | 代码事实（评审时） | 后果 | Rev2 处置 |
|---|---|---|---|
| 三路持仓账本 | gateway `positions` 由 poll 线程 `onTrade` 即时更新；`Portfolio` 另有 fill/cash 账；`refreshPositions` 每 5s 全量覆盖；`liveFills` 再补一次 | 双重记账窗口、口径不一致、drift 被覆盖 | §6 删除 gateway positions 决策路径；`PositionKeeper` 唯一写者；refresh 只对账 |
| 5 秒 risk + 每单 HTTP | `refreshRisk` 5s HTTP；`AeronOrderGateway.submit` 每笔 OPEN 同步 `indicatorGate` | 控制面一次 5s 超时卡住 loop；控制面宕机拒开仓 | §11 gate 缓存 + risk 快照槽 |
| latest map + MD fallback | `AeronMarketData.ticks()` 复制全量 latest；2s 无 tick 时 HTTP fallback | 采样而非事件；双源；无 gap | §10 `MdEvent` + `LatestQuote`；删除 fallback |
| pending 不可见 | gateway `orders` 私有；`CANCEL_REQUESTED` 被 `openOrders()`/`queueDepth()` 跳过 | 撤单未确认时 pending 归零，重复下单 | §6.8 `OrderBookView` 保留到 terminal |
| 线程边界 | 主循环做策略/下单/持仓覆盖/PnL/drain；`qf-order-events`、`qf-local-risk`、`qf-runner-state`、`qf-closeout`、shutdown hook 各自碰共享状态 | 无单写者；buffer/publication 多写者 | §4 所有权表；buffer 独占 |
| 热加载 | loop 内同步 stop/start；新策略吃 latest 缓存；旧挂单靠一次 cancel 尝试 | 旧成交被当“旧事件”丢；幽灵仓位 | §9 reload 状态机 + orphan fill |
| sequence/tradeId | CTP order `sequence` 是全局；tradeId 当日唯一；dedup 只按 tradeId 且 100k LRU 非线程安全 | per-order gap 误判；跨日误杀；dedup 文件损坏 | §5.5 stream-global 语义；dedup key 加 tradingDay + journal |
| 快照假新鲜 | `ControlPlaneVenueAccountPort` 成功即 `Instant.now()`、`stale=false`；PositionSnapshot 只有 long/short/avg | READY/drain flat 建立在假字段上 | §7 透传 asOf/stale + 全字段 |
| 无持久账本 | `Portfolio` 纯内存；无 WAL/最后应用位点 | 重启只能靠快照猜 | §6.7 WAL + checkpoint |
| loop 内 JDBC/文件 IO | `DeploymentConfigLoader.load` 每 5s；`Files.exists(killFile)` 每轮；`reportHotState` 5s | 违约硬约束 §6 | §11 调用点表 |

### 2.2 评审后已合入的缓解补丁（不构成 P0 关闭）

| 提交 | 内容 | 为什么不是关闭 |
|---|---|---|
| `c277ac9` | VenuePorts 快照字段/缺口回调、删除 MD HTTP fallback、账号端口开始透传 asOf/stale | Ports 仍有默认 `throw`；`ControlPlaneVenueAccountPort` 仍有 `Instant.now()` fallback，需逐项复核 |
| `f8d03a3` | `FatalExecutionException` + fatal handler；ADR-004 明确 sequence 为 stream-global | runner 仍有其他 catch 路径；gateway 账本未拆 |
| `e2d190f` | fill 双重应用保护；trade dedup 按 tradingDay | 仍是 gateway/Portfolio 双账本；无 WAL |
| `1a82bf1` | hot swap 前 cancel 旧 working orders | 未等 terminal、未转移、未处理 reload 期间成交 |
| `74f5427` | reconcile lag 时保留本地 working | risk 线程仍可直接改本地订单集合 |
| `3d770c6` | publication/cancel buffer 串行化 | 仍是同一 buffer 多入口；未做 loop 单写者 |

结论：这些补丁降低了事故概率，但 §2.1 的所有权问题仍在。Rev2 仍按“未关闭”设计。

## 3. trading 对照

C++ trading 的 `ShmManager.loopMD` 轮询共享内存后调 strategy callback，本质仍是 **poll 包装成 callback**，不是内核 push。可借鉴的是分层与生命周期，不是共享内存。

可借鉴：

- poll 固定在 I/O 层，策略层只看到 callback/事件。
- 单策略线程串行、策略内无锁。
- session/epoch/fencing、closeout、drain 是一等生命周期。
- 队列满/断流显式降级，不静默跳过。

不可照搬：

- 单进程共享内存与策略直接读写 SHM 环。Aeron 是跨进程日志，有 backpressure/重放/sequence，应使用这些能力，不复制 head/tail。
- 所有线程 busy-spin。Java 用有界 backoff；I/O 线程单次阻塞预算 <100µs。
- I/O 线程直接执行策略或写组合。
- “回调即成交确认”。`submit` 只表示已发布，成交只认 TradeEnvelope。

## 4. 目标架构与线程模型

### 4.1 组件图

```text
 CTP_CPP / SIM_JAVA / REPLAY_JAVA adapter
        │  Aeron + SBE（ADR-004 冻结的 channel/stream/字段）
        ▼
┌──────────────────────── I/O 层（decode / filter / enqueue）────────────────────────┐
│ qf-venue-md-<venue>          qf-venue-exec-<venue>         qf-venue-account-<venue>│
│ poll + seq/gap               poll + dedup + seq/epoch      snapshot/session poll    │
│ MdEvent ring + LatestSlot    exec queue                    SnapshotSlot             │
└──────────────┬───────────────────────┬───────────────────────────┬──────────────────┘
               ▼                       ▼                           ▼
        MdPipe(lossless)          execQueue(有界)             SnapshotSlot(版本化)
               └───────────────────────┼───────────────────────────┘
                                       ▼
                         qf-strategy-loop（唯一策略线程）
        ┌──────────────────────────────┼──────────────────────────────┐
        ▼                              ▼                              ▼
  PositionKeeper                 OrderBookView                    RiskView
  （唯一持仓写者）                （唯一订单写者）                  （只读缓存）
        └──────────────── Strategy callbacks（串行）────────────────┘
                                       │
                                       ▼
                                   OrderSink
                                       │
                                       ▼
                         VenueExecutionPort.submit / cancel
                                       │
                                       ▼
                            Aeron publication（loop 单写者）
                                       │
                                       ▼
                              WAL（mmap，ledger 线程 fsync）
```

### 4.2 线程与所有权

| 线程 | 拥有 | 允许 | 禁止 |
|---|---|---|---|
| `qf-venue-md-<venueId>` | MD subscription、seq tracker、per-instrument ring/slot | 解码、seq/gap、写 ring/slot | 写 Portfolio/订单、调策略、发单、HTTP、文件 IO |
| `qf-venue-exec-<venueId>` | exec subscription、venue/account 过滤、epoch/fencing guard、trade 快速去重、per-order filter cache | 解码、快速去重、seq/epoch、入 exec queue | 写 canonical 订单/持仓、调策略、cancel、publication、HTTP |
| `qf-venue-account-<venueId>` | 账户/持仓/session 快照轮询（默认 2s） | 写版本化 SnapshotSlot | 参与决策、写 PositionKeeper |
| `qf-control-plane` | 配置/部署/registry/risk/indicatorGate 拉取、lease、kill-file 监听、热加载构建、指标上报 | 构建新策略、写 RiskCache/Control 事件 | 直接改策略状态、写订单/持仓、发单 |
| `qf-strategy-loop` | PositionKeeper、OrderBookView、RiskView、Strategy、Timer、Closeout、reload/shutdown 状态机、order publication | 处理事件、应用成交、生成 intent、publish | 任何阻塞调用（HTTP/JDBC/文件 IO/同步刷盘/长 sleep） |
| `qf-ledger` | WAL 文件、fsync、rotate、checkpoint | 持久化、发布 durableLsn | 决策、发单 |
| `qf-alerts` / `qf-telemetry` | 告警、指标、PnL 外发 | 异步 HTTP/Aeron | 回写运行态 |

补充规则：

- 不存在 `qf-local-risk` 决策线程。风险检查是 loop 内的纯函数；控制面只提供快照。
- 不存在 `qf-closeout` 决策线程。closeout 由 loop 的 session timer 驱动。
- 不存在 `qf-runner-drain` 决策线程。shutdown hook 只投 `Control(SHUTDOWN)`。
- 旧 `qf-runner-state` 的职责并入 `qf-control-plane`。

### 4.3 单写者不变量

| 对象 | 唯一写者 | 其他线程如何读 | 强制手段 |
|---|---|---|---|
| Aeron order/cancel publication | loop | 不读 | `Thread.currentThread()` 断言；每个 publication 一个 writer |
| `UnsafeBuffer`（编码） | 所属 publication 的 writer | 不共享 | 一个 publication 一个 buffer；禁止字段级共享 |
| `PositionKeeper` | loop（含 BOOTSTRAP 重放） | 导出不可变 `PositionSnapshot` | 入口断言 + 包可见性 |
| `OrderBookView` | loop | 导出不可变 `OrderView` | 入口断言 |
| `RiskView` | loop（从版本化槽拷贝） | control 线程只写槽 | 槽版本号；loop 记录已消费版本 |
| `Closeout` | loop | 不读 | 定时器只在 loop |
| `deploymentGeneration` / `commandGeneration` | loop | control 只读副本 | reload 状态机 |
| shutdown 状态 | loop | hook 只置 atomic + 投事件 | hook 不碰 gateway/port |
| WAL 追加 | loop | ledger 只读已追加段 | 单生产者；LSN 单调 |
| WAL fsync/rotate | ledger | loop 只读 durableLsn | 单写者 |

`RiskView` 的写法要特别说明：control 线程拉取后写 `RiskCacheSlot`（immutable + version）；loop 在每批事件开始时如果发现版本变化，才拷贝进 `RiskView`。这样 `RiskView` 仍然只有 loop 一个写者，控制面线程永远不直接改策略可见状态。

`OrderBookView` 不保存“决策用 pending”之外的任何 venue 私有状态。`qf-venue-exec` 可以保留一个 **filter cache**（per-clientOrderId 的 lastSequence、terminal 标记）用于快速丢重复/回退，但该缓存：

- 只服务过滤，不暴露给策略；
- 可由 stream 重放重建；
- 与 `OrderBookView` 冲突时，以 loop 的 `OrderBookView` 为准；
- 不得用于撤单、风控或敞口计算。

`qf-venue-exec` 的 trade dedup 只是**快速过滤**，不能是唯一防线：canonical 幂等键 `(venueId, tradingDay, tradeId)` 在 loop 的 `applyTrade` 里，由 journal + WAL 保证。I/O 过滤不得把一笔真实成交永久丢弃；不确定时宁可入队，让 loop 去重。

### 4.4 loop 主循环伪代码

```java
while (running) {
    // 1. control 优先，独立队列；每轮 drain 有上限，但容量远高于常规
    for (ControlEvent c : controlQueue.drain(MAX_CONTROL_PER_ROUND)) {
        applyControl(c);                    // RELOAD/DRAIN/CLOSEOUT/SHUTDOWN/KILL/RECONNECTED
    }
    if (fatal.get()) { fatalShutdown(); break; }

    // 2. 执行事件：有界预算，绝不丢；行情不能饿死
    int execCount = execQueue.drain(EXEC_BUDGET, this::applyExec);

    // 3. 快照槽：只在版本变化时应用
    applySnapshotSlots();

    // 4. 行情：lossless ring 优先喂指标/bar；latest slot 只给 quote-only 消费者
    int mdCount = mdPipe.drainLossless(MD_BUDGET, this::onMdEvent);
    mdPipe.publishLatestTo(strategy);        // 不推进 seq，不替代事件

    // 5. timer / closeout / delta
    fireDueTimers(nowNanos());
    flushDeltas();                           // PositionDelta 在 apply 后批量产生

    if (execCount == 0 && mdCount == 0 && controlQueue.isEmpty()) {
        backoff.idle();                      // parkNanos(50µs)，最长 1ms，不做业务阻塞
    }
}
```

`applyExec` 的固定顺序：`Fill`（先记账）→ `OrderUpdate`（更新订单簿，终态粘滞）→ `ReconcileReport`。同一批里如果先收到 OrderUpdate 后收到 Fill，`OrderBookView` 用 `filledQty=max(累计, ΣtradeQty)` 收敛，不要求 wire 顺序。

## 5. 事件模型与投递契约

### 5.1 事件类型

```java
sealed interface RuntimeEvent permits FillEvent, OrderUpdateEvent, ReconcileReport,
        SnapshotEvent, MdEvent, LatestQuote, ControlEvent, TimerEvent, FatalEvent {}

record FillEvent(TradeEnvelope trade, long ingressSeq, long ingressNanos) {}
record OrderUpdateEvent(OrderUpdateEnvelope update, long ingressSeq, long ingressNanos) {}
record ReconcileReport(String reportId, Snapshot<List<VenuePorts.PositionSnapshot>> venue,
                       List<OpenOrderView> openOrders, Instant requestedAt) {}
record SnapshotEvent<T>(VenuePorts.Snapshot<T> snapshot, long requestSeq) {}
record MdEvent(MarketDataEnvelope envelope, long ingressSeq, long ingressNanos) {}
record LatestQuote(MarketDataEnvelope envelope, long ingressSeq, long ingressNanos) {}
record ControlEvent(ControlCommand command, long controlSeq, long deadlineNanos) {}
record TimerEvent(long nowNanos, TimerKind kind) {}
record FatalEvent(FatalCause cause, long atNanos) {}
```

注意：`Fill`/`OrderUpdate`/`Control` **不共用一个 FIFO**。`Control` 有自己的队列，`Fill`/`OrderUpdate` 走 exec 队列，`Snapshot`/`Risk` 走版本化槽，`MdEvent`/`LatestQuote` 走 MD 管道。

### 5.2 通道、容量与失败策略

| 通道 | 结构 | 默认容量 | 满时行为 | 指标 |
|---|---|---|---|---|
| control | MPSC 有界队列 | 1024 | `ControlOverflow` → 进程 fatal；绝不丢 | `control_queue_depth`、`control_overflow_total` |
| exec | MPSC 有界队列 | 262144 | offer 失败 → 立即 `FatalExecutionException`；不自旋、不阻塞、不落 runner 磁盘 | `exec_queue_depth`、`exec_dropped_total`、`exec_fatal_total` |
| snapshot | 每 `(account, kind)` 一个版本化槽 | 1（latest） | 覆盖旧值；`snapshotId` 必须递增 | `snapshot_superseded_total`、`snapshot_age_ms` |
| MD lossless | 每 `(venue, instrument)` 有界 ring | 256 | 该合约 `md_lost_no_image_total++`，进入 WARMUP，**不静默丢** | `md_lost_no_image_total` |
| MD latest | 每 `(venue, instrument)` 一个 slot | 1 | 覆盖；记录被覆盖次数 | `md_superseded_total` |
| exec spool（adapter 侧） | 预分配 append-only 文件 | 按磁盘预算 | 写失败 → adapter fatal；不丢 | `exec_spooled_total`、`exec_spool_bytes` |
| alert | MPSC 有界队列 | 1000 | 丢弃 + 计数 + 降级日志 | `alert_dropped_total` |
| telemetry | MPSC 有界队列 | 8192 | 丢弃 + 计数 | `telemetry_dropped_total` |

**I/O 线程阻塞预算**：单次回调 p99.9 <50µs、max <100µs；禁止 `park`/`sleep`/`fsync`/HTTP/JDBC；自旋等待最多 1,000 次 CPU pause，超过即按失败策略处理。任何“等 1 秒再抛异常”的实现都视为设计违约。

adapter 侧 outbound 的阻塞预算单独定义（§8.3，≤5ms），只作用于 C++ adapter 线程，不适用于 runner 的 Java I/O 线程。

### 5.3 fatal 语义

`FatalExecutionException` 是进程级错误，不是普通业务异常。

```java
// 事件分发：只有非 fatal 的 RuntimeException 允许被记录后继续
void dispatch(ExecutionSink sink, TradeEnvelope trade) {
    try {
        sink.onTrade(trade);
    } catch (FatalExecutionException e) {
        throw e;                     // 绝不被 listener 层吞掉
    } catch (RuntimeException e) {
        metrics.listenerError++;
        log.error("listener error (non-fatal)", e);
    }
}

// I/O 线程顶层：offer 返回 false 才是真丢，计数后 fatal
void onTradeFromAeron(TradeEnvelope trade) {
    if (!execQueue.offer(new FillEvent(trade, nextIngressSeq(), System.nanoTime()))) {
        metrics.execDroppedTotal.increment();
        fatalHandler.onFatal(new FatalExecutionException(EXEC_QUEUE_FULL));
    }
}

void onFatal(FatalExecutionException e) {
    if (!fatal.compareAndSet(false, true)) return;
    closing.set(true);                         // OrderSink 立即停止新单
    metrics.execFatalTotal.increment();
    controlQueue.tryOffer(new FatalEvent(e.cause(), System.nanoTime())); // best effort
    watchdog.haltAfter(Duration.ofSeconds(10)); // loop 卡住也要停
}
```

listener 实现本身也不得捕获并吞掉 `FatalExecutionException`；它只能向上抛给分发器。`publication.close()` 只能由 loop 在 `fatalShutdown()` 中执行；I/O 线程只置 `closing/fatal` 原子位，避免 publication 出现第二个 writer。fatal 路径不允许继续交易，也不允许把“日志记录成功”当作已处理。

`exec_dropped_total` 的语义：**已经确认无法进入 runner 账本的事件数**。正常运行必须恒为 0；一旦大于 0，进程必须 fatal，不允许继续交易。

### 5.4 `submit` / `cancel` 的结构化结果

`VenueExecutionPort.submit` 不再把所有异常压成 `acceptedForPublication=false`。

```java
record OrderSubmission(String requestId, boolean acceptedForPublication,
                       SubmitReason reason, boolean retryable, long retryAfterMs) {}
record CancelSubmission(String requestId, boolean acceptedForPublication,
                        SubmitReason reason, boolean retryable, long retryAfterMs) {}

enum SubmitReason {
    ACCEPTED,               // 已交给 publication
    REJECTED_VALIDATION,    // 参数/身份/合约不合法，不可重试
    REJECTED_RISK,          // 本地风控拒绝，不可原样重试
    REJECTED_LIMIT,         // max open orders / throttle，可在状态变化后重试
    BACKPRESSURE,           // Aeron offer 失败，可重试（带 retryAfterMs）
    PUBLICATION_CLOSED,     // publication 断连/关闭，重连后可重试
    TIMEOUT_UNKNOWN,        // 发布结果未知，禁止盲目重试，必须按 clientOrderId 对账
    FATAL                   // 进程正在停止
}
```

规则：

- `acceptedForPublication=true` 只表示“已发布”，不表示 ACK/成交。
- `TIMEOUT_UNKNOWN` 时 `OrderBookView` 保留 reservation，必须通过 venue `ORDER_SNAPSHOT` 或后续 OrderUpdate 消解。
- 任何 `retryable=true` 的重试必须复用同一个 `intentId`；`retryable=false` 不允许换参数重试。
- 指标：`order_submit_total{reason=...}`、`order_submit_retry_total`、`order_submit_unknown_total`。

### 5.5 幂等键与顺序

| 对象 | 键/规则 | 说明 |
|---|---|---|
| Trade 幂等 | `(venueId, tradingDay, tradeId)` | CTP TradeID 当日唯一；跨日必须区分，禁止只用 tradeId |
| Dedup 持久化 | WAL `FILL_ACCEPTED` + checkpoint watermark；journal 只是加速索引 | 恢复以 checkpoint + WAL 为准；journal 只到 checkpointLsn |
| `filledQty` | `max(orderUpdateCumulative, Σ tradeQty by clientOrderId)` | trade 增量永不直接加到累计值上 |
| Order 状态 | 终态粘滞：`FILLED/CANCELED/REJECTED` 不可回退 | `CANCEL_REQUESTED` 不是终态 |
| OrderUpdate sequence | stream-global，只用于同订单回退过滤 | 不推断 per-order gap |
| MD sequence | 按 ADR-004 §5.1 的 scope | gap 后阻塞到 snapshot/reset |
| Intent 幂等 | `intentId`，策略生成，跨重试稳定 | `recentIntents` 有界 LRU + WAL 恢复 |

`recentIntents` 必须记录结果，而不能只记录 key：

```text
ACCEPTED / TIMEOUT_UNKNOWN / PENDING_RETRY
                           -> 同 intentId 再次提交直接返回 DUPLICATE，不再 publish
REJECTED_LIMIT / BACKPRESSURE / PUBLICATION_CLOSED
                           -> 允许同 intentId 重试（重新做风控与限额检查）
REJECTED_VALIDATION / REJECTED_RISK
                           -> 同 intentId 再次提交返回原拒绝，不 publish
```

`OrderUpdateV2.sequence` 的精确语义（与 ADR-004 §5.2 一致）：

```text
scope = (venueId, sourceSessionId, sourcePublicationEpoch)
含义  = 该 stream 上所有订单更新的全局单调序号
用途  = 丢弃同一 clientOrderId 的回退/重复更新
禁止  = 用 seq+1 推断“这个订单缺了一条更新”
       缺失的中间序号可能属于其他订单
```

per-order 完整性只能来自 `status/filledQty/tradeId` 与 venue 的订单/成交快照对账。

`EpochGuard`/`FencingGuard` 的接线点固定在 exec I/O 的 `accept()`：

```text
OrderUpdate 的 sourceSessionId/epoch 低于当前 -> 只进审计并计数，不覆盖 canonical book
Fill 的 sourceSessionId/epoch 低于当前 -> 仍必须应用（§9.1），标记 orphan/审计
fencingToken 规则按 ADR-004 §5.4：current > 0 时拒绝 incoming 0
deploymentGeneration 只限制策略命令，不限制 Fill/仓位事实
guard 失败计数进入 health；连续失败触发 WARMUP
```

## 6. 唯一账本：PositionKeeper、OrderBookView、WAL

### 6.1 所有权与 key

```text
PositionKey = (venueId, accountId, strategyId, instrumentId)
```

- 硬约束 §8 要求 `strategy_id + account_id + instrument_id` 归属；V3 采纳 **1 strategy = 1 runner = 1 account**，但 key 仍带 `strategyId`，用于审计与未来聚合，避免以后再改主键。
- 多策略共享 loop 不在 V3 范围内；若未来需要，必须每策略一个 `PositionKeeper`，不能共用 instrument map。
- 多账户不净额；`PortfolioSnapshot` 只做只读聚合。

### 6.2 Position 状态

```java
final class PositionState {
    long todayLong, todayShort;
    long yesterdayLong, yesterdayShort;
    double longAvgPrice, shortAvgPrice;
    double settlementPrice;
    double realized, fees;
    long version;                 // per instrument 单调
    boolean avgOrderUncertain;    // 乱序窗口外到达过成交
}
```

`netQty = (todayLong + yesterdayLong) - (todayShort + yesterdayShort)`。

`PositionDelta` 是 per-instrument、增量语义；组合级视图单独用 `PortfolioSnapshot`，不混在 delta 里：

```java
record PositionDelta(String venueId, String accountId, String strategyId,
                     String instrumentId, long netQty,
                     long todayQty, long yesterdayQty, long pendingQty,
                     double avgPrice, double realizedDelta, double feesDelta,
                     long version, long asOfNanos) {}

record PortfolioSnapshot(double realized, double fees, double cash,
                         long version, long asOfNanos) {}
```

`version` 是 per-instrument 单调；策略用 `(instrumentId, version)` 做幂等，不假设全局有序。`cash` 是账户级，由 `PositionKeeper` 的账本在 `applyTrade` 时累加，`PortfolioView` 只读。

### 6.3 成交应用（唯一路径）

```java
boolean applyTrade(TradeEnvelope t) {
    require(t.venueId(), t.accountId(), t.tradingDay());
    if (t.tradeId() == null || t.tradeId().isBlank()) {
        throw new FatalExecutionException("tradeId missing");   // 不可去重 = 不可记账
    }
    DedupKey key = new DedupKey(t.venueId(), t.tradingDay(), t.tradeId());
    if (!dedup.firstSeen(key)) {          // 运行时快速去重；权威恢复以 WAL/checkpoint 为准
        metrics.execDuplicateTotal.increment();
        return false;                     // 只计数，不重复记账
    }

    if (!replayMode) {
        wal.append(FILL_ACCEPTED, key, t); // mmap 追加；fsync 由 ledger 线程做
    }
    OrderState order = orderBook.onTrade(t);   // 未知订单 -> UNKNOWN_ORDER，不丢
    PositionState p = positionKeeper.get(positionKeyOf(t));
    p.apply(t);                            // 只在这里改 today/yesterday/avg/realized/fees
    order.tradeQty += t.qty();             // 仅用于 filledQty 的 max()
    order.filledQty = Math.max(order.updateCumQty, order.tradeQty);
    p.version++;
    if (!replayMode) {
        emit(new PositionDelta(...));      // 同轮产生；批次末 flush，回调可直接读 PositionKeeper
        strategy.onFill(ctx, Fill.from(t));// 每笔首次成交恰好一次（重放不回调）
    }
    return true;
}
```

关键规则：

- **成交只应用一次**：dedup 在 `applyTrade` 入口，WAL 重放也走同一入口。
- **refresh 不覆盖已确认成交**：`PositionEnvelope`/`PositionSnapshot` 只进入 `ReconcileReport`，不直接调用 `replacePosition`；只有 `POSITION_RESET` 控制事件（带 operator/snapshotId）才能重置。
- **未知订单的成交**：`OrderBookView` 创建 `UNKNOWN_ORDER` 临时记录，标记 `needsOrderSnapshot`，保留在审计集合中（不计入 `pendingOpen`）；不允许因为“订单簿没有”而丢成交。
- **策略抛异常不影响账本**：`onFill` 在账本更新之后调用；策略异常只把策略置为 `STRATEGY_FAULT`（reduce-only），不回滚仓位。
- **apply 失败即 fatal**：`applyTrade` 的 WAL 追加、去重、仓位更新任一步失败，都不得“跳过这笔继续”；必须 `fatalShutdown`，否则账本会出现无法解释的缺口。
- **lot 归属**：today/yesterday 的归属以 `OrderState.offset` 为准；未知订单先按成交方向暂定，标记 `LOT_UNKNOWN`，拿到 OrderUpdate/订单快照后校正。校正不得改变 `netQty`，只调整 lot 分解。

### 6.4 `filledQty` 与订单状态

```java
void onOrderUpdate(OrderUpdateEnvelope u) {
    OrderState s = orderBook.getOrCreate(u);
    if (u.sequence() > 0 && u.sequence() <= s.lastSequence) return;  // 同订单回退
    s.updateCumQty = Math.max(s.updateCumQty, u.filledQty());
    s.status = lattice(s.status, u.status());     // 终态粘滞
    s.lastSequence = Math.max(s.lastSequence, u.sequence());
    s.filledQty = Math.max(s.updateCumQty, s.tradeQty);
    s.remainingQty = s.unknownOrder ? UNKNOWN : Math.max(0, s.orderQty - s.filledQty);
    if (s.updateCumQty < s.tradeQty) {
        health.raise(EXEC_DIVERGENCE, s.clientOrderId);   // 以 trade 为准，对账
    }
}
```

禁止：`s.filledQty += trade.qty`。这会把“累计值已包含该笔”的情况算高。

`UNKNOWN_ORDER`（先到 Fill、后到 OrderUpdate）不参与 `pendingOpen` 估算，只计入 `pending_unknown_total`；该 instrument 在拿到 OrderUpdate/订单快照前按 fail-closed 处理，不允许新开仓。

### 6.5 avg/realized 的顺序问题（明确边界）

`avgPrice`/`realized` 依赖成交顺序；`netQty` 不依赖。V3 明确区分：

| 量 | 保证 | 说明 |
|---|---|---|
| `netQty` / today/yesterday 数量 | **精确** | 交换律成立，成交任意顺序结果一致 |
| `fees` | 可加 | 每笔独立累加 |
| `avgPrice` | **不保证顺序无关** | 按到达顺序（WAL 顺序）计算；乱序时标记 `avgOrderUncertain` |
| `realized` | **不保证顺序无关** | 依赖 avg；同上 |

V3 的明确选择（评审 P0-2 的二选一）：

```text
不承诺“任意乱序下 avg/realized 精确”。
per-instrument 全序只在 venue 提供 trade sequence 时使用；
CTP 没有该序列，因此：
  - netQty/today/yesterday 是风控唯一依据
  - avgPrice/realized 按到达顺序计算，作为运营估算
  - 每次可信快照用 longAvgPrice/shortAvgPrice 重算展示值与 PnL
  - 若检测到 eventTime 回退（乱序），置 avgOrderUncertain=true，
    产生 health(AVG_ORDER_UNCERTAIN)，不计入 position drift
```

策略契约：**风控/对冲只能用 `netQty` 与 pending；不得用本地 `avgPrice` 做开仓/平仓决策。** CTP 的 PnL 以快照 settlement/avg 为准，本地 avg 只用于即时展示。

### 6.6 快照水位（watermark）

快照不是“最新状态覆盖”，而是“某个 `asOf` 的基线”。

```text
SnapshotRef = (snapshotId, tradingDay, asOf, source)
```

应用规则：

```java
void applyPositionSnapshot(Snapshot<List<PositionSnapshot>> snap) {
    if (!trusted(snap, session, now, tradingDay)) { state = WARMUP; return; }

    if (ledger.isEmpty() && !hasLocalFills()) {
        // 首次启动：只允许 seed 一次，并写 WAL
        positionKeeper.seed(snap);
        wal.append(SNAPSHOT_BASELINE, snap.snapshotId(), snap.asOf());
        return;
    }

    // 非空账本：只对账，不覆盖
    long expected = positionKeeper.netQtyAt(snap.asOf());   // 用 fill eventTime 计算
    long snapshotNet = snap.value().stream()
        .mapToLong(VenuePorts.PositionSnapshot::netQty).sum();
    long drift = snapshotNet - expected;
    if (Math.abs(drift) > driftTolerance) {
        state = RECONCILING;
        reduceOnly = true;
        health.raise(POSITION_DRIFT, drift);
    }
}
```

无法计算 `netQtyAt(asOf)`（缺 eventTime）时，**不得判定 flat**，只能标记 `DRIFT_UNKNOWN` 并保持 reduce-only。

`POSITION_RESET` 是唯一允许覆盖本地账本的控制事件：

```text
触发：控制面/operator 明确 ack + 可信快照 + 本地已 reduce-only
动作：WAL 写 POSITION_RESET(before, after, snapshotId, operator)
      PositionKeeper 重置
      指标 position_reset_total++
```

### 6.7 WAL、checkpoint 与恢复点

```text
目录：ledger/<venueId>/<accountId>/<strategyId>/
  wal-000001.log        追加记录，预分配 + mmap
  checkpoint-<lsn>.json 最后应用位点 + 订单簿快照 + dedup watermark
  dedup-<tradingDay>.log (venueId, tradeId) 追加
```

记录类型：

```text
INTENT(intentId, clientOrderId, instrument, side, offset, price, qty, tif, riskVersion)
PUBLISH_RESULT(intentId, accepted, reason, retryable)
ORDER_STATE(clientOrderId, sequence, status, updateCumQty, tradeQty)
FILL_ACCEPTED(venueId, tradingDay, tradeId, clientOrderId, instrument, side, price, qty, fee, eventTime)
SNAPSHOT_BASELINE(snapshotId, asOf, tradingDay, source, positions[])
POSITION_RESET(operator, snapshotId, before, after)
CHECKPOINT(lsn, lastAppliedByStream, dedupWatermark)
```

恢复点：

```text
lastApplied = (venueId, accountId, streamKind, sourceSessionId, sourcePublicationEpoch,
               seq, tradingDay, tradeId?)
```

恢复流程：

```java
recover() {
    Checkpoint cp = latestValidCheckpoint();
    positionKeeper.load(cp);
    orderBook.load(cp);
    dedup.load(tradingDay, previousTradingDay);

    for (Record r : wal.after(cp.lsn())) {
        applyIdempotent(r);          // FILL_ACCEPTED 重放也走 dedup
    }
    long checkpointLsn = checkpoint(lastApplied);
    wal.truncateBefore(checkpointLsn);   // 只删已经进入 checkpoint 的段
    state = (cp == null && wal.isEmpty()) ? BOOTSTRAP : WARMUP;
}
```

fsync 策略：

- loop 只做 mmap 追加，不调用 `force()`；`qf-ledger` 每 1ms 或 64 条记录 group commit。
- `INTENT` 在 publish 前追加（page cache），不等待 fsync；崩溃后靠 venue `ORDER_SNAPSHOT` 按 `clientOrderId` 恢复“是否已发出”。
- `FILL_ACCEPTED` 必须先追加再改内存；恢复时从 checkpoint 状态重放 `cp.lsn` 之后的 WAL，**不要在当前内存状态上重放**。这样无论崩在 append/apply/checkpoint 哪一步，成交都只进入恢复后的账本一次。
- dedup journal 只是启动加速索引，不是“跳过 WAL 重放”的依据：只加载到 checkpointLsn，之后的 key 由 WAL 重建。dedup journal 写失败同样 fatal。
- BOOTSTRAP 重放设置 `replayMode=true`：只更新账本，不调用策略回调；策略在 `onStart(snapshot)` 时一次性拿到重放后的状态。
- 任意 `append` 失败（磁盘满、映射失效）→ `FatalExecutionException`，不允许只记日志继续。
- `SHUTDOWN` 必须等 `durableLsn == appendLsn` 才退出。

### 6.8 pending 与敞口

`OrderBookView` 的定义：

```java
record OrderState(
    long clientOrderId, String venueOrderId, String instrumentId,
    Side side, Offset offset, long orderQty,
    long updateCumQty, long tradeQty, long filledQty, long remainingQty,
    Status status, long lastSequence, long version, boolean unknownOrder) {}
```

`remainingQty = max(0, orderQty - filledQty)`；`UNKNOWN_ORDER` 的 `remainingQty = UNKNOWN`，不参与估算。`CANCEL_REQUESTED` 保留在 working，直到 `CANCELED`/`FILLED`/`REJECTED`。

`closableLong = todayLong + yesterdayLong`（按 offset 再细分 today/yesterday）；`closableShort` 同理。

敞口计算：

```text
pendingOpen  = Σ (+remaining for BUY OPEN,  -remaining for SELL OPEN)
pendingClose = Σ (-min(remaining, closableLong)  for SELL CLOSE/CLOSE_TODAY,
                  +min(remaining, closableShort) for BUY  CLOSE/CLOSE_YESTERDAY)
totalExposure(i) = netQty(i) + pendingOpen(i) + pendingClose(i)
```

规则：

- `CLOSE_TODAY` 只能减 `todayLong/todayShort`；`CLOSE_YESTERDAY` 只能减 yesterday；不可跨 lot 借用。
- `CANCEL_REQUESTED` 必须计入 pending；撤单确认前不得假定敞口下降。
- terminal 订单保留在 `terminalHistory`（有界，至少保留到 session 结束），供审计与重复回报比对。
- 终态订单被 venue 再次回报时，只更新审计，不回到 working。
- pre-trade risk 必须读 `totalExposure`，不能只看 `netQty`。
- 启动恢复 working：优先 venue `ORDER_SNAPSHOT`；控制面 `openOrders` 只作补充；两者都不可用 → WARMUP，不得假定“没有挂单”。`seedOpenOrders` 写 WAL，重复 seed 必须幂等。

### 6.9 对账

```text
周期：2s（可配），由 qf-venue-account 拉取
输入：PositionSnapshot[] + OpenOrderView[]
输出：ReconcileReport -> loop
```

loop 处置：

| 差异 | 动作 |
|---|---|
| 本地有、venue 无的 working | 保留，标记 `MISSING_AT_VENUE`，发 cancel，等 terminal；不直接删 |
| venue 有、本地无的 order | 创建 `ORPHAN_ORDER`，进入 pending，发 cancel，告警 |
| 数量 drift ≤ tolerance | 记录，不改变状态 |
| 数量 drift > tolerance，连续 3 次 | `RECONCILING` + reduce-only + 告警；等待 `POSITION_RESET` 或人工 |
| 快照 stale/缺字段 | 不判定 drift，保持 WARMUP |

**对账/控制面线程不得直接 `removeIf` 本地 working。** 它们只能产出 `ReconcileReport`，删除决定只在 loop 做出。

## 7. 快照、READY/WARMUP 与 drain flat

### 7.1 快照字段

`Snapshot<T>` 必须有：

```text
value / asOf / stale / staleAfterMs / tradingDay / snapshotId / source
```

`PositionSnapshot` 必须有：

```text
venueId / exchange / accountId / instrumentId
longQty / shortQty
todayLong / todayShort / yesterdayLong / yesterdayShort
avgPrice / longAvgPrice / shortAvgPrice / settlementPrice
environment / snapshotId / source / asOf
```

`VenueSession` 必须有：

```text
venueId / accountId / orsId
sourceSessionId / publicationEpoch / fencingToken
tradingDay / loginState / settlementState
leaseExpiryMillis / adapterSessionId / state / reason / asOf
lastSeqByStream[]
```

`AccountSnapshot` 必须有 `venueId/accountId/balance/available/tradingDay/snapshotId/source/asOf`；缺字段按 unknown 处理，不得填 0 冒充。

**禁止 `Instant.now()` 伪造 `asOf`。** `ControlPlaneVenueAccountPort` 必须透传控制面/venue 给出的 `asOf` 与 `staleAfterMs`；任何未知/缺字段返回 `stale=true`。失败时返回空 value + stale，不得返回“成功但 0 仓”。

### 7.2 `trusted()` 谓词

```java
boolean trusted(Snapshot<?> s, VenueSession sess, Instant now, String currentTradingDay) {
    if (s == null || s.stale()) return false;
    if (s.staleAfterMs() <= 0) return false;
    if (blank(s.snapshotId()) || blank(s.source())) return false;
    if (!currentTradingDay.equals(s.tradingDay())) return false;
    if (s.asOf().isAfter(now.plus(skewTolerance))) return false;              // 未来时间戳
    if (Duration.between(s.asOf(), now).toMillis() > s.staleAfterMs()) return false;
    if (sess == null || !"READY".equals(sess.state())) return false;
    if ("DOWN".equals(sess.loginState())) return false;
    if ("PENDING".equals(sess.settlementState()) || "FAILED".equals(sess.settlementState())) return false;
    // 0 表示该 venue 不使用 lease；>0 必须是未来时间
    if (sess.leaseExpiryMillis() > 0 && sess.leaseExpiryMillis() <= now.toEpochMilli()) return false;
    return true;
}
```

`skewTolerance` 默认 2s，可配；超过即视为不可信，不尝试“猜”。

### 7.3 状态机

```text
BOOTSTRAP
  └─ WAL 重放完成 + 有可信快照 + 本地账本为空/已 seed
       └─> WARMUP
WARMUP
  └─ 可信快照 + session READY + 无 gap + drift 可解释
       └─> READY
READY
  ├─ MD gap / image 丢失 / session LOST / 快照过期
  │     └─> WARMUP（拒 OPEN，允许 CANCEL/CLOSE）
  ├─ drift 超限
  │     └─> RECONCILING（只 reduce/cancel）
  └─ Control(DRAIN)
        └─> DRAINING
RECONCILING
  └─ 可信快照解释 drift 或 POSITION_RESET
        └─> READY
DRAINING
  ├─ flat 谓词成立
  │     └─> CLOSED
  └─ timeout / 快照不可信
        └─> REDUCE_ONLY（进程保持存活，告警 + handoff）
```

各状态的交易权限：

| 状态 | OPEN | CLOSE/CANCEL | 说明 |
|---|---|---|---|
| BOOTSTRAP | 否 | 否 | 只读恢复 |
| WARMUP | 否 | 是 | 允许撤单/减仓，不允许增加敞口 |
| READY | 是（需 risk fresh） | 是 | 正常 |
| RECONCILING | 否 | 是 | 只 reduce/cancel |
| DRAINING | 否 | 是 | 只平仓/撤单 |
| REDUCE_ONLY | 否 | 是 | drain 超时后的驻留状态 |

### 7.4 drain flat 的可信条件

```java
boolean flat() {
    return orderBook.working().isEmpty()                    // 无 working
        && orderBook.unknown().isEmpty()                    // 无 UNKNOWN_ORDER
        && positionKeeper.allZero()                         // 本地所有 lot 为 0
        && trusted(finalSnapshot, session, now, tradingDay) // 快照新鲜且字段完整
        && finalSnapshotRequestSeq > drainStartSnapshotRequestSeq // drain 之后重新请求的快照
        && !finalSnapshot.asOf().isBefore(drainStartAt)
        && finalSnapshot.value().allMatch(p -> p.netQty() == 0)
        && !reduceOnlyPending;                              // 没有在途减仓
}
```

只信本地账本不够；只信控制面旧快照也不够。二者必须同时满足，且快照必须是本次 drain 开始后重新获取的，不能用 drain 前缓存的 `snapshotId`。

## 8. 执行链路

### 8.1 单一路径

```text
Strategy.onFill/onTimer/onMarketData
  -> OrderIntent(intentId, ...)
  -> OrderSink.submit(intent)            // loop
  -> VenueExecutionPort.submit(request)  // 唯一出口
  -> Aeron publication                   // loop 单写者
```

runner 不得再直接调用 `AeronOrderGateway.submit/cancel`；`ModeAwareOrderSink` 改为 `PortOrderSink`。`AeronOrderGateway` 改名为 `AeronExecutionIo`，只保留 decode/filter/dedup/seq/epoch + publication 编码。

### 8.2 下单前置检查（全部在 loop，无 IO）

```java
SubmitOutcome submit(OrderIntent intent) {
    if (closing || fatal.get()) return reject(FATAL);
    if (intent.increasesRisk() && state != READY) return reject(RISK);
    IntentOutcome prev = recentIntents.get(intent.intentId());
    if (prev == ACCEPTED || prev == TIMEOUT_UNKNOWN || prev == PENDING_RETRY) {
        return duplicate(intent.intentId());   // 重试走内部 retry，不重复 reserve
    }
    if (!risk.allows(intent)) return reject(RISK);
    if (orderBook.openCount() >= maxOpenOrders) return reject(LIMIT);

    orderBook.reserve(intent);              // PENDING_PUBLISH，计入 pending
    wal.append(INTENT, intent);
    OrderSubmission r = port.submit(intent.toRequest());
    orderBook.onPublishResult(intent, r);   // ACCEPTED/TIMEOUT_UNKNOWN/失败释放
    recentIntents.put(intent.intentId(), outcomeOf(r));  // 结果也进 WAL
    return r.acceptedForPublication() ? accepted(r) : rejected(r.reason(), r.retryable());
}
```

`REJECTED_LIMIT`/`BACKPRESSURE`/`PUBLICATION_CLOSED` 允许同 `intentId` 重试；`REJECTED_VALIDATION`/`REJECTED_RISK` 是终局，同 id 重试返回原拒绝。

`PUBLICATION_CLOSED`/`BACKPRESSURE` 不能只返回一个 boolean 让调用方自己猜：

```text
intent 已在 WAL（INTENT 记录）中 -> 标记 PENDING_RETRY，保留 pending reservation
按 retryAfterMs 退避重试，直到 submitDeadline（默认 3s）
submitDeadline 内恢复 -> 正常提交；期间成交/撤单照常应用
超过 deadline -> 风险增加 intent 进入 REDUCE_ONLY + 告警；撤单/平仓继续重试
任何情况下不得把“未发出”当成“已发出”，也不得静默丢弃 intent
```

这条规则同时适用于 runner 的 publication 和 adapter 的 outbound：可用则发，不可用则 durable spool/fail-stop，绝不静默丢。

### 8.3 adapter no-drop 契约（CTP 必改）

| 条件 | 必须行为 | 禁止 |
|---|---|---|
| outbound queue 满 | 有限阻塞（≤ `maxBlockMs`，默认 5ms）→ durable spool 追加 → 记录 `exec_spooled_total` | `outboundDropped_++` 后 `return` |
| publication closed | 重试到 deadline → spool | 直接丢 |
| spool 写失败/磁盘满 | adapter fatal（停止接单，告警） | 静默丢 |
| `tradeId` 为空 | 拒绝该 trade 并 fatal/告警 | 用 `"CTP-"+clientOrderId` 兜底 |
| 恢复 spool | 按原顺序重放；不能保序时发 `ExecGap` 并强制对账 | 跳过 |

`kMaxOutbound` 的语义改为“背压阈值”，不是“丢弃阈值”。该改动属于 CTP adapter 的独立任务，需要 Linux 构建与维护窗口；在完成前，M5 门禁不通过，V3 不接 live。

### 8.4 throttle / commonSize / intentId

- `throttle` 只在 `acceptedForPublication=true` 后计时；失败不占用冷却窗口。
- key 至少包含 `(intentId, instrumentId, side)`；不能用 `instrument+side` 单独做 key。
- `commonSize` 在策略生成 `OrderIntent` 之前应用，risk 看到的就是最终 qty；如果无法保证，删除该功能。
- `intentId` 由策略生成并跨重试稳定；gateway 不再生成 `UUID.randomUUID()`/`nextClientOrderId()` 作为业务幂等键。
- gateway 的“同 instrument/side/offset/price 直接返回已有 id”前置去重要删除；只保留“同 `intentId` 重试”的去重。

## 9. 热加载、epoch/generation 与生命周期

### 9.1 事件分类（先分类，再决定丢不丢）

| 事件 | generation/epoch 旧 | 处置 |
|---|---|---|
| Fill / Trade | 旧 generation、旧 epoch | **必须应用**到 `PositionKeeper`；计入 `orphan_fill_total`；进入审计；触发 `onOrphanFill`（默认告警） |
| OrderUpdate | 旧 generation | 若订单在 `OrderBookView` 中存在，更新状态（终态粘滞）；新策略通过 `onStart(snapshot)` 看到它，但旧订单不产生新策略命令 |
| OrderUpdate | 旧 epoch/fencing | 只进审计，不进 canonical book；防止旧 session 覆盖新 session |
| 策略命令（submit/cancel） | 旧 generation | 拒绝，返回 `STALE_GENERATION` |
| control/MD | 旧 epoch | 丢弃并计数；MD 进入 gap 逻辑 |

核心原则：**epoch/generation 限制“命令和回调”，不限制“仓位事实”。** 任何声称“旧 generation 的成交可以丢”的表述都从本版删除。

### 9.2 热加载状态机

```text
IDLE
 └─ Control(RELOAD_PREPARE{nextConfig, nextGeneration})
      └─> PREPARING（qf-control-plane 构建新策略，不碰运行态）
            ├─ 构建失败 -> RELOAD_ABORT，保留旧实例
            └─ 构建成功 -> Control(RELOAD_SWAP)
                  └─> DRAINING_OLD（loop）
                        ├─ commandGeneration = next
                        ├─ 撤旧 generation 的 working orders，或显式 transfer 给新策略
                        ├─ 等 terminal（reloadCancelTimeoutMs，默认 3s）
                        ├─ 期间到达的 Fill 正常应用
                        ├─ 全部 terminal -> old.onStop -> new.onStart(snapshot) -> 替换
                        └─ 超时 -> 恢复 commandGeneration=old，保持旧策略，进 REDUCE_ONLY + 告警
```

规则：

- 旧 generation 的 working orders 必须先撤单/转移并等 terminal，不能只 `onStop`。
- “转移”指新策略显式接管这些 `clientOrderId`（仍在 `OrderBookView`，仍计入 pending），并在 `onStart(snapshot)` 中看到它们；不转移就必须撤掉。
- 撤单超时不允许“直接换”；因为新策略会继承未知敞口。超时回退时，已经发出的撤单不回滚，旧策略以 `OrderBookView` 为准。
- `onStart(snapshot)` 只能读快照，不能重放历史成交；历史已在 `PositionKeeper`。
- 构建新策略（类加载、配置解析、indicator 初始化）在 control 线程完成；loop 只做 swap。

### 9.3 `onStart(snapshot)` 的内容

```java
record StrategyStartSnapshot(
    String venueId, String accountId, String strategyId, String tradingDay,
    long generation,
    List<PositionView> positions,          // 含 today/yesterday/avg/settlement
    List<OrderView> workingOrders,         // 含 CANCEL_REQUESTED、UNKNOWN_ORDER
    List<OrderView> recentTerminalOrders,  // 有界窗口，供策略恢复状态
    ExposureView exposure,                 // net + pending + total
    Map<String, QuoteView> latestQuotes,   // 含 seq/ingressNanos/age
    RiskSnapshot risk,                     // 含 asOf/stale/gate 的不可变副本
    StrategyState strategyState,           // armed/cooldown/logicalIntentSeq，可空
    long lastAppliedEventVersion,
    String snapshotId, Instant asOf
) {}
```

缺失字段的策略必须按“未知”处理并进入 WARMUP，不得假定 flat。

### 9.4 closeout / drain / shutdown

- **closeout**：session timer 在 loop 产生 `Control(CLOSEOUT)`；loop 用 `OrderBookView` + `LatestQuote`（必须检查 age）+ `totalExposure` 发 CLOSE；不再有独立线程读 `Portfolio` 决策。
- **drain**：`Control(DRAIN)` → 禁 OPEN → 撤全部 working → 等 terminal → 按 `totalExposure` 平仓 → 每轮检查 `flat()`。
- **drain 超时**：进程**保持存活**在 `REDUCE_ONLY`，发 `DRAIN_INCOMPLETE` 告警并写 handoff 记录；只有 flat 或 operator 明确 ack 才退出。禁止“log.error 后退出”。
- **shutdown hook**：只 `closing.set(true)` + `controlQueue.tryOffer(SHUTDOWN)` + join loop（30s）；不调用 `submit/cancel/drain`，不碰 publication/buffer。
- **关闭顺序**：停新单 → 停 MD 回调 → 撤单并等 terminal → 平仓并等 terminal → 最终可信快照 → WAL checkpoint + fsync → 关 publication → 关 exec subscription → 关 MD/account → 退出。
- **fail-stop 后**：保留 exec subscription 到 terminal 或 handoff 完成；控制面 flatten 能力是外部依赖（见 §16）。

### 9.5 重连

```text
publication/gateway 断连
  -> exec I/O 线程检测 isConnected=false
  -> 发 Control(RECONNECTED{outageMs, lastSeqByStream})
  -> loop: 禁 OPEN -> 对每个本地 working 发 cancel -> 等 terminal
  -> 从 venue ORDER_SNAPSHOT 对账（若可用）
  -> 恢复 READY
```

旧 epoch 迟到的 OrderUpdate 只更新审计；旧 epoch 的 Fill 仍必须应用到 `PositionKeeper`（§9.1）。新 epoch 回报进入 canonical book。重连不应重置 `clientOrderId` 持久 block；若 block 不可用，必须 fail-closed，不得随机生成。

## 10. 行情语义：lossless 与 latest

### 10.1 两条流

| 流 | 语义 | 消费者 | 合并 | 丢失后果 |
|---|---|---|---|---|
| `MdEvent` | 每个 envelope 一条，按 scope seq 有序 | indicator、bar、声明 lossless 的策略 | 不合并 | 该 instrument WARMUP，指标 reset |
| `LatestQuote` | 每 `(venue, instrument)` 最新值 | quote-only 策略、closeout 定价、展示 | 覆盖 | 只影响最新价，`md_superseded_total++` |

规则：

- `MdEvent` 在 I/O 线程进入 per-instrument 有界 ring；ring 满 → `md_lost_no_image_total++`，该 instrument 进入 WARMUP，**不得只更新 latest 继续跑**。
- `LatestQuote` 是 `MdEvent` 的派生视图，不是替代品；coalesce 只发生在 `MdEvent` 已入 ring 之后。
- `LatestQuote` 槽用“单写者 + 不可变快照 + seq/version”发布；loop 读取的是完整记录，不能读到半更新字段。
- 指标/bar 只能消费 `MdEvent`；不允许从 `LatestQuote` 反推 bar（会丢 high/low/volume）。
- 策略通过 `Strategy.marketDataMode()` 声明 `LOSSLESS` 或 `QUOTE_ONLY`；默认 `LOSSLESS`。
- `QUOTE_ONLY` 策略在 `onMarketData` 中看到的是 latest，但必须检查 `age <= maxQuoteAgeMs`；过期不决策。

### 10.2 bar 聚合

- bar 聚合在 loop 内从 `MdEvent` 完成；使用事件 `eventTime`，不使用 `System.currentTimeMillis()`。
- 每个 instrument 维护 `currentBar`；bar 边界由 session calendar 决定。
- 收到 gap/reset 时：丢弃未完成 bar，标记 `bar_incomplete`，从 reset 后的第一个事件重新开始；不得拼接 gap 前后数据。
- volume 只能累加；重复事件（seq 回退）不重复累加。

### 10.3 gap 恢复

MD seq scope（与 ADR-004 §5.1 一致）：

```text
(venueId, sourceSessionId, sourcePublicationEpoch, exchange, instrumentId)
```

```java
enum MdState { OK, GAP, WAIT_RESET }

void onFragment(MarketDataEnvelope e) {
    MdState s = state(e.scope());
    if (e.seq() == lastSeq(e) + 1) { deliver(e); lastSeq(e) = e.seq(); return; }
    if (e.seq() <= lastSeq(e)) { metrics.mdDuplicate++; return; }
    state(e.scope()) = GAP;
    metrics.mdGap++;
    health.raise(MD_GAP, e.scope(), expected = lastSeq(e) + 1, actual = e.seq());
    // 从这里开始抑制该 scope，不再调用策略
}

void onReset(MdReset reset) {
    if (!reset.matchesScope(state)) return;
    if (reset.seq() < lastSeq(state)) return;      // 旧 reset
    lastSeq(state) = reset.seq();
    state = OK;
    metrics.mdRecovered++;
}
```

`MdReset` 来源：venue snapshot、replay reset、consumer 重启后的基线。**没有 reset 就一直 WARMUP**，不允许“跳过 gap 继续”。

consumer 重启的首个 seq：

- 有持久化 `lastSeqByStream/scope`：`seq == last+1` 继续；`seq <= last` 丢弃；`seq > last+1` 判 gap。
- 无持久化基线：必须等 `VenueSession.state==READY` + snapshot/reset，建立基线后才交付；不能把“第一个 seq”无条件当正常。

### 10.4 replay 等价性

- 等价口径：**同一输入日志 + 同一 `CoalescePolicy` + 固定 clock/随机种子 + 稳定容器顺序**。
- 可断言：`netQty` 完全一致；决策序列一致；`avg/realized` 在给定容差内。
- 不可断言：raw replay 与 coalesced replay 逐字节一致；`LatestQuote` 回放与原始 tick 等价。
- 事件日志必须记录 `coalescePolicy` 和 `droppedCount`；replay 报告要能解释“少了多少 tick、为什么”。
- 禁止再用“逐字节一致”作为验收。

## 11. 决策链路：无 HTTP / JDBC / 文件 IO

### 11.1 loop 调用点清单（逐个处置）

| # | 当前 loop 内调用点 | 现在做什么 | Rev2 处置 |
|---|---|---|---|
| 1 | `RuntimeRunnerMain` → `DeploymentConfigLoader.load` | 每 5s MyBatis/JDBC | 移到 `qf-control-plane`；loop 只收 `Control(RELOAD_PREPARE)` |
| 2 | `RuntimeRunnerMain` → `controlPlane.reportHotState` | 每 5s 同步 HTTP | 移到 `qf-control-plane` |
| 3 | `RuntimeRunnerMain.refreshPositions` | 5s 拉 gateway positions（内部 HTTP） | `qf-venue-account` 拉快照 → SnapshotSlot；loop 只对账 |
| 4 | `RuntimeRunnerMain.refreshRisk` | 5s HTTP `riskSnapshot` | `qf-control-plane` 缓存 → RiskCacheSlot |
| 5 | `AeronOrderGateway.submit` → `ensureRisk` → `indicatorGate` | 每笔 OPEN 同步 HTTP | `RiskView.indicatorGate` 缓存 + TTL；无 HTTP |
| 6 | `AeronMarketData.ticks()` | 2s 无 tick 时 HTTP fallback | 删除；只认 Aeron（已删则保持） |
| 7 | `CloseoutGuard.drain/updatePositions` | 独立线程决策，经 gateway 发单 | loop session timer + OrderSink |
| 8 | 主循环 `Files.exists(killFile)` | 每轮文件 IO | `qf-control-plane` 监听 → `Control(KILL)` |
| 9 | 热加载 `StrategyFactory.create` | 类加载/配置解析在 loop | `qf-control-plane` 构建 |
| 10 | `RuntimeEngine.replaceStrategies` | stop/start 在 loop | 仅 swap 在 loop；prepare 在 control |
| 11 | `pnlPublisher.publish` | Aeron offer（非阻塞但耦合） | telemetry 线程；loop 导出不可变快照 |
| 12 | `metrics.log` / `runnerMetrics` | 日志/HTTP | telemetry 线程 |
| 13 | `catch` 分支 `Thread.sleep(pollMillis)` | 阻塞 loop | 删除；改为 fatal/backoff 策略 |
| 14 | `AeronOrderGateway.monitorOrderPublication` → `cancel()` | poll 线程直接 publish cancel | 发 `Control(RECONNECTED)`，loop 执行 |
| 15 | `AeronOrderGateway.reconcileOpenOrders` | risk 线程 `removeIf` | control 产出 `ReconcileReport`，loop 决策 |
| 16 | shutdown hook `drain(...)` | hook 线程 submit/cancel | loop drain 状态机 |
| 17 | `FuturesPairStrategy` 分支 | 绕过 `RuntimeEngine` | `runtime=v3\|legacy` 显式标记；M4 迁移 |
| 18 | `RuntimeAeronService` / `RuntimeOrderClient` 第二条 poll 路径 | runtime 内 poll | 删除或移入 `...io`，M2 静态检查 |

### 11.2 RiskView 缓存与降级

```java
final class RiskView {
    String riskSnapshotId;
    Instant asOf;
    long staleAfterMs;
    Map<String, AccountLimits> accountLimits;
    Map<String, StrategyLimits> strategyLimits;
    Map<String, Boolean> indicatorGate;   // strategyId -> enabled
    Instant gateAsOf;
    boolean gateLoaded;
    long leaseExpiryMillis;

    boolean gateFresh(long now) {
        return gateLoaded && now - gateAsOf.toEpochMilli() <= gateTtlMs;
    }

    boolean allowsOpen(OrderIntent i, long now) {
        if (now - asOf.toEpochMilli() > staleAfterMs) return false;      // risk stale
        if (leaseExpiryMillis <= now) return false;                     // lease 过期
        if (!gateFresh(now)) {
            // 控制面不可用不改变已加载 deployment 的 gate；
            // 只有“从未加载”或超过 gateGraceMs 才拒 OPEN
            return gateLoaded && now - gateAsOf.toEpochMilli() <= gateGraceMs;
        }
        return indicatorGate.getOrDefault(i.strategyId(), false)
            && limitsAllow(i);
    }
}
```

- `indicatorGate` 不再每单 HTTP；控制面线程每 2s 拉取，loop 只读缓存。
- 控制面宕机时：risk/lease 仍新鲜 → 允许 OPEN；gate 在 grace 内沿用最后值；超过 grace → 拒 OPEN，但 CLOSE/CANCEL 始终允许。
- `riskSnapshot`、`positions`、`session` 的失败都不得变成“空 = 0 = flat”。

### 11.3 静态检查

- ArchUnit/字节码扫描：`com.quantlink.fin.runtime.loop` 与 `com.quantlink.fin.runtime.strategy` 禁止依赖 `java.net.http`、`java.sql`、`org.springframework.jdbc`、`java.nio.file`、`okhttp3`、`retrofit2`。
- 允许的 IO 包：`com.quantlink.fin.aeron.io`、`com.quantlink.fin.runner.io`、`com.quantlink.fin.control`、`com.quantlink.fin.telemetry`。
- 线程断言：`PositionKeeper`/`OrderBookView`/`RiskView` 的每个 public 方法入口 `assertLoopThread()`。
- `grep` 检查：strategy loop 包内无 `subscription.poll`、无 `Thread.sleep`、无 `LockSupport.park`（idle backoff 除外，且 ≤1ms）。
- 运行时检查：I/O 线程若调用 `submit/cancel/publication.offer`，直接抛 `IllegalThreadStateException` 并 fatal。

## 12. Strategy SPI 扩展

```java
interface Strategy {
    String id();

    // 新增重载；默认实现委托旧 onStart(ctx)，旧策略不用改
    default void onStart(StrategyContext ctx, StrategyStartSnapshot snapshot) {
        onStart(ctx);
    }
    default void onStart(StrategyContext ctx) {}
    default void onStop(StrategyContext ctx) {}

    default void onMarketData(StrategyContext ctx, MarketDataMessage message) {}
    default void onTimer(StrategyContext ctx, long nowNanos, TimerKind kind) {}
    default void onFill(StrategyContext ctx, Fill fill) {}
    default void onOrderUpdate(StrategyContext ctx, OrderView order) {}
    default void onPosition(StrategyContext ctx, PositionDelta delta) {}
    default void onPortfolioDelta(StrategyContext ctx, PortfolioSnapshot snapshot) {}
    default void onOrphanFill(StrategyContext ctx, Fill fill) {}

    default MarketDataMode marketDataMode() { return MarketDataMode.LOSSLESS; }
}

interface StrategyContext {
    PortfolioView portfolio();          // 只读
    OrderBookReadView orders();         // 只读；写接口不暴露给策略
    RiskView risk();                    // 只读
    ExposureView exposure(DeltaSet set);
    void sendOrder(OrderIntent intent);
    void cancel(CancelIntent intent);
}
```

线程契约：

- 所有回调都在 `qf-strategy-loop`；实现不得阻塞、不得起线程、不得做 IO。
- `sendOrder` 只记录 intent；真正 publish 在回调返回后的批次末尾，保证同一轮回调看到的 pending 一致。
- `onTimer` 由 loop 的 100ms tick 驱动，支持 `FAST(100ms)`、`SLOW(1s)`、`SESSION`；错过的 timer 允许合并，但 `SESSION`/`CLOSEOUT` 至少触发一次。
- 现有 `StrategyContext` 是具体类；M2 迁移为只读接口（或保留类但移除可变 `Portfolio` 访问）。旧策略不实现新方法仍可运行。
- `onMarketData` 保持兼容，但 V3 根据 `marketDataMode()` 投递 `MdEvent` 或 `LatestQuote`。
- `futures_pair` 在 M3 前用 `runtime=legacy` 显式标记，不参与 V3 验收；M4 迁移为 `Strategy` 并删除旁路。

### 12.1 SimpleHedging 目标语义

```text
E = Σ_{i≠h} netQty_i * delta_i * mult_i
P = Σ signedRemaining_i * delta_i * mult_i
R = E + P + netQty_h * delta_h * mult_h

side = -sign(R * delta_h)          // R>0 且 delta_h>0 -> SELL；delta_h<0 -> BUY
q    = lotRoundDown(min(maxOrderQty, |R| / |delta_h * mult_h|), lot)
q == 0 -> HEDGE_TOO_SMALL，不下单
```

- 触发：`onFill`、`onOrderUpdate`（终态）、`onPosition`、200ms timer；不能只依赖对冲合约行情。
- `armed`：启动时若 `|R| > θ_open` 且 READY，允许首笔；之后只有 `|R| < θ_close` 才重置；cooldown 500ms/`(instrument, side)`。
- offset：减少现有 hedge 仓位时必须用 `CLOSE_TODAY`/`CLOSE_YESTERDAY`，按 today/yesterday 可用量；不能默认 `OPEN`。
- 幂等：`intentId = hash(strategyId, generation, logicalIntentSeq)`，`logicalIntentSeq` 由策略单调分配并持久化；同一 `intentId` 重试不重复下单，新逻辑意图必须换新 id。
- `onStart` 从 `StrategyStartSnapshot` 恢复 `armed/cooldown`，不重放历史成交；`onStop` 撤掉本策略未成交的 hedge 单。
- 负 delta 对冲合约必须走上面的 `R * delta_h` 符号判断；`lot`/`multiplier` 未知时禁止开仓。

## 13. 观测与验收

### 13.1 指标定义（必须可解释）

| 指标 | 定义 | 正常值 |
|---|---|---|
| `exec_ingress_total` | exec I/O 解码并尝试入队的事件数 | 单调增 |
| `exec_accepted_total` | 首次进入账本的 Fill/OrderUpdate 数 | `accepted + duplicate + gap + dropped = ingress` |
| `exec_duplicate_total` | 幂等键重复的事件数 | ≥0，可解释 |
| `exec_gap_total` | 可检测的 exec 序列/缺口 | 0（或对账后解释） |
| `exec_dropped_total` | 无法进入账本、必须 fatal 的事件数 | **必须 0** |
| `exec_fatal_total` | 触发 fatal 的次数 | 0 |
| `exec_spooled_total` | adapter 落 spool 的事件数 | 0（正常） |
| `md_ingress_total` | MD envelope 数 | 单调增 |
| `md_delivered_lossless_total` | 进入 lossless ring 并交付的数 | ≤ ingress |
| `md_superseded_total` | latest 槽被覆盖的次数 | 可高，不是丢行情 |
| `md_lost_no_image_total` | ring 溢出或 gap 后、reset 前无法交付的 scope 事件数（按 scope 计） | **必须 0** |
| `md_gap_total` | MD seq gap 次数 | 0（演练注入除外） |
| `gap_recovery_ms` | gap 发生到 reset 生效的时长 | p99 < 5s |
| `orphan_fill_total` | 旧 generation 或不属于当前策略 working set 的成交数 | 0（正常），>0 必须审计 |
| `duplicate_intent_total` | 同 `intentId` 重复提交数 | 0（正常） |
| `order_submit_total{reason}` | 各 reason 的下单结果 | 可解释 |
| `order_publish_fail_total` | publication 失败/断连 | 0 |
| `position_drift_abs` | 每次对账的绝对 drift | ≤ tolerance |
| `position_reset_total` | 人工/自动 reset 次数 | 0 |
| `decision_rejected_total{reason}` | 风控/状态拒绝 | 可解释 |
| `control_queue_depth` | control 队列深度 | < 50% 容量 |
| `snapshot_age_ms` | 快照年龄 | < staleAfterMs |
| `warmup_seconds` | 每次 WARMUP 时长 | 可解释 |

`md_dropped_total` 这个旧名字删除，拆成 `md_superseded_total` 与 `md_lost_no_image_total`，避免“覆盖”和“丢失”混在一个告警里。

### 13.2 延迟测量点

| 段 | 起点 | 终点 | 报告 |
|---|---|---|---|
| ingress | Aeron fragment 到达 I/O 回调 | `execQueue.offer` 返回 | p50/p99/p99.9/max |
| queue wait | offer 返回 | loop poll 到该事件 | p50/p99/p99.9 |
| apply | loop 取到 Fill | `PositionKeeper.applyTrade` 返回 | p50/p99/p99.9 |
| fill→strategy | apply 返回 | `Strategy.onFill` 返回 | p50/p99/p99.9 |
| decision | `MdEvent` 出队 | `OrderIntent` 生成 | p50/p99/p99.9 |
| publish | `submit` 入口 | `publication.offer` 返回 | p50/p99/p99.9 + 成功率 |
| order RTT | publish 返回 | 首个 OrderUpdate ingress | 仅观测，不作为 SLO |
| timer jitter | deadline | 实际触发 | p99 |

所有延迟必须带 `sampleCount`、成功率、p99.9；不允许只报平均值。

### 13.3 验收标准（替换 Rev1 的伪指标）

1. **poll 范围**：`grep -rn "subscription.poll"` 在 `com.quantlink.fin.runtime.loop` 与 `runtime.strategy` 为 0；所有 poll 只在 `...io` / adapter 实现。不是“shared/aeron 之外都没有”。
2. **线程所有权**：所有策略回调在同一命名线程；跨线程调用触发断言；ArchUnit 检查 `PositionKeeper`/`OrderBookView` 只被 loop 包引用。
3. **成交可见**：ingress→PositionKeeper p99 <1ms，fill→`onFill` p99 <5ms（测量点见 §13.2）。
4. **不丢**：24h soak 中 `exec_dropped_total=0`、`exec_fatal_total=0`；注入 publication closed/队列满时，要么 spool 可恢复，要么显式 fatal + 重启恢复，不允许静默丢。
5. **重复下单**：同一 `intentId` 提交 100 次，`acceptedForPublication=true` 最多 1 次；`duplicate_intent_total` 可解释。
6. **gap**：注入 MD gap 后，该 instrument 无策略回调；`md_gap_total++`；只有 snapshot/reset 后恢复；`gap_recovery_ms` 有记录。
7. **快照**：缺 `asOf/staleAfterMs/tradingDay/snapshotId/source` 任一项 → `stale=true` → WARMUP；不存在 `Instant.now()` 伪造路径。
8. **drain**：只有 §7.4 谓词成立才报 flat；否则 `DRAIN_INCOMPLETE` 且进程保持 reduce-only；控制面 handoff 有记录。
9. **replay**：同一输入 + 同一 coalesce 规则 + 固定 clock + 稳定容器顺序 → `netQty` 完全一致、决策序列一致、avg/realized 在容差内；不要求逐字节。
10. **24h soak**：连续 24h（含至少一个交易 session），`exec_dropped=0`、`duplicate_fill=0`、`orphan_fill=0`、`position_drift=0`、`md_lost_no_image=0`、`control_queue_depth<50%`、heap 无单调增长、WAL fsync lag p99 <2ms；中途 kill -9 三次均能精确恢复。
11. **冻结**：`sha256(abi/sbe/quantlink-fin-sbe.xml)` 等于冻结值；stream 表与 `venue-freeze-2026-11-12.md` 一致；身份映射无新增别名。

### 13.4 测试矩阵

| P0 | 测试 |
|---|---|
| P0-1 | `ExecNoDropIT`：打满 8192+ 事件、publication closed、listener 异常；断言 spool 或 fatal，无静默丢 |
| P0-2 | `FillDoubleApplyIT`、`ReverseFillOrderIT`、`OrderUpdateVsTradeIT`、`RefreshBoundaryFillIT` |
| P0-3 | `SnapshotStaleIT`（V-09）、`PositionTodayYesterdayIT`（V-08）、`NoLocalClockIT` |
| P0-4 | `ReloadDuringFillIT`、`OldGenerationWorkingOrderIT`、`OrphanFillIT` |
| P0-5 | `LedgerOwnershipArchTest`、`PublicationSingleWriterTest`、`ReconcileNoDirectRemoveIT` |
| P0-6 | `ControlPriorityIT`（100 万 Fill 下 SHUTDOWN <1ms）、`ExecQueueFullIT`、`MdSlotBoundIT` |
| P0-7 | `LoopNoBlockingIoArchTest`、`RiskCacheIT`、`KillFileOffLoopIT` |
| P0-8 | `SequenceScopeIT`（V-04/V-06）、`DedupAcrossDayIT`、`ConsumerRestartSeqIT` |
| P0-9 | `LosslessIndicatorIT`、`LatestQuoteIT`、`ReplayEquivalenceIT`、`GapBarResetIT` |
| P0-10 | 每阶段退出测试见 §14 |

## 14. 迁移顺序

每一阶段都必须有 feature flag、双读/双订阅、回滚条件、在途订单处理。**未通过退出证据不得进入下一阶段。**

### M0a — Port 契约、字段、快照语义

内容：

- `VenuePorts`：`Snapshot`/`PositionSnapshot`/`VenueSession`/`VenueDescriptor` 补齐 §7.1 字段；`subscribePositions` 和 `VenueHealthPort.subscribe` 要么实现，要么显式 `supportsPositionStream()` 并走 snapshot-only + WARMUP。
- `VenueMarketDataPort`：gap/health 回调；gap 后抑制 scope 到 reset。
- `VenueExecutionPort`：`OrderSubmission/CancelSubmission` reason/retryable；ordering/epoch 契约写清。
- `ControlPlaneVenueAccountPort`：透传 `asOf/staleAfterMs`，禁止 `Instant.now()`；缺字段 `stale=true`。
- `AeronVenueMarketDataPort`：gap 只计数不分发的行为删除；改为抑制到 reset。

退出证据：

```text
./gradlew :backend:shared:aeron:test --tests '*VenuePorts*'
./gradlew :backend:runtime-runner:test --tests '*ControlPlaneVenueAccountPort*'
conformance: V-04 / V-06 / V-08 / V-09 / V-11 全绿
ControlPlaneVenueAccountPort 中不存在 `asOf = Instant.now()`（目标：该字面模式为 0）
sha256(abi/sbe/quantlink-fin-sbe.xml) == 冻结值
```

### M0b — 单账本 + WAL + 删除 gateway 账本

内容：

- `PositionKeeper` 成为唯一持仓写者；`OrderBookView` 成为唯一订单写者。
- 删除 `AeronOrderGateway.positions` 与决策用 `orders`；改名为 `AeronExecutionIo`，只留 decode/dedup/seq/epoch。
- `refreshPositions`/`reconcileOpenOrders` 只产出 `ReconcileReport`；对账/控制面线程不得 `removeIf`。
- WAL/checkpoint/dedup journal；恢复点 `lastApplied`。
- `Portfolio.replacePosition/clearPositions` 从热路径删除；只保留 `POSITION_RESET`。

退出证据：

```text
ArchUnit: runner.io 包不得出现 LocalPosition/PositionKeeper/OrderBookView
FillDoubleApplyIT / ReverseFillOrderIT / RefreshBoundaryFillIT 全绿
RestartRecoveryIT: kill -9 于 5 个注入点，重启后 netQty/filledQty 与预期完全一致
./gradlew :backend:runtime:test --tests '*PositionKeeper*'
```

### M1 — 事件总线 shadow（不改路由）

内容：

- `RuntimeEvent`、`EventInbox`、独立 control 队列、exec 队列、`MdPipe`、metrics。
- 旧 latest 路径保留，新总线 shadow 运行；只观测，不参与决策。
- 计数口径：`ingress = accepted + duplicate + gap + dropped`；MD `delivered ≤ ingress` 必须可解释。

退出证据：

```text
EventBusShadowIT: 200k exec 事件突发，exec_dropped_total=0，control_queue_depth<50%
ControlPriorityIT: SHUTDOWN 在 1ms 内被 loop 取到
指标恒等式测试通过（每个 stream 单独断言）
shadow 运行 24h，无内存增长，无未解释 gap
```

**不再使用“事件计数 == poll 计数”。** coalesce 后 delivered 必然小于 poll。

### M2 — StrategyEventLoop、无 HTTP/JDBC、SPI

内容：

- `RuntimeEngine.onMarketData/onTimer/onFill/onOrderUpdate` 全部走 loop。
- `PositionKeeper`/`OrderBookView`/`RiskView` 单写者 + 线程断言。
- 删除 loop 内 `DeploymentConfigLoader`、`reportHotState`、`indicatorGate` HTTP、kill-file 文件 IO、`Thread.sleep` 兜底。
- `Strategy` 新 default 方法；`onTimer` 真正接线；`futures_pair` 显式 legacy。
- hot reload 改 control 构建 + loop swap；旧 working 先撤/转移。

退出证据：

```text
LoopNoBlockingIoArchTest 全绿（HttpClient/JdbcTemplate/Files/okhttp 均禁止）
ThreadOwnershipTest 全绿；TimerWiringTest 全绿；SpiCompatibilityTest 全绿
ReloadDuringFillIT / OldGenerationWorkingOrderIT 全绿
grep -R "Thread.sleep" backend/runtime/.../loop => 0
```

### M3 — Runner cutover

内容：

- 删除 5s `refreshPositions`、`latest` map、HTTP 风险轮询、`CloseoutGuard` 线程、shutdown hook 直接 drain。
- `OrderSink` 统一走 `VenueExecutionPort`；runner 不再直接依赖 `AeronOrderGateway`。
- `runner=v3|legacy` flag；legacy 只保留一个回滚窗口。
- 24h shadow → 单账户 canary。

退出证据：

```text
RunnerCutoverIT: 24h shadow，position_drift=0，duplicate_intent=0，orphan_fill=0
grep -R "orderGateway.submit|orderGateway.cancel" backend/runtime-runner => 只在 Port 实现
DrainIT: flat 谓词成立才退出；超时保持 reduce-only + handoff 记录
KillSwitchIT: kill file 由 control 线程处理，loop 无文件 IO
```

### M4 — SimpleHedging

内容：

- 实现 §12.1 的 `E/P/R` 公式、`side=-sign(R*delta_h)`、lot 取整、`θ_open/θ_close/armed/cooldown`。
- 触发改为 `onFill`、`onOrderUpdate`（终态）、`onPosition`、200ms timer；不再只依赖对冲合约行情。
- offset 按 `PositionKeeper` 的 today/yesterday 可用量选择 `CLOSE_TODAY`/`CLOSE_YESTERDAY`；不得默认 `OPEN`。
- `intentId` 稳定；删除 gateway 的价格去重；实现 `onStart/onStop`。
- fee/multiplier：multiplier 从 instrument metadata 读并显式设置到 `PositionKeeper`（不能依赖默认 1.0）；fee 取不到标 `feeUnknown`，不静默 0。

退出证据：

```text
HedgeSideSignTest: delta_h<0 时方向正确
HedgeStartupTest: 启动即超阈值允许首笔，不永久 armed=false
HedgeIdempotencyIT: 同一 intentId 重复触发只产生 1 个 accepted intent；不同 intent 的同价补单不被吞
FeeMultiplierPnlIT: 回放 PnL 与手工计算误差 ≤ 1e-6
```

### M5 — Live

内容：

- shadow → 单账户 canary → 全量；保留 `runner=v3|legacy` 回滚开关。
- 维护窗口完成 CTP adapter no-drop/spool 改造。
- 控制面 flatten/handoff API 就绪。

退出证据：

```text
连续 5 个交易日：exec_dropped=0、exec_fatal=0、orphan_fill=0、duplicate_fill=0
每日 drain：flat 100% 或显式 handoff + operator ack
每日对账：position_drift_abs=0，snapshot_age_ms 在阈值内
回滚演练：切回 legacy 后旧路径可接管在途订单
```

## 15. 风险与开放问题

风险：

- **loop 瓶颈**：MD 高频 + 指标计算可能拖慢执行事件；用批次预算、lossless ring 和 10x 压测验证。
- **adapter 背压传导**：exec spool 会占用磁盘；必须定义容量、轮转和告警，否则 spool 满会变成 fatal。
- **跨流乱序**：avg/realized 在窗口外不精确；策略契约必须写死“只用 netQty 做风险”。
- **热加载**：撤单超时、旧 generation 成交、transfer 语义都可能留下 orphan；必须有 `orphan_fill_total` 和人工处置流程。
- **多账户**：V3 只支持单策略单账户；多账户聚合是只读视图，不共享 loop。
- **CTP 无 venue trade sequence**：avg 只能“条件精确”；如果业务要求精确 avg，需要 venue 提供序列或改为快照结算。

开放问题（不阻塞 M0a，但阻塞对应阶段）：

1. 权威执行账本最终是“WAL + venue ORDER_SNAPSHOT”还是“控制面 DB”？V3 默认前者，控制面只做对账/审计。
2. CTP adapter 的 spool 磁盘预算和轮转策略；是否允许在 publication closed 时阻塞 CTP 回调线程。
3. `drain` 超时后的控制面 flatten 能力由谁提供、operator ack 存在哪里。
4. `environment` 真实来源：`VenueRegistryService` 仍可能对非 REPLAY 返回 SHADOW；V3 的 live 门禁不能依赖这个值。
5. `futures_pair` 迁移到 V3 的优先级；M3 前必须显式 legacy 标记。

## 16. 仍未关闭 / 依赖项

本版只关闭**设计层** P0。以下事项仍需 Ports/代码/维护窗口，不能当成已完成：

### 16.1 Ports 与代码依赖

| 依赖 | 现状 | 阻塞阶段 |
|---|---|---|
| `VenuePorts.subscribePositions` | 默认 `throw UnsupportedOperationException`；需要实现或显式 `supportsPositionStream()` | M0a |
| `VenueHealthPort.subscribe` | 默认 `throw`；session 流未接 | M0a |
| `VenueDescriptor` | 缺 exchange[]/channels/streams/snapshotSources/healthSource/reconciliationMode/writerRole | M0a |
| `VenueSession.lastSeqByStream` | 消费侧 record 尚无该字段 | M0a |
| `ControlPlaneVenueAccountPort` | 仍需逐项确认 asOf/stale 透传、today/yesterday、失败不返回 0 仓 | M0a |
| `AeronVenueExecutionPort` | Javadoc 仍称 gateway 是 order/position owner；需随 M0b 删除 | M0b |
| `AeronOrderGateway` | 仍持有 `positions/orders`、risk 线程 reconcile、poll 线程 cancel | M0b |
| `Portfolio` / `PositionKey` | 现按 `instrumentId`；目标 key 含 venueId/accountId/strategyId | M0b |
| `OrderIntent` | 现有 record 无稳定 `intentId`；需新增并透传到 Port | M0b |
| `Strategy` / `StrategyContext` | 缺 fill/order/position/timer 回调与只读 `orders()/risk()/exposure()` | M2 |
| runner registry 客户端 | 尚未接入；environment/stream 仍可能走默认值 | M0a |
| `RuntimeAeronService` / `RuntimeOrderClient` | 第二条 poll 路径仍在 runtime | M2 |

### 16.2 CTP adapter（需要 Linux 构建 + 维护窗口）

- `kMaxOutbound=8192` 的 `outboundDropped_++` 必须删除，改为阻塞/spool/fatal。
- `publishTrade` 的 `"CTP-"+clientOrderId` 兜底必须删除；`tradeId` 为空即 fatal。
- `fee=0` 目前无法区分“零费用”和“未知费用”；在 adapter 补 fee 来源前，PnL 必须标 `feeUnknown`。
- publication closed 的重试/spool 语义需要 C++ 侧实现，并跑 conformance。
- 以上未完成前，**M5 不通过，live 不得开启**。

### 16.3 控制面与运维依赖

- 控制面 flatten/handoff API、operator ack 存储、drain 超时告警闭环。
- WAL 磁盘配额、轮转、备份与恢复演练；checkpoint 损坏时的降级路径。
- `environment` 真实来源与 registry 校验；删除身份/stream 默认值（`"SIM"`/`"*"`/`"legacy"`/1001/2100/3140），缺配置 fail-closed。
- 维护窗口：CTP adapter 升级、stream 双订阅、runner 切换、回滚演练。

### 16.4 本版明确不做

- 不承诺 raw replay 与 coalesced replay 逐字节一致。
- 不承诺 CTP 无 venue sequence 时任意乱序 avg 精确；只承诺 netQty 精确 + avg 可校正。
- 不承诺控制面宕机时无条件开仓；只在 risk/lease 新鲜且 gate 在 grace 内时允许。
- 不在本版实现代码；代码关闭证据按 §14 各阶段补齐。
