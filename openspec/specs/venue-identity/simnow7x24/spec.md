# venue-identity/simnow7x24 Specification

## Purpose
TBD - created by archiving change seed-simnow7x24. Update Purpose after archive.

## Requirements

### Requirement: 影子库保留 SimNow 7x24 可选测试源
影子库 schema seed SHALL 创建可选的 `SIMNOW7X24` 柜台配置，名称为 `SimNow7x24`，类型 `CTP`，启用，交易前置 `tcp://182.254.243.31:40001`，行情前置 `tcp://182.254.243.31:40011`，BrokerID `9999`，InvestorID `142266`，排序 `25`；冲突时保持幂等。

#### Scenario: 新影子库初始化
- **WHEN** 对全新影子库执行 `tools/db/schema-shadow.sql`
- **THEN** `venue_configs` 包含 `SIMNOW7X24` 行，字段为上述配置，且不影响现有三个柜台配置

#### Scenario: 重复执行 seed
- **WHEN** 已存在 `SIMNOW7X24` 时再次执行 seed
- **THEN** 不报唯一键错误，保留幂等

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
