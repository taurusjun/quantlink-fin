# Shadow DB seed

实际文件（2026-11-11 核对）：

| 文件 | 内容 |
|---|---|
| `shadow-seed.sql` | 主种子：用户、账户、合约、策略、订单、持仓、指标、审计 |
| `viewer_trader_accounts.sql` | 权限夹具：`test_viewer` / `test_trader` / `test_risk` 的账户授权，用于 403 与账户范围用例 |

早期计划里的 `users.sql`、`instruments.sql`、`option_chain.sql`、`strategies.sql`、
`accounts.sql`、`orders.sql`、`positions.sql` 分表文件**不存在**，全部内容都在
`shadow-seed.sql` 里。

规则：

- 所有测试数据使用 `test_` / `TEST-` 前缀
- 通过 `tools/db/reset-shadow.sh` 重置，或
  `tools/testing/prepare-contract-db.sh qf_it_config_shadow` 建契约库
- 不得连接 `quantlink_fin` 开发库或生产库
- `viewer_trader_accounts.sql` 是幂等的，可重复执行

用法：

```bash
psql -d qf_it_config_shadow -f tests/seed/shadow-seed.sql
psql -d qf_it_config_shadow -f tests/seed/viewer_trader_accounts.sql
```

`shadow-seed.sql` 的账户使用 `SIMVENUE-001`（SimLocal 已退役，不再有 `SIMLOCAL-001`）。
