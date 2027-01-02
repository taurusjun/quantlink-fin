# Design

## Context

190 已部署 SimNow7x24 独立账户、Agent、ORS 和 ARM 流；CTP adapter 使用显式 `--session-stream 4130` 等参数。控制面旧快照消费者硬编码订阅 SIMNOW/SIMGUOSHENG/SIMVENUE 流，导致新账户的快照未落库。

## Decisions

- 在 `AeronStreams` 增加 SimNow7x24 快照流常量，并在现有三个 snapshot consumer 增加订阅与轮询。
- 流分配：MD 1120，order/cancel/update/trade 2130–2133，position 2019，account 2020，order snapshot 2021，trade snapshot 2022，session 4130。
- `TEST-001` 与 `TEST-7X24` 是独立内部账户，但底层同一 SimNow investor；AGENTS 规定二者只能有一个运行。

## Risks / Trade-offs

- 新增快照流为静态常量订阅；后续新增柜台继续扩展时需改为按数据库流配置动态订阅（当前与既有模式一致）。
