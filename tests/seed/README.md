# Shadow DB seed

计划文件：

- `users.sql`
- `instruments.sql`
- `option_chain.sql`
- `strategies.sql`
- `accounts.sql`
- `orders.sql`
- `positions.sql`

规则：

- 所有测试数据使用 `test_` / `TEST-` 前缀
- 通过 `tools/db/reset-shadow.sh` 重置
- 不得连接 `quantlink_fin` 开发库或生产库
