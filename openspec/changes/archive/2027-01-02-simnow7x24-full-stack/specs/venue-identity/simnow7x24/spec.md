# Spec Delta

## ADDED Requirements

### Requirement: SimNow7x24 完整可选测试源
系统 SHALL 提供与 SimNow 隔离但同级的可测试源配置：venue `SIMNOW7X24`、account `TEST-7X24`、agent `agent-simnow7x24-01`、ORS `ors-simnow7x24-test-7x24`，使用前置 `tcp://182.254.243.31:40001/40011` 与独立 Aeron streams：MD `1120`、order `2130`、cancel `2131`、update `2132`、trade `2133`、position `2019`、account `2020`、order snapshot `2021`、trade snapshot `2022`、session `4130`。控制面 SHALL 订阅并落库其账户/持仓/委托/成交快照。

#### Scenario: 查询与快照
- **WHEN** `ors-simnow7x24-test-7x24` 登录并发布账户/持仓/委托/成交快照
- **THEN** 控制面 `TEST-7X24` 账户余额/持仓与 CTP 返回一致，且不出现在 `TEST-001` 账户下

### Requirement: SimNow 与 SimNow7x24 互斥运行
由于两个 venue 共用同一 SimNow CTP 测试账户凭证，系统 MUST NOT 同时运行 `SIMNOW` 与 `SIMNOW7X24` 的 Agent/ORS；任一时点最多一个处于 `RUNNING`。

#### Scenario: 切换测试源
- **WHEN** 运维选择使用 SimNow7x24 测试源
- **THEN** 先停止 SimNow Agent/ORS，再启动 SimNow7x24 Agent/ORS；反之亦然
