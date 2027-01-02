# Proposal

## Why

新版 `qf-ctp-aeron` 启动门禁在登录后立即发账户查询时，CTP 可能因登录阶段 `ReqQryOrder`/`ReqQryInstrument` 尚未处理完而返回 `rc=-2`（未处理请求超过许可数）；当前实现把这一瞬时流控失败当成最终失败并退出。SimNow 7x24 实测复现。

## What Changes

- `ctp-adapter/src/main.cpp` 启动查询遇到 `rc=-2`/`rc=-3`/`session not ready` 时重新入队，按既有查询间隔重试直至启动超时；真实错误仍 fail-closed。
- 新增 OpenSpec 场景并补回归验证。

## Capabilities

### Modified Capabilities

- `ctp-adapter/event-loop`: 启动查询对瞬时流控错误重试而不立即退出。
