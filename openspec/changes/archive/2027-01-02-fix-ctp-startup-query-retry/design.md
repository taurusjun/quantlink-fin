# Design

## Context

`AsyncQueryScheduler` 对查询有 1100ms 间隔限制；登录回调同时发送 `ReqSettlementInfoConfirm`、逐合约 `ReqQryInstrument` 和一次 `ReqQryOrder`。启动查询在约 0.9s 后发送 `ReqQryTradingAccount`，CTP 返回 `rc=-2`。回调经高优事件处理后把启动标记为失败，主循环退出。

## Decisions

- 仅将明确的瞬时错误（`rc=-2`、`rc=-3`、`session not ready`）在 `startupActive` 期间重新入队；仍受 `QF_STARTUP_QUERY_TIMEOUT_MS` 截止时间和真实错误 fail-closed 约束。
- 不改 CTP 查询频率限制，不改启动查询顺序。

## Risks / Trade-offs

- 持续瞬时错误会重试到启动超时后 fail-closed；不会无限重试。
