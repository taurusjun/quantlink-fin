# 多 Runtime Agent 与柜台/账号绑定

- 状态：Phase 0 实施中
- 日期：2026-11-07
- 目标：建立执行所有权模型，先只读展示，不改变现有交易路由

## 1. 核心判断

当前缺口不是“多 Agent 页面”，而是执行所有权模型缺失：

```text
Strategy ── deployments.target(字符串) ──> 某个不存在的东西
Venue ── venue_configs(元数据) ──> 没有账户、Agent、Aeron 流
Account ── accounts ──> 没有柜台、Agent
Order ── orders.venue(请求字符串) ──> 没有真实路由
```

## 2. 模型

```text
RuntimeAgent
AgentAccountBinding
AgentLease
OrderRoute
StrategyDeployment
```

### RuntimeAgent

Agent 身份与心跳：

```text
agent_id
hostname
endpoint
agent_version
capabilities
boot_id
status
last_heartbeat
load_json
```

### AgentAccountBinding

核心粒度：

> 一个 Agent 上的一个 Adapter 执行槽 = 一个柜台 + 一个账户 + 一组 Aeron 流 + 一个租约。

```text
binding_id
agent_id
venue_id
account_id
adapter_kind
process_key
status
lease_epoch / fencing_token
order_stream / cancel_stream / update_stream / trade_stream / md_stream
config_hash
```

### AgentLease

```text
lease_id
resource_type = ACCOUNT
resource_id = account_id
agent_id
binding_id
fencing_token
status ACTIVE/EXPIRED/REVOKED
expires_at
```

### OrderRoute

只读路由快照：

```text
account_id → binding_id → agent_id → order/cancel/update/trade streams
```

### StrategyDeployment

```text
strategy_id / version / config_hash
target_binding_id / target_agent_id / account_id
generation
desired_state / actual_state
status / ack_at / rollback_of
```

## 3. 不变量

- 一个账户最多一个 ACTIVE binding
- 一个账户最多一个 ACTIVE lease
- 一条 ACTIVE route 的 order_stream 唯一
- 同一策略同一账户最多一个 ACTIVE deployment
- 没有 ACTIVE binding/lease 的账户禁止下单（Phase 1 生效）
- 迁移账户前必须 drain + 对账

数据库唯一索引只能防两个 ACTIVE，防不住旧进程继续交易，必须叠加 fencing token + Adapter 自检 + 进程隔离。

## 4. 页面信息架构

新增一级菜单：

```text
执行管理
  Agent 列表
  柜台—Agent—账户绑定
  路由诊断
  策略部署矩阵
```

Phase 0 先做只读拓扑页，不改变下单。

顶部选择器最终改为账户上下文：

```text
[执行账户 TEST-001 · SIMNOW · agent-simnow-01 · ONLINE]
```

## 5. 数据表

Phase 0 新增：

- `runtime_agents`
- `agent_account_bindings`
- `agent_leases`
- `order_routes`
- `strategy_deployments`

扩展：

- `accounts.venue_id / investor_id / broker_id`
- `orders.agent_id / route_id / fencing_token / venue_id`

## 6. 分阶段实施

### Phase 0：模型 + 只读拓扑

- 建表
- 回填当前 SimNow Agent / TEST-001 binding / route
- 只读执行管理页面
- 交易路由不变

### Phase 1：流隔离

流区间规划：

```text
1000-1099 行情 MD
2001-2005 Phase 0 遗留执行流
2100-2999 Sim/Test 执行槽位（每个槽位 10 个 stream）
3000-3999 Prod 正式账户执行槽位（每个槽位 10 个 stream）
4000-4999 遥测 / 控制 / 对账
```

每个槽位：

```text
+0 order
+1 cancel
+2 update
+3 trade
+4 health
+5..+9 reserved
```

- 每账户独立 Aeron stream
- OrderRequest 增加 targetAgentId / routeId / fencingToken
- Adapter ownership guard
- 手工单、策略单、全撤按 route 发送

### Phase 2：部署闭环

- generation / config hash
- desired vs actual
- Agent ack / rollback
- drain → cancel → reconcile → release → bind → deploy

### Phase 3：多主机与安全

- Aeron UDP
- 每 Agent token / mTLS
- 对账门禁
- 顶部账户上下文

## 7. 风险

- 同一 InvestorID 多会话登录可能互踢
- 旧 Agent 失联但进程仍活着
- 跨主机不能使用共享 IPC
- client_order_id 并发撞号
- 多 Adapter 行情重复发布
- 柜台查询与 DB 不一致以柜台为准
