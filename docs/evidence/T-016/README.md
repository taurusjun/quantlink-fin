# T-016 手工交易与审计 — 阶段证据

- 状态：DOING
- 已完成：POST `/api/v1/manual/orders`、写入 orders(source=manual)、审计、RBAC
- 已完成：`ManualOrderPublisher` 经 Aeron 发送到 ORS Gateway，测试成交并更新持仓
- 已完成：Web 手工交易页、可选 Aeron 桥
- 已完成：`POST /api/v1/manual/orders/cancel-all` + Web 全撤按钮
- 未完成：经 Runtime 预先风控

验证：

```bash
curl -u test_trader:test -H 'Content-Type: application/json' \
  -d '{"accountId":"TEST-001","instrumentId":"au2612","side":"B","price":918.42,"qty":1}' \
  http://127.0.0.1:18081/api/v1/manual/orders
# {"clientOrderId":900000005,"status":"NEW","source":"manual"}

curl -o /dev/null -w '%{http_code}' -u test_viewer:test ... 
# 403
```
