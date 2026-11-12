# ADR-004 统一交易场所接入层

- 状态：**DRAFT — 架构评审 CHANGES REQUIRED**
- 日期：2026-11-12
- 范围：CTP Adapter、SimVenue Adapter、Replay Adapter 与交易核心之间的统一接入
- 关联：
  - `docs/reviews/2026-11-12-adr-004-venue-review.md`
  - `docs/architecture/19-独立模拟交易所与正式接入.md`
  - `docs/architecture/22-多柜台接入与管理系统设计.md`
  - `docs/architecture/adr/ADR-001-indicator-replay-contract.md`
  - `docs/architecture/adr/ADR-002-indicator-p1-closure.md`
  - `docs/architecture/adr/ADR-003-indicator-runtime-residual-p1.md`
  - `docs/tasks/T-059-indicator-production-plan.md`

## 1. 背景

SimVenue Gateway 和 CTP Adapter 都是 **venue adapter**，处于同一层，这个判断本身正确。

问题在于：交易系统直接依赖了 adapter 的差异：

```text
CTP:     2001/2002/2003/2004 + 1001 + CTP session
SimVenue:2120/2122/2123 + 1001 + SimVenue session
控制面:  if CTP / if SIM / if SIMVENUE
Runner:  if SIMVENUE ... special case
```

因此“同一层”没有变成“统一接入”，反而让每个调用方都知道具体 adapter。

本 ADR 定义：

```text
交易系统只依赖 Venue Contract / Venue Ports
CTP、SimVenue、Replay 只是 adapter 实现
adapter 仍然是独立进程
统一的是契约，不是进程
```

## 2. 术语

| 英文 | 中文 | 说明 |
|---|---|---|
| exchange | 交易所 | SHFE / DCE / CZCE / INE |
| venue | 交易场所 / 交易接入点 | CTP 柜台、SimVenue、Replay 等实际连接入口 |
| counterparty | 柜台 / 交易对手方 | 资金、持仓、账户所属机构 |
| venueId | 交易场所实例 ID | `SIMNOW`、`SIMVENUE-001`、`REPLAY` |
| venueType | 接入类型 | `CTP` / `SIM` / `REPLAY`，仅元数据 |
| venueAdapter | 接入适配器 | CTP Adapter、SimVenue Adapter、Replay Adapter |

`venueType` 不参与消息结构选择，只用于运维展示、环境/能力判断和测试标记。

## 3. 分层

```text
Trading Core
  Strategy / Risk / OrderRouter / Indicator / Gate
        │
        ▼
Venue Ports（交易核心只依赖这一层）
  VenueRegistry
  VenueMarketDataPort
  VenueExecutionPort
  VenueAccountPort
  VenueHealthPort
        │
        ▼
Canonical Venue Contract（SBE + 语义）
  VenueDescriptor
  MarketDataEnvelope
  OrderRequestEnvelope
  OrderUpdateEnvelope
  TradeEnvelope
  Position/AccountSnapshotEnvelope
  VenueSessionEnvelope
        │
        ├── CTP Adapter（C++，独立进程）
        ├── SimVenue Adapter（Java，独立进程）
        └── Replay Adapter（Java/Archive，独立进程）
```

禁令：

```text
交易核心不得 import CtpAeronBridge / SimVenueGateway
交易核心不得判断 CTP / SIMVENUE
交易核心不得选择 adapter 私有 stream
```

## 4. VenueDescriptor 与 Registry

```text
VenueDescriptor {
  venueId
  counterpartyId
  exchange[]
  environment          SHADOW | LIVE | REPLAY
  venueType            CTP | SIM | REPLAY
  adapterKind          CTP_CPP | SIM_JAVA | REPLAY_JAVA
  capabilities[]       MD | ORDER | CANCEL | POSITION | ACCOUNT |
                       OPTION_CHAIN | SETTLEMENT | FEES | MARGIN
  channels/streams:
    md
    order
    cancel
    update
    trade
    positionSnapshot
    accountSnapshot
    health
  sessionPolicy:
    sourceSessionField
    seqScope
    reconnectMode
    fencingMode
  reconciliationMode
}
```

`VenueRegistry` 是唯一的路由来源。

交易核心通过：

```text
venueId -> VenueDescriptor -> capability -> Port
```

选择行为，而不是通过 `venueType` 选择代码分支。

## 5. 统一消息契约

### 5.1 MarketDataEnvelope

```text
venueId
counterpartyId
exchange
instrumentId
sourceSessionId
publicationEpoch
seq
eventTime
lastPrice
bid/ask/depth
volume
openInterest
synthetic
```

CTP 和 SimVenue 都必须携带这些字段。
`streamId` 只是 transport 分配，不参与身份判断。

### 5.2 ExecutionEnvelope

```text
venueId
accountId
clientOrderId
venueOrderId
requestId
routeId
deploymentId / generation
fencingToken
sequence
status
filledQty
avgPrice
reason
```

SimVenue 的撮合规则仍在 adapter 内部，交易核心只看到统一回报。

### 5.3 Account/Position Snapshot

```text
venueId
accountId
asOf
equity / available / margin
positions[]
```

CTP 查询快照、SimVenue 账本快照、Replay 快照使用同一 envelope。

### 5.4 VenueSession

```text
venueId
sourceSessionId
publicationEpoch
fencingToken
state: STARTING | READY | REPLAYING | FENCED | LOST
lastHeartbeat
```

CTP 登录/结算/断线重连、SimVenue 启动/恢复都映射为同一状态机。

## 6. Venue Ports

```java
interface VenueRegistryPort {
    VenueDescriptor require(VenueId venueId);
    List<VenueDescriptor> list(Capability capability);
}

interface VenueMarketDataPort {
    Subscription subscribe(VenueId venueId, InstrumentKey key,
                           Consumer<MarketDataEnvelope> sink);
}

interface VenueExecutionPort {
    OrderAck submit(VenueId venueId, OrderRequestEnvelope request);
    void cancel(VenueId venueId, CancelRequestEnvelope request);
}

interface VenueAccountPort {
    AccountSnapshot account(VenueId venueId, AccountId accountId);
    List<PositionSnapshot> positions(VenueId venueId, AccountId accountId);
}

interface VenueHealthPort {
    VenueSession session(VenueId venueId);
}
```

实现由 Aeron consumer 完成，不由 CTP/SimVenue 类直接实现。
CTP C++ 进程不需要实现 Java 接口。

## 7. Adapter 边界

### CTP Adapter

```text
CTP SDK / 回调线程
  -> CTP session/seq/fencing 适配
  -> Canonical MarketData / OrderUpdate / Trade
  -> Aeron
```

CTP 私有逻辑保留：

```text
CTP 登录/结算
CTP 错误码
DBL_MAX 空档位
TradeID 命名
CTP 查询快照
```

### SimVenue Adapter

```text
SimVenue matching/ledger
  -> Canonical MarketData / OrderUpdate / Trade
  -> Aeron
```

SimVenue 私有逻辑保留：

```text
撮合规则
模拟账本
测试时钟/种子
```

但不得改变 envelope。

### Replay Adapter

```text
Archive 1001
  -> ReplayGrant / ReplayEnvelope
  -> Canonical MarketData
```

Replay 没有订单能力，capability 只有 `MD`。

## 8. Stream/Channel 分配

- `VenueDescriptor` 提供 channel/stream，不在交易核心硬编码。
- CTP 现有 `1001/2001-2009` 可以作为 legacy 兼容，但 envelope 带 `venueId`。
- SimVenue 测试实例使用独立 stream（如 9101），不与 CTP 1001 混流。
- 新 venue 从 registry 分配 slot；禁止两个 adapter 共用同一 stream/channel 身份。
- `streamId` 不是 venue 身份；`venueId + sourceSessionId + publicationEpoch + seq` 才是。

## 9. 交易核心改造清单

| 位置 | 当前问题 | 目标 |
|---|---|---|
| `ExchangeController` | `"CTP".equals(type)` 决定健康 | 读 `VenueDescriptor.capabilities/session` |
| `TradingController` | `SIM -> SIMVENUE`，`CTP` 分支 | `VenueRegistry` 解析 venue |
| `StrategyRuntimeController` | `SIMVENUE` 特判 reconciler | `VenueReconciler` 由 registry 选择 |
| `ReconciliationGateService` | `if SIMVENUE else CTP` | `VenueReconciliationPort` |
| `StrategyOrderService` | `simulatedVenue` 分支 | capability + gateway |
| `AeronOrderGateway` | `SIMVENUE` 特判 | canonical order gateway |
| `AeronOrderUpdateConsumer` | venue 默认 `SIM` | envelope.venueId |
| `MarketDataAeronConsumer` | 固定 `AERON_STREAMS` | registry subscription |
| `SystemStatusController` | SimVenue 专用 health | `VenueHealthPort` |
| `SimVenueReconciler` / `CtpVenueReconciler` | 两套接口 | 同一 `VenueReconciler`，内部实现不同 |

## 10. 迁移阶段

### Phase A：契约冻结

- [ ] 冻结 `VenueDescriptor` / capabilities
- [ ] 冻结 `MarketDataEnvelope` / `ExecutionEnvelope`
- [ ] 冻结 session/seq/epoch 语义
- [ ] 写 conformance suite 规格

### Phase B：Registry/stream

- [ ] `venue_configs` 增加 venueId/capabilities/adapterKind/channel/stream
- [ ] 移除交易核心硬编码 stream
- [ ] CTP/SimVenue 分配独立测试 stream

### Phase C：Adapter

- [ ] CTP 填 `counterparty/exchange/sourceSessionId/publicationEpoch/seq`
- [ ] SimVenue 填同样字段
- [ ] Replay 填 `venueId=REPLAY`
- [ ] 三条链路输出同一 SBE envelope

### Phase D：Ports

- [ ] `VenueRegistryPort`
- [ ] `VenueMarketDataPort`
- [ ] `VenueExecutionPort`
- [ ] `VenueAccountPort`
- [ ] `VenueHealthPort`
- [ ] 重构 consumers/order router/reconciler

### Phase E：删除分支

- [ ] 交易核心无 `CTP`/`SIMVENUE` 字符串
- [ ] 旧 controller/reconciler 特判删除
- [ ] 旧 stream 硬编码删除

### Phase F：Conformance

- [ ] 同一套 case 跑 CTP/SimVenue/Replay
- [ ] 只按 capability skip
- [ ] 经济行为差异在 adapter 内部断言

## 11. 验收

```text
1. 同一策略/指标/订单代码不改，切换 venueId 即可从 SimVenue 到 CTP
2. 交易核心无 if venueType == SIM/CTP
3. 行情 envelope 字段完整，session/epoch/seq 连续
4. 旧 epoch/旧 session 被拒绝
5. 两个 venue 行情不串流
6. 同一 conformance case 在 SimVenue/CTP 都通过协议层
7. UI 能显示 venueType，但交易路径不依赖它
```

## 12. 非目标

```text
不把 CTP 与 SimVenue 合并成一个进程
不做 CTP wire protocol 兼容层
不要求模拟撮合等价真实交易所
不做完整 FIX/快速行情
不在本 ADR 内改指标生产实现
```

## 13. 风险

| 风险 | 处理 |
|---|---|
| CTP session/seq 语义特殊 | adapter 内部映射，envelope 统一 |
| SimVenue 缺交易日历 | 增加 calendar capability，bar/1d 标 not supported |
| stream 冲突 | registry 分配 + per-venue stream |
| 旧代码大量 venue 分支 | Phase A-F 分阶段，grep gate |
| CTP C++ 无法共享 Java Port | contract over Aeron；Java Port 只在消费端 |
| 两个 adapter 行为差异 | conformance suite + capability 声明 |
