# SimNow7x24 完整配置与回归验证 (2027-01-02)

## 配置落地（190）

- venue：`SIMNOW7X24` / `SimNow7x24` / CTP / `tcp://182.254.243.31:40001` / `tcp://182.254.243.31:40011` / BrokerID `9999` / InvestorID `142266`。
- account：`TEST-7X24`（`SimNow7x24 测试账户`），复制 TEST-001 的费率/保证金/风控限额/手簿配置；账户排他绑定。
- RuntimeAgent：`agent-simnow7x24-01`（`SimNow7x24 CTP Agent`），配置 `/etc/quantlink-fin/runtime-agent-simnow7x24.properties`，端口 `19104`。
- ORS：`ors-simnow7x24-test-7x24`，独立 streams：MD `1120`、order `2130`、cancel `2131`、update `2132`、trade `2133`、position `2019`、account `2020`、order snapshot `2021`、trade snapshot `2022`、session `4130`。
- CTP 模板：`/etc/quantlink-fin/ctp/ors_server_simnow7x24.cfg.tpl`（`40001/40011`）；原 `/etc/quantlink-fin/ctp/ors_server_simnow.cfg.tpl` 已恢复为 `30001/30012`。
- 备份：`/root/backups/simnow7x24-full-20270102-193637`、`/root/backups/qf-ctp-aeron-20270102-193808`、`/root/backups/redeploy-control-plane-20270102-195210`。
- 互斥：当前仅 `SIMNOW7X24` 运行；`SIMNOW` Agent/ORS 已停止（DB `ors-simnow-test-001=STOPPED`、`agent-simnow-01=OFFLINE`），无旧进程。

## 代码修复

- `ctp-adapter/src/main.cpp`：启动查询对 `rc=-2`/`rc=-3`/`session not ready` 重试，仍受 `QF_STARTUP_QUERY_TIMEOUT_MS` fail-closed；提交 PR #28。
- control-plane `AccountSnapshotConsumer` / `PositionSnapshotConsumer` / `CtpSnapshotConsumer` 增加 `SIMNOW7X24` 快照流 `2019/2020/2021/2022` 订阅；`AeronStreams` 增加对应常量。
- `tools/db/migrate-t072-simnow7x24.sql` + `deploy/runtime-agent-simnow7x24.properties.example` + `AGENTS.md` 映射补充。

## 验证结果

- `ors-simnow7x24-test-7x24`：`RUNNING` / `LOGGED_IN`；健康文件 `loggedIn=true`，`lastAccountQuery`/`lastPositionQuery` 已更新；`startup queries ready` 已出现（首次账户查询 `ReqQryTradingAccount rc=-2` 后重试成功）。
- API：`/api/v1/health` 200；`/api/v1/exchanges` 返回 `SIMNOW7X24` enabled/configured 且前置为 `40001/40011`；`/api/v1/execution/contexts` 返回 `ors-simnow7x24-test-7x24` RUNNING 及独立 streams；`/api/v1/accounts/config` 中 `TEST-7X24` 余额/可用/保证金已由 7x24 账户快照更新；`/api/v1/positions` 返回 `TEST-7X24` `ag2706` long 14。
- 快照落库：`ctp_order_snapshots` 有 `TEST-7X24` 记录；订单/持仓/账户消费者重启后已收到新流数据。
- 订单链路冒烟：`POST /api/v1/manual/orders` 提交 `TEST-7X24` / `ag2706` S CLOSE_YESTERDAY 1@12000，返回 `aeronPublished=true`，控制面日志记录状态 `OPEN(ACCEPTED) → NEW → CANCELED`，未成交；后续 `cancel` 返回已终态。7x24 订单未成交（非交易时段/该环境行为），验证了请求发布、回报与状态落库链路。
- 市场数据：`/api/v1/market/ticks?counterpartyId=SIMNOW7X24&exchange=SHFE&instrumentId=au2702` 可返回 scoped tick（当前为历史 / 非新鲜，`marketFresh=false`）；7x24 MD 在本时点没有新鲜推送，策略 OPEN 仍应被新鲜度门禁拦截。
- 自动化回归：control-plane `:backend:control-plane:test` + `bootJar` 通过；C++ `ctp_reactive_test`、`ctp_log_test`、`ctp_config_test` 通过；迁移脚本已在 190 执行成功（幂等）。

## 未完成 / 注意

- SimNow7x24 与 SimNow 共用同一 CTP 账号，不能并行运行；切换时必须先停另一个 Agent/ORS。
- 7x24 环境不提供结算；Guosheng 仍需交易日窗口激活验证。
- 7x24 当前 MD tick 不新鲜，策略级 OPEN 回归需在有新鲜行情的窗口执行；本次完成连接、查询、快照、下单/回报/撤单链路回归。
