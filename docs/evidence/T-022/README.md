# T-022 并行验证与对账 — 阶段证据

- 状态：DOING
- `backend/reconciliation` 已实现订单/持仓对账
- 差异类型：MISSING_OURS / MISSING_VENUE / FIELD_MISMATCH
- 3 个测试通过

```bash
./gradlew :backend:reconciliation:test
```

待完成：CTP 实盘成交导入、日报表、切换门禁。
