# T-018 交易驾驶舱/期权链 — 阶段证据

- 状态：PASS
- 已接 API：`/api/v1/positions`、`/api/v1/orders`
- 已有页面：驾驶舱指标、持仓、策略状态、期权链、报价 ladder
- 指标中心 `/indicators`：定义/最新值/阈值/数据龄；驾驶舱顶部 6 个指标卡
- 指标 API：`/api/v1/indicators`、`/{id}/history`、`/{id}/values`
- 已加入 ECharts 波动率微笑图（T-018）
- 未完成：真实行情 WebSocket 订阅、组合 Greeks 实时刷新

API 不可用时自动回退 mock，保证视觉基线可离线跑。
