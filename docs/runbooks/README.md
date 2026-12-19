# 运行手册（runbooks）

在某台机器上要**执行**的操作步骤都放在这个目录：部署、迁移、跳板、交接、验证清单。
设计与原理放 `docs/architecture/`，测试结论与证据放 `docs/evidence/`、`docs/validation/`。

命名：`<组件>-<机器>-<用途>.md`，例如 `option-panel-pc117-deployment.md`；
只针对一台机器的通用操作写 `<用途>-<机器>.md`，例如 `jump-host-243.md`。
密码、token、密钥一律不写进这里，只写它们存放的位置。

**部署配置**（目录、配置文件、定时任务、端口、迁移）集中在
[deployment-config.md](deployment-config.md)；各 runbook 只写步骤，配置以它为准。

## 机器

| 机器 | 地址 | 角色 |
|---|---|---|
| pc117 | `10.21.79.117`（Windows） | 开发机；能访问内网行情（Redis + 行情服务），面板实盘测试 |
| 243 | Windows Server 2025 | 跳板、调试用控制面 + PG |
| 190 | `101.43.54.190`（Linux） | 生产；CTP adapter + Aeron，ClickHouse 只监听本机 |

## 按机器

| 机器 | 文档 |
|---|---|
| pc117 | [option-panel-pc117-deployment.md](option-panel-pc117-deployment.md) 面板升级到报价中枢并接实盘 |
| pc117 | [option-panel-environments.md](option-panel-environments.md) 面板环境、便携 PG、本机启动顺序 |
| 243 | [control-plane-243.md](control-plane-243.md) 在 243 上跑控制面调试面板 |
| 243 | [jump-host-243.md](jump-host-243.md) 把 243 配成 SSH 跳板 |
| 243 → 190 | [190-handoff-for-243-agent.md](190-handoff-for-243-agent.md) 在 243 上接手、部署到 190 |
| 190 | [option-panel-190-deployment.md](option-panel-190-deployment.md) 面板在 190 上用 Aeron 行情 |
| 190 | [clickhouse-access.md](clickhouse-access.md) ClickHouse 访问方式 |

## 按主题

| 文档 | 内容 |
|---|---|
| [option-panel-expiry-data.md](option-panel-expiry-data.md) | 期权到期日数据来源与定时任务 |
| [next-trading-day-validation.md](next-trading-day-validation.md) | 下一交易日验证清单 |
| [sim-venue.md](sim-venue.md) | SimVenue 运行 |
| [vol-desk-e2e.md](vol-desk-e2e.md) | 波动率交易台本地端到端复现 |
