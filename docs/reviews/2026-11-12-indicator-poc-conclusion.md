# 指标引擎 POC 结论

- 日期：2026-11-12
- 代码：`backend/indicator-engine`，commit `fecaf4c`
- 设计参考：`docs/architecture/27-指标目录与Agent内存热加载.md`
- 状态：**核心语义 PASS；真实 Archive E2E 未验证**

## 1. POC 目的

验证四个高风险假设：

```text
1. 同柜台指标只算一份，能否被多个策略共享
2. stateful 指标能否用 snapshot + Archive replay 恢复
3. 热加载能否在 applyCut 处不丢 tick、不重复
4. lease/fencing 能否保证单 writer，旧 engine 不能继续写
```

不是完整生产实现。

## 2. POC 范围

```text
counterparty: SIMNOW
exchange:     SHFE
instrument:   au2612
indicator:    1m EMA(period=3)
engine:       单 writer
archive:      内存 Archive（逻辑 position + fragmentLength）
lease:        内存 CAS lease（tokenEpoch + fencingToken）
snapshot:     内存 EngineSnapshot
```

## 3. 已验证

| # | 场景 | 结果 |
|---|---|---|
| 1 | 热加载只 replay 到 applyCut，不消费未来事件 | PASS |
| 2 | snapshot 后从 `nextPosition` exclusive replay，结果与连续运行一致 | PASS |
| 3 | lease epoch bump 后旧 engine 不能 renew/publish | PASS |
| 4 | 同 session 重复 seq 只计算一次 | PASS |
| 5 | applyCut journal 写入/读取 | PASS |
| 6 | replay 中途异常后从 journal applyCut 继续 | PASS |

测试结果：

```text
tests=6 skipped=0 failures=0 errors=0
BUILD SUCCESSFUL
```

## 4. 验证结论

```text
共享指标计算            可行
snapshot + replay       可行
applyCut 热加载         可行
单 writer fencing       可行
journal 崩溃续跑        可行（异常注入）
```

因此架构方向可以继续，不需要推翻。

## 5. 真实 Archive 回放结果

在 190 上执行 `ArchiveReplaySpike`：

```text
recordingId = 0
sourceStream = 1001
from = 70298624
to = 77944576
replayStream = 9001
fragments = 29867
maxPosition = 77944576
active = false
```

结论：

```text
Archive 1001 可真实重放
replay 到专用 9001，未写回 live 1001
maxPosition 精确到达 recording stop
```

这证明 Archive transport/replay 路径成立。

### A2：真实 Archive -> SBE -> Engine

在 190 上执行 `ArchiveToEngineSpike`：

```text
recordingId = 1021
sourceStream = 1001
sessionId = -306253239
from = 0
to = 33554592
instrument = au2612
samples = 23298
ema = 873.4737274374
```

结论：

```text
1001 fragment 可被 SBE MarketData 解码
MarketEvent 可驱动 EmaState
真实 tick 样本数 23298
```

仍未验证：

```text
真实 streamCut/applyCut 连续性
真实 live 切换/kill -9 续跑
DB/catalog/outbox/ACK
```

这些属于生产实现，不是 POC 退出条件。

## 6. POC 明确不做

```text
完整 indicator SQL schema 落地
现有 Java Mapper/Publisher/Consumer 迁移
shadow 数据库破坏性 reset
管理页面
期权链 / pair / 1d / IV Rank
完整状态机 / 六轮协议评审
```

## 7. 建议

```text
1. 冻结 POC，不再扩展切片
2. 最多补一次真实 Aeron Archive 1001 回放 spike
3. spike 通过 -> POC 结束
4. 另开生产实现阶段，再决定 SQL/Java 迁移/UI
```

POC 的交付物是：

```text
结论 + 可丢弃验证代码
```

不是生产 schema 或完整协议实现。

## 8. 当前结论

```text
核心架构假设：PASS
真实 Archive transport/replay：PASS
真实 Archive -> SBE -> 指标 Engine：PASS
生产实现：未开始
```

下一步只需要决定：

```text
A. 做一次真实 Archive 1001 replay spike
B. 直接进入生产实现规划
```
