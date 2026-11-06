# 项目状态

- 日期：2026-11-06
- 当前阶段：**P0 PASS；M1 Runtime / 管理面 / 模拟 CTP 已打通；实盘 CTP 待交易时段**
- 代码基线：`main`

---

## 1. 已完成 / 可运行

### P0（PASS）

- SBE Java/C++、Aeron 100k 双向、p99≈3µs
- 全天 u50 25,664,907 行统计
- Replay → Synthetic → Aeron → SimExchange 端到端
- 影子库 reset/seed/verify

报告：`docs/validation/P0-报告.md`

### M1 Runtime

- RuntimeEngine / RuntimeAeronService
- 期权定价、IV、Greeks、Portfolio
- OptionQuoting / SimpleHedging
- RiskEngine / OrderManager
- 13 tests

### ORS Core（模拟）

- InstrumentRegistry：期货/期权/期权链
- 多交易所 Adapter 路由（SHFE/CFFEX）
- AccountLedger：现金/保证金/手续费/持仓/PnL
- OrsAeronGateway：MD + OrderRequest → OrderUpdate/Trade
- 5 tests
- 100k 路由 ≈ 1.0M orders/s（本地内存）

### CTP Adapter（模拟）

- 复用 quantlink-trading `ors_server.cfg` 键
- 配置解析 + 秘钥脱敏
- 登录/订阅/下单/撤单/资金/持仓模拟
- `tools/run_ctp_sim.sh`

### 管理面

- Spring Boot 4.1.2 + Java 25
- Basic Auth + RBAC
- instruments/accounts/positions/orders/strategies/audit
- 策略 CRUD、部署、手工单、可选 Aeron 桥
- Telemetry WebSocket `/ws/telemetry` + 阈值告警
- 45 个后端测试通过
- CTP 实盘代码已在 190 用 CTP SDK 编译通过（非交易时间未登录）

### 数据/监控

- 190 ClickHouse 26.10.3.7
- 7 张表，TTL 366 天
- Java ClickHouse HTTP sink
- 更新服务器 190:8443（本机可用，云安全组未放行）

### Web / Electron

- React + MUI：登录、驾驶舱、期权链、订单、手工交易、策略、监控
- 真实 API + mock 回退
- 14 个 Playwright 视觉基线
- Electron：单实例、多窗口、托盘、快捷键、窗口状态、通知
- 更新检查（`QF_UPDATE_URL`）+ 发布脚本

---

## 2. 进行中

| 任务 | 状态 | 已完成 | 未完成 |
|---|---|---|---|
| T-014 配置/部署 | DOING | 策略 CRUD、部署 API、审计 | Runtime 实际部署/回滚、Web 表单 |
| T-015 Telemetry | DOING | CH 表、SDK、WS、告警 | Runtime 自动上报、监控页曲线 |
| T-016 手工交易 | DOING | API、审计、RBAC、Aeron 桥 | 经 Runtime 风控、Web 页面、全撤/平仓 |
| T-018 驾驶舱 | DONE | 持仓/订单 API、ECharts 波动率图 | 实时行情可后续增强 |
| T-019 管理页 | DOING | 策略/监控 API | 配置/部署/手工表单、审计页 |
| T-020 CTP Adapter | DOING | 模拟模式、配置、实盘 SPI 已编译 | 交易时段登录/报单、Aeron/SBE |
| T-022 对账 | DOING | 订单/持仓对账、3 tests | CTP 数据导入、报表、门禁 |
| T-023 Electron | DOING | 多窗口/托盘/快捷键/通知 | 打包、桌面截图、自动更新 |
| T-024 更新服务器 | DOING | 8443/nginx/自签证书/脚本/发布验证/客户端检查 | 云安全组放行、自动下载安装 |
| T-025 性能/稳定性 | DOING | 45 tests、ORS 吞吐、Aeron 延迟 | 长稳、全天压力、CTP 评测 |

---

## 3. 阻塞/需要确认

1. **云安全组 8443**：190 本机 nginx 已监听，外部 `nc` 超时；需在云控制台放行。
2. **CTP 实盘联调**：非交易时间无法登录；需交易时段用现有 `ors_server.cfg` 验证。
3. **CTP Adapter 正式实现**：需要 Linux CTP SDK 编译 + SPI 回调；模拟模式已可用。
4. **打包/签名**：测试阶段手动放行；正式签名后续。

---

## 4. 下一步

1. 交易时段：CTP 登录/行情/1 手报撤/查询
2. CTP Adapter 接入 Aeron+SBE
3. T-014/T-016 Web 表单与 Runtime 闭环
4. T-023 Electron 打包 + 桌面截图
5. T-024 云安全组放行 + electron-updater
6. T-025 长稳/全天回放/试点
