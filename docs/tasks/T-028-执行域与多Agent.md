# T-028 执行域与多 Runtime Agent

- 状态：DOING
- 阶段：M5
- 依赖：T-020 CTP Adapter、T-023 Electron

## 目标

建立账户级执行所有权：Agent、柜台、账户、Aeron 流、租约、部署。

## Phase 0（当前）

- [x] 新增 `runtime_agents`
- [x] 新增 `agent_account_bindings`
- [x] 新增 `agent_leases`
- [x] 新增 `order_routes`
- [x] 新增 `strategy_deployments`
- [x] 回填 SimNow Agent / TEST-001 binding / route
- [x] 新增只读 `GET /api/v1/execution/topology`
- [x] 新增只读执行管理页面
- [x] 交易路由保持现状

## Phase 1

- [x] 订单发布按 route 选择独立 stream
- [x] SBE 增加 targetAgentId / routeId / fencingToken
- [x] ManualOrderPublisher 按 order_routes 动态发布
- [x] Adapter ownership guard（agent/account/fencing token）
- [x] 全撤/TTL 撤单通过 account 路由动态 cancel stream

## Phase 2

- [ ] deployment generation / ack / rollback
- [x] Agent 注册 / Agent 级心跳 API
- [ ] Agent 心跳下发动作
- [ ] drain/cancel/reconcile/release/bind

## Phase 3

- [ ] 多主机 Aeron
- [ ] Agent token / mTLS
- [ ] 对账门禁
- [ ] 顶部账户上下文
