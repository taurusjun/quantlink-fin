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
