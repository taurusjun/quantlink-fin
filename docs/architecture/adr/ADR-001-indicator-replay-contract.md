# ADR-001 指标回放与生产协议

- 状态：**DRAFT — CHANGES REQUIRED（定向评审 APPROVED WITH CHANGES，尚未批准）**
- 日期：2026-11-12
- 决策范围：第六轮架构评审的 6 个 P0
- 关联：
  - `docs/architecture/27-指标目录与Agent内存热加载.md`（当前 **REJECT**，作为生产实施规范）
  - `docs/reviews/2026-11-12-indicator-catalog-architecture-review-v6.md`
  - `docs/reviews/2026-11-12-adr-001-targeted-review.md`（定向评审：APPROVED WITH CHANGES）
  - `docs/reviews/2026-11-12-indicator-poc-conclusion.md`（POC CLOSED / CORE PASS）

> 本 ADR 是生产协议决策，不是实现代码。  
> **ADR DRAFT ≠ 审查通过 ≠ 生产解禁。**  
> 只有 targeted review 给出 APPROVED，并更新/取代 27 号文档后，才解除 production BLOCKED。

## 1. Context

POC 已验证：

```text
真实 Archive 1001 replay
SBE MarketData -> MarketEvent
MarketEvent -> EmaState
snapshot/replay/fencing/applyCut 的内存语义
```

但第六轮评审仍拒绝 27 号文档作为生产实施基线，原因集中在 6 个未闭合决策：

```text
position 语义
live barrier
tokenEpoch fencing
seq 去重作用域
snapshot/warmup 回放区间
1d barCut
```

这份 ADR 只收敛这 6 个决策，不重审全文，也不包含生产实现。

## 2. Decision Summary

| # | 决策 | 结论 |
|---|---|---|
| D1 | position/cursor | Aeron byte position；`nextPosition = position + fragmentLength`；跨 recording/live 用 `(sessionId, instrument, seq)` |
| D2 | live barrier | 先订阅 live 并缓冲，再捕获 applyCut；replay 到 cut 后切换/drain |
| D3 | tokenEpoch | 控制面权威；PITR 显式 bump；renew/release 校验 tokenEpoch |
| D4 | seq 去重 | 消息级 per instrument；键含 session/counterparty/exchange/instrument/seq |
| D5 | snapshot/warmup 区间 | snapshot 路径 exclusive；新指标路径 inclusive；watermark 只做 freshness |
| D6 | 1d cut | 独立 `barCut/tradingDay`；只用最后已收盘交易日 |

## 3. D1：position / cursor

### Decision

```text
aeronPosition = Aeron 字节位置
position      = 最后一条已完整处理 fragment 的起始位置（inclusive）
fragmentLength = 该 fragment 长度
nextPosition  = position + fragmentLength（exclusive）
```

禁止：

```text
nextPosition = position + 1
用 message index 冒充 Aeron position
跨 recording/live 直接比较 position
```

### StreamCut

```text
StreamCut {
  recordingId
  streamId
  sessionId
  position
  nextPosition
  eventAsOf
}
```

`streamCut` 是全局行情流游标，不是 per-input position。

`archiveRefs` 只保存每个 input 的：

```text
lastInputSessionId
lastInputSeq
eventAsOf
```

### 跨 recording / live

连续性判断必须用：

```text
(sessionId, counterpartyId, exchange, instrumentId, seq)
```

不能用 position 比较 live 1001 和 replay 9001。

### Consequences

- 不能再用 `position + 1` 计算下一条消息。
- 需要保存 fragmentLength。
- 回放工具必须按 byte position 切片。

## 4. D2：live barrier

### Decision

热加载/恢复必须按以下顺序：

```text
1. 先订阅 live 1001 并开始缓冲
2. producer 在安全点捕获 applyCut
3. applyCut 写入 LKG/journal 并 fsync
4. replay Archive 到 applyCut
5. 停止 replay
6. 应用 live buffer 中 > applyCut.nextPosition 的事件
7. 切换到 live
```

不能：

```text
先捕获 applyCut，之后才订阅 live
先停 replay，再订阅 live
用 position 直接切片 live buffer
```

### Buffer

```text
有界 buffer
溢出 -> 停止 apply -> WARMUP / REJECT
```

同步屏障：

```text
live 订阅必须先于 replay 启动
replay 到达 applyCut 后，live buffer 从 applyCut.nextPosition 之后开始
replay 与 live 重叠区间按 (sessionId, instrument, seq) 去重
```

### Consequences

- applyCut 之后、live 切换之前的 tick 不再丢失。
- 需要额外 live buffer 和溢出策略。
- `VALUE_ENGINE_STATE.status=REPLAYING` 时策略禁止新开仓。

## 5. D3：tokenEpoch fencing

### Decision

控制面是 tokenEpoch 的权威。

```text
tokenEpoch 由持久化 sequence/控制面维护
普通重启递增 fencingToken
PITR/reset/目录重建必须显式 bump tokenEpoch
```

Acquire：

```text
tokenEpoch 由控制面分配
fencingToken 由 DB sequence 分配
返回 leaseId/tokenEpoch/fencingToken/expiresAt
```

Renew/Release：

```sql
WHERE counterparty_id = :counterpartyId
  AND lease_id = :leaseId
  AND token_epoch = :tokenEpoch
  AND fencing_token = :fencingToken
  AND status = 'ACTIVE'
```

消费端/值 guard：

```text
比较 (tokenEpoch, fencingToken, seq)
先比 tokenEpoch，再比 fencingToken，再比 seq
```

PITR runbook：

```text
1. 恢复 DB
2. bump tokenEpoch
3. 清空/失效旧 ValueKV 副本
4. 所有 engine 重新 acquire
5. 旧 engine 自 fence
```

### Consequences

- 旧 engine 在 PITR 后不能继续续约。
- 消费端不能只比较 fencingToken。
- 需要持久化 tokenEpoch 的权威来源。

## 6. D4：seq 去重作用域

### Decision

1001 消息级 seq：

```text
seq 属于 (counterpartyId, exchange, instrumentId) 的消息
同一条消息的 last/bid/ask/volume/OI 共享一个 seq
```

去重键：

```text
(sessionId, counterpartyId, exchange, instrumentId, seq)
```

`sessionId` 语义：

```text
优先 CTP/adapter publication session
publisher 重启导致 seq 归零时，必须产生新的 session/publisherEpoch
```

`archiveRefs` 每个 input 保存：

```text
lastInputSessionId
lastInputSeq
```

不能用：

```text
(sessionId, seq)
```

作为全局去重键，因为两个 instrument 可能在同一 session 下都从 1 开始。

### Consequences

- 去重内存/索引必须按 instrument 分桶。
- 全局 replay 必须按流顺序过滤，不能按 per-input position 各起一路。

## 7. D5：snapshot/warmup 回放区间

### Decision

两条路径使用不同上界语义：

```text
snapshot 路径：
  state 已包含到 snapshot.streamCut.position
  replay [snapshot.streamCut.nextPosition, applyCut.nextPosition)
  上界 exclusive

新指标路径：
  state 为空
  replay [artifact.startPosition, applyCut.position]
  上界 inclusive
```

`watermark` 只用于 freshness/gap 预算，不作为 replay 上界。

### Partial bar

```text
snapshot.state 包含当前 partial bar
snapshot.streamCut.position 是该 bar 已处理的最后 fragment
replay 从 nextPosition 开始，不重复喂 partial bar tick
```

如果实现选择 snapshot 只包含已收盘 bar：

```text
必须显式记录 barCut
不能混淆 watermark 和 stream position
```

### 新指标

```text
initialReplayFrom = applyCut.eventAsOf - initialReplayLookback
从 max(initialReplayFrom, earliestRecording) 回放
不足以覆盖 lookback -> WARMUP，不静默缩短
CUMULATIVE 指标不允许部分回放
```

### Consequences

- 不能用一个 `[warmupTo, applyWatermark]` 统一所有路径。
- 需要 golden test 锁死 inclusive/exclusive。
- `IndicatorState` 必须明确 partial bar 是否在 snapshot 内。

## 8. D6：1d barCut

### Decision

1d 指标使用独立：

```text
barCut
tradingDay
applyCut.streamCut.eventAsOf = 最后已收盘交易日
```

规则：

```text
盘中不把未完成日 bar 纳入 applyCut
09:30/20:00/21:00 恢复都使用最后已收盘交易日
夜盘 tick 不进入当日未完成日线
当前交易日从 session start replay 到 cut 时，必须显式按交易日历处理
```

不能：

```text
用 1001 当前 tick position 作为 1d cut
用墙钟时间截断日线
把当日未完成 bar 写成 OK
```

### Consequences

- 1d 与 tick/1m 使用不同的 cut 语义。
- 需要交易所交易日历（含夜盘/节假日）。
- 需要 09:30/20:00/21:00 测试。

## 9. Non-goals

本 ADR 不决定：

```text
SQL schema 落地
Java Mapper/Publisher/Consumer 迁移
管理页面
1d/pair/期权链完整实现
ACK/outbox 细节
多 Agent / PITR 完整 HA
```

这些进入生产实现计划，仍需单独评审。

## 10. Still-open P1s

第六轮的 P1 不因本 ADR 自动关闭，至少包括：

```text
READY/RouteIndex 生命周期
ACK REJECTED_RETRYABLE/FINAL
控制面 PRODUCER_LOST 写 latest 的 status rank
outbox per-event vs per-delta
Archive roll/gap/active retention
history 分区
operator codeHash
T-058 清理
```

生产实施前必须处理或明确排除。

## 11. Approval Gate

```text
ADR DRAFT
  -> targeted review
  -> APPROVED
  -> 更新/取代 27 号文档
  -> 生产实现计划
  -> 生产代码
```

当前：

```text
POC: CLOSED / CORE PASS
27 doc: REJECT
ADR-001: DRAFT
Production: BLOCKED
```

## 12. Targeted Review Questions

评审只回答：

```text
1. D1 的 byte position/cursor 是否能覆盖 recording + live 连续性？
2. D2 的 live barrier 是否真的不丢/不重？
3. D3 的 tokenEpoch 是否足以处理 PITR/reset/split-brain？
4. D4 的去重键是否覆盖多 instrument/多 session？
5. D5 的 snapshot/warmup 区间是否不重不漏？
6. D6 的 1d barCut 是否与夜盘/节假日一致？
```

不需要再审全文，不需要再审 POC。
