# Proposal

## Why

当前所有影子环境和未来正式环境共享 `/etc/quantlink-fin`、`/var/lib/quantlink-fin`、`/var/log/quantlink-fin`、`/opt/quantlink-fin` 等服务路径，ClickHouse 仍使用无环境后缀的 `quantlink_fin`，代码中还存在 `quantlink_fin_shadow` 等默认库名。删除 shadow 数据或配置时可能破坏未来 prod 链路，因此需要按环境做整链路隔离。

## What Changes

- 新增必需的环境标识 `QF_DEPLOY_ENV=shadow|prod`（测试隔离运行使用 `test`），与交易语义 `QF_ENVIRONMENT` 分离。
- 配置、密钥、运行数据、日志、程序安装目录和备份统一按环境根目录隔离。
- PostgreSQL、ClickHouse 按环境使用独立数据库和账号；移除代码中的共享默认库名；外部 Redis 保持只读共享。
- systemd、cron、nginx、脚本按环境命名并显式校验；提供带严格保护的 shadow 删除脚本。
- 增加 Java/C++/脚本静态扫描与 E2E 验证，覆盖启动错配、清理保护和隔离链路检查。

## Capabilities

### New Capabilities

- `environment-isolation`: shadow 与 prod 的部署路径、数据库、ClickHouse、日志、服务、nginx、cron、清理脚本和 E2E 校验必须按部署环境隔离。

## Impact

- Java 公共配置、日志、control-plane、runtime-agent、runtime-runner、telemetry、sim-venue、sim-exchange、indicator-engine。
- C++ ctp-adapter 日志与启动入口。
- deploy 脚本、配置模板、systemd unit、cron、nginx 模板、tools/db、tools/ops、tools/e2e、tools/testing。
- 190 上现有 shadow 配置/数据/日志/安装目录/服务/nginx/数据库迁移。
