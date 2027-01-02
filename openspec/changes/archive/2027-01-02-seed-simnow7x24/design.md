# Design

## Context

`venue_configs` 同时承载实际柜台和可选测试源的展示配置；`SIMNOW7X24` 在 190 已按相同字段配置。

## Decisions

- 使用独立的 seed INSERT，仅在冲突时忽略，避免改动现有 SIMNOW/SIMGUOSHENG/SIMVENUE 的既有 seed 字段。
- 前置地址使用 SimNow 7x24 官方地址 `tcp://182.254.243.31:40001` 和 `tcp://182.254.243.31:40011`。

## Risks / Trade-offs

- 仅 seed 柜台配置，不包含账户/Agent/ORS；实际使用仍需另行配置独立账户与 stream。
