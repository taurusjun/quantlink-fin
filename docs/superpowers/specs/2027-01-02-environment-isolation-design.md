# 部署环境隔离设计：shadow / prod

日期：2027-01-02
状态：待批准
范围：quantlink-fin 全部部署链路（配置、密钥、文件数据、Aeron、日志、数据库、ClickHouse、服务、定时任务、脚本、备份）

## 1. 目标与非目标

### 目标

- `shadow`（影子/测试链路）与未来 `prod`（正式链路）在配置、数据、日志、运行状态、数据库和事件流上完全隔离。
- 删除全部 shadow 数据、配置、日志、服务、定时任务和数据库后，prod 链路仍可独立运行，不受任何影响。
- 同一台主机可以同时存在 shadow 与 prod，二者没有共享的可变路径、端口、数据库、ClickHouse 库、服务名或密钥。
- 当 shadow 与 prod 同时存在时，通过明确的环境标识、路径命名和启动校验即可区分；禁止依赖隐式默认值或“当前目录”。
- 外部 Redis 行情缓存作为只读共享依赖保留；fin 不写入 Redis。

### 非目标

- 不迁移旧配置路径/旧数据库名并提供兼容双读（按 P0 原则直接重建）。
- 现在不部署正式 prod，只完成方案设计、shadow 迁移到隔离命名空间、以及防误删/防串环境的校验。
- 不改变交易协议、SBE/Aeron schema、订单/成交业务语义。
- 不改外部 Redis 行情服务的 key 结构或数据；只读使用同一个外部 Redis。

## 2. 现状与问题

当前所有文件和环境都使用不带环境前缀的共享路径：

- 配置/密钥：`/etc/quantlink-fin/`（`control.env`、`panel.env`、`sim-venue.env`、`db-backup.env`、`runtime-agent-*.properties`、`strategies/`、`ctp/`、`secrets/`、`trading_days.txt`）
- 运行数据：`/var/lib/quantlink-fin/`（`aeron`、`archive`、`health`、`fee`、`panel-center`、`run`、`runner-cache`、`sim-venue`、锁文件与状态文件）
- 日志：`/var/log/quantlink-fin/`
- 程序与脚本：`/opt/quantlink-fin/`（`app`、`runtime-agent`、`runtime-runner`、`ctp-adapter`、`aeron-runtime`、`bin`、`tools`、`run`）
- 服务/定时任务：`quantlink-fin-*.service`、`/etc/cron.d/quantlink-fin` 均无环境前缀
- PostgreSQL：当前 shadow 使用 `quantlink_fin_shadow`，但 application.yaml、RunnerDatabase 等代码里有 `quantlink_fin_shadow` 默认值
- ClickHouse：当前 shadow 的 control.env 使用 `QF_CLICKHOUSE_DB=quantlink_fin`，代码默认值也是 `quantlink_fin`，没有 shadow 后缀
- 日志 Logback 默认 `LOG_DIR=/var/log/quantlink-fin`；多处 Java/C++/Shell/Python 硬编码 `/var/lib/quantlink-fin`、`/var/log/quantlink-fin`、`/etc/quantlink-fin`、`/opt/quantlink-fin`
- `QF_ENVIRONMENT=SHADOW` 是交易/订单环境语义，不是部署环境；不能拿它区分 shadow 与 prod

结论：直接删除当前 shadow 的平铺路径会同时破坏未来 prod 共享的配置和目录结构，必须先做物理命名空间隔离。

## 3. 方案比较

### 方案 A（已选）：单主机环境命名空间隔离

所有可变资源按部署环境 `<env>`（`shadow` / `prod`）放入独立根目录和独立命名资源；代码、脚本、systemd、cron 全部显式接收 `QF_DEPLOY_ENV` 并强制校验。

优点：单机即可同时运行，删除 shadow 只影响 `shadow` 根；改动可验证、可审计；不依赖容器/第二台主机。缺点：需清理代码里硬编码路径/默认值，端口和进程名必须显式隔离。

### 方案 B：独立主机/容器栈

shadow 和 prod 使用不同主机或容器栈。隔离最强，但需要额外资源，当前 190 无法同时承载两套。若未来正式环境有独立主机，可在 B 的外层继续复用方案 A 的内部命名规则。

### 方案 C（拒绝）：仅数据库/日志文件名加后缀

继续共享 `/etc/quantlink-fin`、`/var/lib/quantlink-fin`、`/opt/quantlink-fin`，只给 DB/ClickHouse/日志文件名加 shadow 后缀。任一遗漏的缓存、health、archive、密钥或配置都会跨环境，删除 shadow 时风险仍存在，不满足要求。

## 4. 选定方案详细设计

### 4.1 部署环境标识

- 新增必需变量：`QF_DEPLOY_ENV=shadow|prod`。
- 保留 `QF_ENVIRONMENT` 作为交易/订单环境字段（`SHADOW`/`LIVE` 等），二者职责不同，禁止复用。
- 所有服务、脚本和工具必须显式拿到 `QF_DEPLOY_ENV`；缺失或值不是 `shadow`/`prod` 时 fail-closed，不提供默认 `shadow` 给生产。
- 测试夹具可显式设置 `QF_DEPLOY_ENV=test`（或 `shadow`），但生产二进制/部署脚本只接受 `shadow|prod`。

### 4.2 文件系统布局

按环境统一根目录：

```text
/etc/quantlink-fin/<env>/                 配置、密钥、CTP 模板、策略属性、交易日历
  control.env / panel.env / sim-venue.env / db-backup.env
  runtime-agent-*.properties
  ctp/*.cfg.tpl
  secrets/ctp.key / ctp.enc
  strategies/*.properties
  trading_days.txt

/var/lib/quantlink-fin/<env>/             可变运行数据和状态
  aeron/ archive/ health/ fee/ panel-center/ run/ runner-cache/ sim-venue/ deployments/ caches/

/var/log/quantlink-fin/<env>/             全部服务日志、agent/agent-*/ 日志、cron 日志

/opt/quantlink-fin/<env>/                 该环境安装的程序、启动脚本、tools
  app/ runtime-agent/ runtime-runner/ ctp-adapter/ aeron-runtime/ bin/ tools/

/var/backups/quantlink-fin/<env>/         备份输出（数据库/配置/快照）
```

- `QF_CONFIG_ROOT`、`QF_DATA_ROOT`、`QF_LOG_ROOT`、`QF_OPT_ROOT` 由环境文件显式设置或以 `QF_DEPLOY_ENV` 推导；服务启动时校验实际路径包含 `/<env>/`。
- `run-ors-secure` 渲染出的 CTP 配置不再写入 `/opt/quantlink-fin/run`，改为 `/var/lib/quantlink-fin/<env>/run/ors-<name>.cfg`。
- `/opt/quantlink-fin/<env>/` 内的脚本通过自身所在环境根解析其他路径，避免复制脚本后误用另一环境路径。
- 除操作系统公共包、JDK、系统库和只读外部 Redis 之外，不共享可变目录。

### 4.3 数据库与外部依赖

- PostgreSQL：数据库名 `quantlink_fin_<env>`（shadow 沿用 `quantlink_fin_shadow`，prod 为 `quantlink_fin_prod`）；建议每环境独立数据库角色/密码，连接串 `QF_PG_URL` 必需且必须指向对应 `<env>` 数据库。删除 shadow 时只 drop `quantlink_fin_shadow`（及属于 shadow 的备份克隆）。
- ClickHouse：数据库名 `quantlink_fin_<env>`（`quantlink_fin_shadow` / `quantlink_fin_prod`）；使用环境独立账号/密码；`QF_CLICKHOUSE_DB` 必需且必须匹配环境后缀；代码默认值 `quantlink_fin` 删除。当前 190 shadow 的 `quantlink_fin` 数据迁移/重建到 `quantlink_fin_shadow`，确认无数据引用后移除旧库名。
- Redis：外部行情缓存，shadow/prod 共用同一个外部 Redis，作为只读依赖。fin 代码只允许读操作（现有 `RedisSnapshotClient` 为只读路径）；增加测试/扫描禁止 Redis 写命令；不添加环境前缀，不复制外部 Redis 数据。如果未来 fin 需要写 Redis，必须重新评估并引入环境独立实例/前缀。
- 其他外部服务（如 190 上 CTP 前置、Aeron IPC）通过环境目录和配置隔离；不共享 Aeron 目录或本地状态文件。

### 4.4 进程、服务与定时任务

- systemd unit 命名：`quantlink-fin-<env>-<component>.service`，例如 `quantlink-fin-shadow-control.service`、`quantlink-fin-shadow-aeron-driver.service`、`quantlink-fin-shadow-runtime-agent-simnow7x24.service`。单元内 `EnvironmentFile`、`WorkingDirectory`、`ExecStart`、`StandardOutput` 全指向 `/etc/quantlink-fin/<env>/...`、`/var/log/quantlink-fin/<env>/...`、`/opt/quantlink-fin/<env>/...`。
- cron 文件：`/etc/cron.d/quantlink-fin-<env>`；脚本显式传 `--env shadow` 或加载 `/etc/quantlink-fin/<env>/...`，日志重定向到 `/var/log/quantlink-fin/<env>/...`。
- 端口：环境文件中显式定义且不得重叠。shadow 沿用现有 18081/19101-19104/8010-8012 等；prod 使用另一组端口（例如控制面 18082、agent 19201+、archive 8020+，最终在 prod 部署前写入 prod env 文件）；脚本/部署检查端口占用和跨环境冲突。
- 可选加固（推荐）：同机并存时使用独立 OS 用户/组（`quantlink-shadow` / `quantlink-prod`）和对应目录权限；至少保证目录权限按环境分离，避免 shadow 进程能写 prod 目录。若暂不新增 OS 用户，必须在 env 校验和清理脚本中严格限制路径。

### 4.5 启动校验与日志区分

- Java 共享配置新增 `DeployEnvironment`/环境校验器：
  - 校验 `QF_DEPLOY_ENV` 合法；
  - 校验 `QF_PG_URL` 数据库名以 `quantlink_fin_<env>` 结尾；
  - 校验 `QF_CLICKHOUSE_DB` 等于 `quantlink_fin_<env>`；
  - 校验 `LOG_DIR`/数据根所在路径包含 `/<env>/`；
  - 任一不匹配启动失败，不静默回退到 shadow 默认值。
- Logback 配置移除 `/var/log/quantlink-fin` 共享默认；服务通过环境变量 `LOG_DIR=/var/log/quantlink-fin/<env>` 注入；测试日志仍写临时目录。
- JSONL 日志增加 `deploy_env` 字段（`QF_DEPLOY_ENV`），Java `CommonFieldsJsonProvider` 和 C++ `ctp_log` 同构输出；文件路径也按 `/var/log/quantlink-fin/<env>/` 隔离。
- C++ `ctp-adapter` 由 agent 传入环境变量；日志输出路径（stderr 由 agent 捕获到 env 日志目录，或 `QF_LOG_FILE` 指向 env 目录）不得命中共享 `/var/log/quantlink-fin/*.log`。
- Shell/Python 脚本强制 `--env`/`QF_DEPLOY_ENV`，拒绝加载 `/etc/quantlink-fin` 根目录或共享根下的旧平铺文件；缺少参数直接退出。

### 4.6 删除 shadow 的安全流程与验收

提供专用清理脚本（如 `tools/ops/delete-deployment-env.sh`）：

1. 只接受显式 `--env shadow`（prod 默认拒绝，除非显式 `--force-prod` 且二次确认）；所有目标路径必须严格属于 `/etc/quantlink-fin/shadow`、`/var/lib/quantlink-fin/shadow`、`/var/log/quantlink-fin/shadow`、`/opt/quantlink-fin/shadow`、`/var/backups/quantlink-fin/shadow`；任何未带环境后缀的目标立即 abort。
2. 停止并禁用所有 `quantlink-fin-shadow-*` unit、移除 `/etc/cron.d/quantlink-fin-shadow`；终止 shadow agent/ORS 进程。
3. drop PG `quantlink_fin_shadow` 及其 shadow 专属备份库；drop ClickHouse `quantlink_fin_shadow`；不得触碰 `quantlink_fin_prod`。
4. 删除上述 shadow 根目录与 shadow 临时文件；保留外部共享 Redis 和系统公共包。
5. 输出删除清单与 dry-run 模式；dry-run 必须打印逐项路径/库/unit 供人工核对。

验收场景：

- 静态扫描：生产代码/脚本不存在共享 flat 默认路径（`/var/lib/quantlink-fin` 根下直写、`/var/log/quantlink-fin` 根下直写、`QF_CLICKHOUSE_DB` 默认 `quantlink_fin`、`QF_PG_URL` 默认 shadow DB 等），所有默认都要求环境变量。
- 环境校验测试：把 shadow 服务的 DB/CH/LOG 配置改成 prod 值或缺失 `QF_DEPLOY_ENV`，服务必须拒绝启动。
- 清理测试：`delete-deployment-env.sh shadow --dry-run` 只列出 shadow 资源；即使 `prod` 根/目录/DB 存在，执行前检查保证不触碰。
- 生产隔离验收（prod 部署后）：删除 shadow 后 prod `/api/v1/health`、agent/ORS、快照/日志、cron、备份全部正常，prod 数据库/ClickHouse 行数不变。

## 5. 实施边界与迁移

当前 190 只有 shadow，迁移步骤：

1. 先实现环境解析/校验、移除硬编码默认值、Logback/C++日志字段、脚本 `--env` 改造、清理脚本与测试。
2. 停止 190 现有 shadow 服务和 cron；将现有配置/密钥/模板/策略/日历移到 `/etc/quantlink-fin/shadow/`，运行数据和日志移到 `/var/lib/quantlink-fin/shadow/`、`/var/log/quantlink-fin/shadow/`，程序/脚本移到 `/opt/quantlink-fin/shadow/`；更新环境文件、unit、cron 与脚本路径。
3. PG shadow 库继续使用 `quantlink_fin_shadow`（独立角色/密码迁移）；ClickHouse 把当前 shadow 的 `quantlink_fin` 迁移/重建为 `quantlink_fin_shadow`，更新 `QF_CLICKHOUSE_DB` 并清理旧库。
4. 以 `quantlink-fin-shadow-*` unit/cron 启动并验证完整 shadow 链路；移除旧平铺路径和旧名称。
5. 未来 prod 部署按相同目录结构创建 `prod` 资源，禁止复用 shadow 配置/数据/密钥/端口/unit。

### 已确定的实现选择

- `QF_DEPLOY_ENV` 取 `shadow|prod`；部署脚本和 systemd unit 只接受这两个值；测试/隔离 E2E 运行可显式使用 `test`，但强制使用临时根目录和 `quantlink_fin_test_*` 数据库，且不允许出现在部署配置中。
- OS 用户：首版保持同一运行用户 `quantlink`，通过独立环境根目录、745/750 目录权限和启动校验隔离；独立 `quantlink-shadow`/`quantlink-prod` OS 用户作为后续可选加固，不阻塞本次。
- PostgreSQL：每环境独立角色/密码，shadow 使用 `quantlink_shadow`/`quantlink_fin_shadow`，prod 使用 `quantlink_prod`/`quantlink_fin_prod`；应用启动校验 `QF_PG_USER` 与 `QF_PG_URL` 环境后缀匹配。
- ClickHouse：每环境独立库和账号（`quantlink_fin_<env>` / `quantlink_<env>`）；当前 190 的 shadow ClickHouse 遥测认定是可丢弃测试数据，直接按新库名重建 schema 并切换，旧 `quantlink_fin` 在切换验证后删除，不做历史遥测迁移。
- 日志 JSONL 增加 `deploy_env` 字段（`shadow|prod|test`），Java 与 C++ 同构输出；服务文件日志目录继续按 `/var/log/quantlink-fin/<env>/` 隔离。
- 端口：shadow 保留现有端口组；prod 使用独立配置端口组（具体值在 prod env 文件落地时确定），部署前校验与 shadow 不重叠。
- nginx/前端/更新包：纳入隔离范围。shadow 使用 `quantlink-fin-shadow-*.conf`、root `/opt/quantlink-fin/shadow/web`、updates `/opt/quantlink-fin/shadow/updates`、日志 `/var/log/quantlink-fin/shadow/nginx/`、上游指向 shadow 控制面端口；prod 使用 `quantlink-fin-prod-*.conf` 和 `prod` 根。当前 190 已识别的共享消费者包括 `quantlink-fin-panel-local.conf`、`quantlink-fin-update.conf`、`quantlink-fin-update-api.conf`，迁移时改名为 shadow 配置并更新路径/端口。
- 备份：PostgreSQL 集群和 WAL 归档视为共享基础设施依赖；dump 文件、备份脚本、cron 与日志按环境隔离（`/var/backups/quantlink-fin/<env>/`、`/etc/cron.d/quantlink-fin-<env>`）。如需独立 PITR/独立 PostgreSQL 集群，另行升级为独立实例。
- 迁移前扫描并记录 190 上仓库外消费者（nginx、systemd、cron、临时脚本）；目前确认 nginx 三份配置引用 `/opt/quantlink-fin` 与 `127.0.0.1:18081`，迁移时同步更新；`quantlink-ors`/`quantlink-tradebot` 不归本仓库，不动。

## 6. 风险与回滚

- 迁移过程中任何遗漏的硬编码路径可能仍写共享目录；用静态扫描 + 迁移后运行验证 + 删除 shadow 干跑覆盖。
- ClickHouse 旧库 `quantlink_fin` 迁移需要确认表数据量/重建时间；可先建 `quantlink_fin_shadow` 并切换写入，再删除旧库，避免影响当前 shadow 观测。
- 当前 190 现有 systemd 名称与 deploy README 的“禁止 systemd”历史说明不一致，迁移时按 190 实际运行单元处理，不改变实际服务管理方式。
- 本设计不删除现有 shadow；删除动作单独在迁移验证后执行并保留干跑/备份。

## 7. 测试策略（单元 + E2E）

### 7.1 单元/契约测试

- `DeployEnvironmentTest`（Java）：`QF_DEPLOY_ENV` 缺失/非法、shadow/prod 根路径推导、PostgreSQL/ClickHouse/LOG_DIR 后缀校验、跨环境 mismatch 拒绝；测试 profile 使用显式 `test` 临时根目录。
- `CommonFieldsJsonProvider` / `ctp_log` 测试：JSONL 输出 `deploy_env=shadow|prod`，且日志测试互不污染。
- `delete-deployment-env` 路径/数据库/unit 目标校验测试：拒绝 prod、拒绝未带环境后缀的路径/库名/unit。
- 静态扫描测试：生产代码/配置模板中禁止出现共享 flat 默认路径和裸 `quantlink_fin` / `quantlink_fin_shadow` 默认连接串。

### 7.2 E2E 测试（190，独立脚本 `tools/testing/environment_isolation_e2e.py`）

1. **Shadow 布局/活跃链路检查**：扫描 190 活跃 systemd unit、进程 cmdline、环境文件、nginx 配置、cron/脚本；断言所有配置/数据/日志/程序路径位于 shadow 根，PG 库为 `quantlink_fin_shadow`、ClickHouse 库为 `quantlink_fin_shadow`，无平铺路径引用；`/api/v1/health` 200，活跃 agent/ORS 状态正常，日志落在 `/var/log/quantlink-fin/shadow/` 且含 `deploy_env=shadow`。
2. **启动错配 fail-closed 测试**：用临时端口/临时根目录启动 control-plane 测试实例，分别注入缺失 `QF_DEPLOY_ENV`、`QF_DEPLOY_ENV=shadow` + prod PG/CH 库、shadow 配置 + prod 日志根；断言进程非 0 退出并打印明确校验错误，且不创建/修改任何 prod 资源。
3. **独立 test E2E 兼容性**：更新后的 `tools/e2e/isolated-db.sh` 以 `QF_DEPLOY_ENV=test`、临时根目录、`quantlink_fin_test_*` 临时 PG/CH 库启动控制面（端口 18082），运行现有只读 smoke；断言不触碰 `/etc|/var|/opt/quantlink-fin/shadow` 或 prod 路径，日志输出 `deploy_env=test`。
4. **清理脚本保护/干跑 E2E**：创建临时 prod 根哨兵文件和临时沙箱根（`--root-prefix`）；运行 `delete-deployment-env.sh shadow --dry-run`，断言目标清单只包含 shadow 根/库/unit/cron；再对沙箱根执行文件清理，断言 shadow 沙箱删除、prod 哨兵和共享外部 Redis 配置保持不变；对真实 190 只执行 dry-run，不删除正在运行的 shadow。
5. **反向保护测试**：`delete-deployment-env.sh prod` 默认拒绝；若脚本收到任何不以 `/shadow` 结尾的路径、任何非 `_shadow` 库名、任何非 shadow unit/cron 名，必须在执行任何删除前 abort。
6. **迁移后 shadow 全链路回归**：迁移到 `<shadow>` 根并改名 unit/cron/nginx 后，执行 `environment_isolation_e2e.py`，并复用现有只读 API/UI smoke（`/api/v1/health`、markets/accounts/positions/agents/ORS inventory）；断言原有业务链路正常且日志/数据全部落在 shadow 根。
7. **Prod 存在时的删除验收**：未来 prod 部署后，先记录 prod health/数据行数/日志，再在用户批准下执行 shadow 删除；删除后 prod `/api/v1/health`、agent/ORS、cron、nginx、日志和数据库/ClickHouse 数据完全正常，shadow 根/库/unit/cron 全部消失。

