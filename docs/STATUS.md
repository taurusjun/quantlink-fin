# 项目状态

- 日期：2026-11-06
- 当前阶段：**P0 完成，M1 Runtime / 管理面进行中**
- 代码基线：`main`

---

## 1. 已完成

### M0 文档与工程骨架

- 方案、任务分解、测试策略、视觉规范
- Gradle 多模块 / React + MUI / Electron 骨架
- Playwright 视觉基线 12 个
- 影子库与种子数据

### P0 技术验证（PASS）

- SBE schema + Java/C++ codegen + 互操作
- Aeron IPC Java ↔ C++ 双向 100k，p99≈3µs
- 全天 u50 文件统计：25,664,907 行（期权 17,309,485 / 期货 8,355,422）
- Replay → Synthetic → Aeron → SimExchange 端到端
- 影子库 reset/seed/verify

报告：`docs/validation/P0-报告.md`

### M1 Runtime MVP

- RuntimeEngine：行情 → 指标 → 策略 → 意图
- RuntimeAeronService：Aeron 行情进、订单出
- OptionPricing：BS / IV / Parity / Greeks
- Portfolio：持仓 / 现金 / Delta / Vega
- OptionQuotingStrategy：双边报价
- SimpleHedgingStrategy：Delta 对冲
- RiskEngine / OrderManager
- 13 个测试通过

### 管理面基础

- Spring Boot 4.1.2 + Java 25
- 本地账号 + Basic Auth + RBAC
- 影子库查询：instruments/accounts/positions/orders/strategies/audit
- 部署 API、手工交易 API、审计
- 10 个合约/策略/订单种子

---

## 2. 进行中

| 任务 | 状态 | 已完成 | 未完成 |
|---|---|---|---|
| T-014 配置与部署 | DOING | deployments 表/API/审计 | 配置 CRUD、Runtime 实际部署/回滚、Web 页面 |
| T-016 手工交易 | DOING | manual orders API、审计、RBAC | 经 Runtime 风控、Web 页面、全撤/平仓 |
| T-017 Web UI | DOING | 登录/布局/MUI/截图基线 | 真实 API 对接 |
| T-018 驾驶舱 | DOING | mock 页面/截图 | 真实行情/指标/订单 |
| T-019 管理页 | DOING | mock 策略/监控页 | 配置/部署/监控/手工完整表单 |
| T-023 Electron | DOING | 主窗口/preload 骨架 | 多窗口/托盘/快捷键/声音 |

---

## 3. 未开始

| 任务 | 说明 |
|---|---|
| T-015 Telemetry + ClickHouse | 运行态上报、告警、TTL |
| T-020 CTP Adapter | 盛立 CTP 前置/登录/行情/报单/查询 |
| T-021 New ORS Core | 期货+期权路由、账户/持仓/保证金 |
| T-022 并行验证/对账 | 新旧系统对账、切换门禁 |
| T-024 离线缓存 + 更新服务器 | SQLite、electron-updater、190:8443、迁移脚本 |
| T-025 性能/稳定性/试点 | 压测、长稳、影子、小资金 |

---

## 4. 阻塞/外部依赖

- 盛立 CTP 前置地址、BrokerID、InvestorID、AppID/AuthCode、评测/生产模式
- CTP Adapter 外援时间点
- 190 更新服务器防火墙 allowlist CIDR
- ClickHouse 安装（控制机）
- Apple Developer / Windows 代码签名（测试阶段手动放行）

---

## 5. 近期顺序

1. T-015 Telemetry + ClickHouse
2. T-014/T-016 Web 页面与 Runtime 对接
3. T-023 Electron 多窗口/托盘/快捷键
4. T-024 离线缓存 + 更新服务器
5. T-020/T-021 CTP + New ORS（待外部信息）
6. T-022/T-025 对账与试点
