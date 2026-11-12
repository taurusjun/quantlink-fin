# T-060 统一交易场所接入迁移计划

- 状态：**APPROVED — 迁移计划**
- 日期：2026-11-12
- 设计：`docs/architecture/adr/ADR-004-unified-venue-integration.md`
- 规范：`docs/architecture/venue-contract.md`
- 评审：`docs/reviews/2026-11-12-adr-004-venue-review.md`

> 目标：交易核心只依赖 Venue Ports/Registry；CTP、SimVenue、Replay 仍是独立 adapter，
> 通过同一 SBE 契约接入。迁移期间允许双订阅/双读，最终删除所有 CTP/SIMVENUE 分支。

## 1. 身份迁移

### 1.1 唯一映射

```text
venueId = venue_configs.id
accountId = accounts.id
exchange = instruments.exchange
orsId = ors_instances.ors_id
```

约束：

```text
accounts.venue_id = venue_configs.id
orders.venue_id = venue_configs.id
ors_instances.venue_id = venue_configs.id
SimVenue --venue-id = venue_configs.id
SBE counterpartyId = venueId
```

### 1.2 SimVenue 修正

```text
旧:
  --venue-id SIMVENUE-001
  --account  SIMVENUE-001

新:
  venueId   = SIMVENUE
  accountId = SIMVENUE-001
```

更新：

```text
deploy/sim-venue.env
docs/runbooks/sim-venue.md
venue_configs / accounts / orders
```

身份迁移审计范围：

```text
trades
books
strategy_positions
counterparty_exchange
agent_strategy_bindings
position_history
```

不能只改 venue_configs/accounts/orders。

## 2. Stream 分配

| 区域 | 范围 | 用途 |
|---|---|---|
| MD | 1000-1099 | 行情 |
| legacy execution | 2001-2005 | 兼容 |
| CTP snapshots | 2006-2009 | 查询快照 |
| SIM execution | 2100-2999 | SimVenue |
| PROD execution | 3000-3999 | 生产 |
| telemetry | 4000-4999 | 控制/监控 |
| replay | 9001-9999 | 仅 replay |

规则：

```text
每 venue MD 唯一：
  SIMNOW       1001
  SIMSHENGLI   1002
  SIMVENUE     1010
  SIMVENUE-RPL 1011
禁止第二个 CTP 复用 1001
禁止 3150 作为 MD
禁止非 replay 使用 9001-9999
registry 启动校验 (channel, stream, writerRole) 唯一
```

## 3. 分支迁移清单

| 位置 | 当前 | 目标 |
|---|---|---|
| `ExchangeController` | `CTP/SIM` 分支 | `VenueDescriptor.capabilities/session` |
| `TradingController` | `SIM -> SIMVENUE` | `VenueRegistry` |
| `StrategyRuntimeController` | `SIMVENUE` 特判 | `VenueReconciliationPort` |
| `ReconciliationGateService` | `if SIMVENUE else CTP` | registry 选 reconciler |
| `StrategyOrderService` | `simulatedVenue` | capability + gateway |
| `ManualOrderPublisher` | account 查 ORS、无 venue 校验 | `(venueId,accountId)` 路由 |
| `AeronOrderGateway` | `SIMVENUE` 特判 | canonical port |
| `AeronOrderUpdateConsumer` | 默认推进 `SIM` | envelope.venueId |
| `MarketDataAeronConsumer` | 固定 stream + route 盖 venue | registry 订阅 |
| `SettlementTask` | `venue_type='CTP'` | `SETTLEMENT` capability |
| `ExecutionController` | `adapterKind` 默认 `SIM` | descriptor 必填 |
| `AeronOrderMapper/TradingMapper` | environment 硬编码 `SHADOW` | envelope.environment |
| `SystemStatusController` | 单 SimVenue health | `VenueHealthPort` |
| `CtpVenueReconciler` | 未实现接口 | 统一 `VenueReconciler` |
| `ExchangeController.normalizeType` / `venue_type CHECK` | 只接受 SIM/CTP | 增加 REPLAY |
| `MarketDataAeronConsumer.staleSynthetic` | 隐式丢弃 Replay 历史 | 由 environment/replay 字段决定 |
| `ManualOrderPublisher.connected()` | 全局任一 publication | 目标 venue/ORS 健康 |
| `TradingController.isSimulatedVenue` | 空字符串当模拟 | 显式 venueId，禁止默认 |
| `OptionChainV2/ManualBook/StrategyWizard` | venue 字面量 | registry 驱动 |
| `ReconciliationGateService` | gate 默认值不一致 | 统一配置源 |

## 4. 阶段

### A0 身份 + SBE

- [ ] 身份映射表 + DB 约束
- [ ] SimVenue env 改 `SIMVENUE`
- [ ] MarketData/Order/Trade/Account/Position/Session 新字段
- [ ] golden vectors
- [ ] CTP/Java codegen 同步

退出：

```text
同一 envelope 在 CTP/SimVenue/Replay 可编码/解码
```

### A1 Conformance harness

- [ ] fake adapter
- [ ] CTP 录制帧回放
- [ ] V-01..V-12 case
- [ ] 负向正控

### A2 Descriptor/Registry

- [ ] `venue_descriptor` 扩展（或 venue_configs 扩展列）
- [ ] capabilities/enabled/version
- [ ] `(channel,stream,writerRole)` 唯一校验
- [ ] descriptor 与 ORS 优先级

### B Stream/ORS 迁移

- [ ] 双订阅旧/新 stream
- [ ] 迁移 ORS 行
- [ ] 在途订单/回报处理
- [ ] 切默认 stream

### C1 CTP adapter

- [ ] channel 参数或 `IPC_ONLY`
- [ ] sourceSessionId/publicationEpoch/seq
- [ ] orderSysId -> exchangeOrderId
- [ ] cancel fencing/orderEpoch
- [ ] account/position venue/environment

### C2 SimVenue adapter

- [ ] 相同 envelope
- [ ] 生产 MD 1010、测试 MD 1011
- [ ] virtual clock/seed 测试模式
- [ ] calendar capability

### C3 Replay adapter

- [ ] replayEpoch/session/recording/frame position
- [ ] 9001-9999 独占
- [ ] 不写 live 1001

### D Ports

- [ ] VenueRegistryPort
- [ ] VenueMarketDataPort
- [ ] VenueExecutionPort（异步 Submission）
- [ ] VenueAccountPort（Snapshot）
- [ ] VenueHealthPort
- [ ] feature flag + shadow compare

### F Conformance

- [ ] CTP 录制帧
- [ ] SimVenue
- [ ] Replay
- [ ] 只按 capability skip

### E 删除旧分支

- [ ] 交易核心无 `CTP`/`SIMVENUE` 字面量
- [ ] 旧 controller/reconciler 删除
- [ ] 旧 stream 默认删除
- [ ] ArchUnit/grep gate

## 5. Rollback

每阶段必须有：

```text
feature flag
旧路径可切回
双读/双订阅
回滚触发条件
在途订单处理
```

回滚触发阈值（初始值，实施时确认）：

```text
conformance case 失败 >= 1
shadow compare 差异 >= 1 笔
订单/回报关联失败 >= 1
pending order 超过 30s
adapter heartbeat 丢失 > 5s
```

每阶段必须有明确 owner 和回滚负责人。

重点：

```text
stream 切换：先双订阅，再切写，再删旧
adapter 切换：shadow compare，不一致告警
identity 切换：DB 映射先加列，不删旧字段
```

## 6. 验收

```text
1. 同一策略代码/配置，新建 deployment 指向新 venueId/account/ORS
2. 交易核心无 `venueType` 分支，且无字面量 `venueId` 分支
3. 行情 seq 严格递增；gap 告警
4. 旧 session/epoch/fencing 拒绝，0 值规则明确
5. 同一 stream 两 venue 不交叉归因
6. conformance suite 三 adapter 通过
7. 新 venueId UI 不依赖字面量
8. rollback 演练通过
```

## 7. 风险

```text
SBE 版本兼容
stream 在途订单
identity 迁移
descriptor/ORS 双源
environment 失真
cancel fencing
replay 9xxx 冲突
```

每项必须有对应测试和回滚步骤。
