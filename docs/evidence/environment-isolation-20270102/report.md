# Shadow / prod 环境隔离落地证据（2027-01-02）

## 结果

- 190 已迁移为 shadow 命名空间：
  - `/etc/quantlink-fin/shadow/`、`/var/lib/quantlink-fin/shadow/`、`/var/log/quantlink-fin/shadow/`、`/opt/quantlink-fin/shadow/`、`/var/backups/quantlink-fin/shadow/`
  - 上述父目录下仅剩 `shadow`，无平铺共享文件/目录。
- PostgreSQL：数据库 `quantlink_fin_shadow`（14 MB）；新角色 `quantlink_shadow` 已创建并完成表/序列/函数授权；TCP 连接校验通过。旧 shadow 备份库 `quantlink_fin_shadow_pre_guosheng_20270102` 保留为备份，清理脚本删除 shadow 时按 `quantlink_fin_shadow*` 一并删除。
- ClickHouse：`clickhouse-server` 已启动；新建 `quantlink_fin_shadow`（7 张表）和 `quantlink_shadow` 用户；旧 `quantlink_fin` 已按迁移前记录（旧数据行数：`account_snapshots:160719`、`gateway_health:160482`、`market_data_ticks:5593258`、`order_events:6446`、`position_snapshots:206942`、`strategy_metrics:1358858`、`trade_events:235`）删除；迁移后已产生新库遥测数据（检查时 `market_data_ticks` 83 行）。
- systemd（仅 shadow 名称，旧单位已停用归档）：
  - `quantlink-fin-shadow-aeron-driver.service` active
  - `quantlink-fin-shadow-control.service` active/enabled
  - `quantlink-fin-shadow-runtime-agent-simnow7x24.service` active
  - `quantlink-fin-shadow-runtime-agent-guosheng.service` active
  - `quantlink-fin-shadow-panel.service` 安装保留（迁移前为 inactive）
- nginx：3 个配置改名为 `quantlink-fin-shadow-*.conf`，root/update 路径指向 shadow，日志写入 `/var/log/quantlink-fin/shadow/nginx/`；`nginx -t` 通过并 reload；`http://127.0.0.1:18443/` 与 `https://127.0.0.1:8443/health` 均 200。
- 业务 smoke：
  - `/api/v1/health` = `UP`
  - `/api/v1/system/status`：`environment=SHADOW`、`controlPlane=UP`、`agentOnline=true`、`orsRunning=true`
  - `/api/v1/execution/contexts`：`ors-simnow7x24-test-7x24` / `TEST-7X24`、`SIMNOW7X24` 为 `RUNNING`，streams 独立
  - health 文件：`TEST-7X24` `loggedIn=true`；`TEST-GUOSHENG` 周末日盘登录失败为 `loggedIn=false`（如预期，交易日窗口仍需复测）
  - 日志 JSONL 含 `deploy_env=shadow`（control-plane、runtime-agent、ctp-adapter）
- E2E：`python3 tools/testing/environment_isolation_e2e.py --env shadow` 通过 41/41（静态扫描、脚本测试、清理保护、控制面/Java runtime-agent/C++ ctp-adapter 启动错配 fail-closed 且不创建 prod 日志/数据、isolated-db test smoke（含 `deploy_env=test` 日志）、live roots/control.env/systemd/health/JSONL/进程/配置与单位/nginx/cron 扫描/PG/CH/清理 dry-run 检查）。

## 迁移中修复

- 发现并修复 `deploy/run-ors-secure.sh` 的 `OUT_DIR` 错指向 `QF_OPT_ROOT/run`，改为 `QF_DATA_ROOT/run`；否则影子 ORS 因权限无法创建运行配置。

## 备份与回滚

- 迁移前配置/密钥/单位/nginx/PG dump/CH metadata/状态：`/root/backups/env-isolation-20270102-123500/`
- 旧单位/nginx/旧 opt 备份归档：`/var/backups/quantlink-fin/shadow/legacy-*`
- 回滚：停止 shadow 单位，按备份恢复 `/etc/quantlink-fin`、旧单位/nginx，并恢复 PG/CH 备份（迁移前旧 CH `quantlink_fin` 数据按设计未保留，仅保留元数据备份）。

## 审查修复补充（2027-01-02）

- Java 主类静态初始化 guard 提前到 Logback 初始化之前，避免错配 LOG_DIR 打开 prod 日志文件；新增 runtime-agent 负向 E2E 校验 prod 日志目录不被创建。
- C++ adapter 在写任何日志前校验 `QF_DEPLOY_ENV=shadow|prod`、`QF_DATA_ROOT` 后缀、`QF_LOG_ROOT`/`QF_LOG_FILE`/`QF_FEE_OUTPUT_DIR` 归属；新增 C++ 负向 E2E 校验 prod 日志/数据路径不被创建。
- 修复 env-file 加载后 `QF_DEPLOY_ENV` 被切换的问题；更新 CI/契约测试数据库名为 `quantlink_fin_test_*`；更新 shadow 示例/脚本 env 描述；清理脚本修复 `--root-prefix /` 绕过、父目录符号链接、单位/脚本/数据库备份清理与 SQL LIKE 转义。
- 190 已部署修复后的 control-plane / runtime-agent / runtime-runner / ctp-adapter 并重启 shadow 服务，在线 E2E 重新通过 41/41。
