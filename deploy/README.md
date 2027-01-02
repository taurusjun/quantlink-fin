# quantlink-fin 部署

Repo 是部署的唯一来源。目标主机 checkout 本仓库后运行对应环境的脚本即可，不依赖当前目录或主机上的临时脚本。

## 结构

- `deploy/shadow/deploy.sh`：只部署 shadow（18081 / 18443 / 8443，`/opt|/etc|/var/lib|/var/log|/var/backups/quantlink-fin/shadow`）
- `deploy/prod/deploy.sh`：只部署 prod（18082 / 18444 / 8882，`/opt|/etc|/var/lib|/var/log|/var/backups/quantlink-fin/prod`）
- `deploy/shared/`：环境感知运行脚本（`run-*.sh`、`option-panel-session.sh`、`quantlink-fin-fee-refresh.sh`、`quantlink-fin-trading-start.sh`），由部署脚本安装到 `/opt/quantlink-fin/<env>/deploy/`
- `deploy/qf-env.sh`：环境根目录解析与校验。
- `deploy/shadow/`、`deploy/prod/`：各自独立的 env 模板、nginx、systemd、cron、agent 属性模板。
- `tools/ops/delete-deployment-env.sh`：清理单个环境（默认只允许 shadow）。

## 部署

```bash
# 在目标主机 repo checkout 中执行；首次建议 dry-run
deploy/shadow/deploy.sh --dry-run
deploy/shadow/deploy.sh --web-dist /path/to/web/dist --env-file /path/to/host.inputs

deploy/prod/deploy.sh --dry-run
deploy/prod/deploy.sh --web-dist /path/to/web/dist --env-file /path/to/host.inputs
```

常用选项：`--dry-run`、`--skip-build`、`--web-dist <dir>`、`--artifacts-dir <dir>`、`--env-file <file>`、`--skip-db`、`--host <ssh-target> --repo-dir <dir>`。shadow 另支持 `--secrets-dir <dir>`、`--with-cron`；prod 接受 `--secrets-dir` 但不复制 CTP 密钥（prod 入口只含控制面/前端）。

- 构建：Java 使用 `./gradlew`，前端使用 `pnpm`/`corepack pnpm`；也可用 `--web-dist` 传入已构建产物。
- 主机差异只放 repo 外的 env/inputs 文件和密钥目录，例如 `/etc/quantlink-fin/<env>/deploy.inputs`；部署流程本身全部在 repo。
- `--host <ssh-target> --repo-dir <remote-repo>` 通过 SSH 在远端已有 repo checkout 中执行同一脚本。
- 190 外网安全组只放行部分端口：shadow 入口 `https://101.43.54.190:8443/`，prod 入口 `https://101.43.54.190:8882/`（`18444` HTTP 仅本机/防火墙内验证）。
- prod 首次部署会初始化新的 PostgreSQL/ClickHouse 库、账号和 `admin` 账号；密码只写 `/etc/quantlink-fin/prod/bootstrap-admin.txt`（0600），不复制 shadow 的密钥或业务数据。

## 进程与调度

- 长驻服务由 systemd 管理：`quantlink-fin-<env>-control.service`、shadow 的 aeron-driver/panel/runtime-agent-*。
- 定时任务使用 cron：`deploy/shadow/cron/quantlink-fin-shadow.cron`（安装需显式 `--with-cron`）；不再保留重复的 systemd timer/一次性 unit。
- CTP SDK 可用 `deploy/install-ctp-sdk.sh` 安装到 `QF_INSTALL_ROOT`（默认 `/opt/quantlink-fin/<env>`，需传入环境）。

> 说明：早期文档中“systemd 禁用 / unit 仅历史参考”已过期；当前 shadow 实际使用 systemd 管理长驻进程，cron 只负责定时任务。
