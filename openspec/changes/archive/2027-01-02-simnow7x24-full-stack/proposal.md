# Proposal

## Why

SimNow7x24 需要作为可选测试源完整接入，但控制面账号/持仓/委托/成交快照消费者只订阅固定旧流，无法接收新 venue 的独立快照流；仓库也缺少与新账户/Agent/ORS/streams 对应的配置与部署说明。

## What Changes

- Control-plane AccountSnapshotConsumer、PositionSnapshotConsumer、CtpSnapshotConsumer 订阅 `SIMNOW7X24` 独立快照流 `2019/2020/2021/2022`。
- 仓库新增 SimNow7x24 完整配置 seed/示例与部署映射说明（venue `SIMNOW7X24`、account `TEST-7X24`、agent `agent-simnow7x24-01`、ORS `ors-simnow7x24-test-7x24`、streams `1120/2130-2133/2019-2022/4130`）。
- 约束：SimNow 与 SimNow7x24 共享同一 CTP 测试账户，二者只能有一个运行。

## Capabilities

### Modified Capabilities

- `venue-identity/simnow7x24`: 定义完整可选测试源配置与互斥约束。
