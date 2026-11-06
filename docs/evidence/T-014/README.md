# T-014 配置与一键部署 — 阶段证据

- 状态：DOING
- 已完成：deployments 表、GET/POST `/api/v1/deployments`、影子库写入、审计
- 未完成：策略/指标配置 CRUD、Runtime 实际部署/回滚、Web 页面

验证：

```bash
curl -u test_admin:test -H 'Content-Type: application/json' \
  -d '{"strategyId":"TEST-STRAT-OPT-01","version":"v0.1.1","target":"sim-1","mode":"SHADOW"}' \
  http://127.0.0.1:18081/api/v1/deployments
# {"strategyId":"TEST-STRAT-OPT-01","id":4,"status":"SHADOW"}
```
