# environment-isolation Specification

## Purpose
定义 quantlink-fin 部署环境隔离的必需行为，确保 shadow 与 prod 在配置、数据、日志、数据库、服务、nginx、cron 和清理操作上互不影响。

## Requirements

### Requirement: Deployment environment identity SHALL be explicit and fail closed

服务、脚本和工具 MUST 读取 `QF_DEPLOY_ENV`，合法值 MUST 为 `shadow` 或 `prod`；测试隔离运行可显式使用 `test`，但 MUST 限于临时根目录与 `quantlink_fin_test_*` 数据库。缺失、非法或不匹配的配置 MUST 导致启动或执行失败，不得回退默认 shadow 路径或库名。

#### Scenario: Missing environment variable

- **WHEN** 服务启动时没有设置 `QF_DEPLOY_ENV`
- **THEN** 进程 MUST 以非零退出码失败并输出明确错误，且不得写入共享路径或数据库

#### Scenario: Cross-environment database mismatch

- **WHEN** `QF_DEPLOY_ENV=shadow` 但 PostgreSQL 或 ClickHouse 目标为 prod 库
- **THEN** 服务 MUST 在连接或写入前拒绝启动

### Requirement: All mutable resources SHALL be isolated by environment root

配置、密钥、运行数据、日志、程序和备份 MUST 分别落在 `/etc|/var/lib|/var/log|/opt|/var/backups/quantlink-fin/<env>/` 下；systemd unit、cron 文件和 nginx 配置 MUST 带 `quantlink-fin-<env>-` 命名；脚本 MUST 显式加载对应环境文件，MUST NOT 使用共享平铺路径默认值。

#### Scenario: Shadow and prod coexist

- **WHEN** 同一主机同时存在 shadow 与 prod 目录、数据库、服务或 nginx 配置
- **THEN** shadow 配置、Aeron 目录、健康文件、日志、备份、端口和 unit 不得指向 prod 资源

### Requirement: External Redis SHALL remain read-only shared dependency

quantlink-fin MUST 只读取共享外部 Redis 行情缓存，MUST NOT 写入 Redis，也 MUST NOT 依赖 shadow 专属 key 前缀。

#### Scenario: Shared Redis quote read

- **WHEN** shadow 或 prod 服务启动并读取行情缓存
- **THEN** 两者可以读取同一外部 Redis，且 fin 代码不执行写命令

### Requirement: Shadow deletion SHALL be guarded by strict namespace checks

清理脚本 MUST 默认仅允许删除 `shadow`，MUST 在执行任何删除前校验所有路径、数据库、unit 和 cron 名称带 shadow 环境标识；任意目标校验失败 MUST abort。`prod` 删除 MUST 默认拒绝并要求显式确认。

#### Scenario: Guard aborts on mismatched target

- **WHEN** 清理脚本收到不以 `/shadow/` 结尾的路径或不以 `_shadow` 结尾的数据库名
- **THEN** 脚本 MUST 在删除任何资源前退出失败

### Requirement: Environment isolation SHALL be verified by static and E2E tests

项目 MUST 提供静态扫描与 E2E 测试，覆盖活跃链路路径扫描、启动错配 fail-closed、isolated-db 测试环境兼容、prod 哨兵与沙箱删除、迁移后 shadow 全链路回归，以及未来 prod 存在后的删除验收脚本。

#### Scenario: E2E fail-closed and cleanup safety

- **WHEN** 执行 `tools/testing/environment_isolation_e2e.py --env shadow`
- **THEN** 缺失/错配环境启动测试必须失败，prod 哨兵与沙箱删除检查必须通过，真实 shadow 不得被删除
