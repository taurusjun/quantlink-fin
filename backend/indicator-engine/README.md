# Indicator Engine Vertical Slice

这是 27 号指标架构文档的最小可运行验证，不是生产实现。

## 范围

```text
counterparty: SIMNOW
exchange:     SHFE
instrument:   au2612
indicator:    1m EMA(period=3)
engine:       单 writer
archive:      内存模拟 Archive，逻辑 position + frameLength
lease:        内存 CAS lease，tokenEpoch + fencingToken
snapshot:     内存 EngineSnapshot
```

## 验证内容

- 热加载指标：只 replay 到 producer 捕获的 `applyCut`，不消费未来事件
- snapshot 后重启：从 `snapshot.cut.nextPosition` 按 exclusive 区间 replay
- Archive replay：`frameStart = header.position() - header.frameLength()`，`nextPosition = header.position()`，不使用 position+1
- 旧 epoch：bump 后旧 lease 不能 renew，也不能写 ValueStore
- 重复 seq：同 session 的重复消息被忽略
- applyCut journal：file journal + fsync + atomic rename，可读取
- journal 崩溃续跑：模拟 replay 中途异常，重启后从 journal applyCut 继续
- live barrier：先订阅/缓冲 live，replay 到 cut，再 drain cut 之后的 live
- real Aeron Archive adapter：`AeronArchiveAdapter` 已完成真实 Archive 1001 replay 验证（recording 1021）

## 明确未覆盖

- 真实 CTP 行情
- 真实 producer 进程 kill -9 后的 journal 续跑（当前为异常注入模拟）
- DB、catalog outbox、ACK、warmupRef
- 多指标、pair、期权链、1d
- Aeron live subscription 的实际 image/position 映射
- `lastCut()` 仍使用 recording descriptor 的 stopPosition 作为范围终点；
  production 必须按 ADR-001 改为 journal/tail replay，不能伪造最后一帧

这些是下一阶段实现，不应把本切片误认为生产链路。

## 运行

```bash
JAVA_HOME=/opt/homebrew/Cellar/openjdk@25/25.0.5.0.3 \
  ./gradlew :backend:indicator-engine:test
```

真实 Archive spike（需在 Archive 所在服务器执行）：

```bash
java -Daeron.dir=/var/lib/quantlink-fin/aeron \
  -cp "build/libs/*:/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:..." \
  com.quantlink.fin.indicator.slice.ArchiveReplaySpike \
  --source-stream 1001 --replay-stream 9001 --duration-seconds 10
```

A2 真实链路（需 Archive 所在服务器）：

```bash
java -Daeron.dir=/var/lib/quantlink-fin/aeron \
  -cp "/tmp/indicator-engine-poc.jar:/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:/opt/quantlink-fin/runtime-runner/lib/*" \
  com.quantlink.fin.indicator.slice.ArchiveToEngineSpike \
  --source-stream 1001 --replay-stream 9001 \
  --counterparty SIMNOW --exchange SHFE --instrument au2612 --period 13
```

190 实测结果：

```text
recordingId=1021
fragments=116509
lastFrameStart=33554319
lastFrameEnd=33554592
lastFrameLength=273
lastPayloadLength=241
lastEventTimeMillis=1794317080150
samples=23298
ema=873.4737274374
```

`lastFrameLength != lastPayloadLength`，且 `lastFrameEnd == to`。

当前测试结果：

```text
BUILD SUCCESSFUL
6 tests passed
```
