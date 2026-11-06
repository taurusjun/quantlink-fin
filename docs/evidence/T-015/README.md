# T-015 Telemetry 与监控 — 阶段证据

- 日期：2026-11-06
- 状态：DOING（ClickHouse + SDK 完成；WebSocket/告警待补）

## ClickHouse

- 190 已安装 ClickHouse 26.10.3.7
- 服务 active，监听 127.0.0.1:8123
- 数据库：`quantlink_fin`
- 7 张表，全部 TTL 366 天

```text
account_snapshots
gateway_health
market_data_ticks
order_events
position_snapshots
strategy_metrics
trade_events
```

## SDK

- `backend/telemetry`
- `ClickHouseTelemetrySink`：HTTP JSONEachRow，无 JDBC 依赖
- 事件：行情/订单/成交/策略指标/网关健康/资金/持仓
- 单元测试通过

## 验证

```bash
./gradlew :backend:telemetry:test
```

## 待完成

- WebSocket 推送
- 告警规则/恢复
- Runtime 实际接入
- 监控页面
