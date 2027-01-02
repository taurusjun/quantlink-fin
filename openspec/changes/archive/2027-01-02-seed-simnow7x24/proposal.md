# Proposal

## Why

190 已新增 SimNow 7x24 可选测试源配置 `SIMNOW7X24`，但仓库影子库 seed 只有 `SIMVENUE`/`SIMNOW`/`SIMGUOSHENG`；重建数据库后会丢失该可选配置。

## What Changes

- 在 `tools/db/schema-shadow.sql` 新增 `SIMNOW7X24`（名称 `SimNow7x24`）可选柜台配置：CTP、`40001/40011` 前置、BrokerID `9999`、InvestorID `142266`、排序 `25`。
- 不新增账户、Agent、ORS 或 stream 分配；不改控制面逻辑和数据库 schema。

## Capabilities

### New Capabilities

- `venue-identity/simnow7x24`: 影子库 seed 保留 SimNow 7x24 可选测试源柜台配置。

## Impact

- 仅修改 `tools/db/schema-shadow.sql` 及本 OpenSpec 变更文档。
