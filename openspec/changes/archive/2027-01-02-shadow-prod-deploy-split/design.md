# Design

## Context

现状 `deploy/` 有 65 个文件，混有历史 systemd unit/timer、cron、Windows/pc117 脚本、旧 YAML 配置和过时文档；190 实际运行 5 个 shadow systemd 服务，其中 aeron-driver/panel unit 不在 repo 内；没有 prod 部署。方案来源：`~/.opencode/plan/2027-01-02-shadow-prod-deploy-split.md`。

## Goals / Non-Goals

**Goals:**
- repo 是唯一部署来源：`deploy/shadow/deploy.sh`、`deploy/prod/deploy.sh` 可重复、幂等、支持 `--dry-run`，拒绝跨环境操作。
- shadow 与 prod 的目录、端口、DB/ClickHouse、systemd、nginx、前端、cron 完全分离。
- 登录页和主壳清晰区分 `测试环境 · SHADOW` / `正式环境 · PROD`。
- UI 改动有确定性截图测试、更新后的 baseline 和评审证据。

**Non-Goals:**
- 不部署 prod 真实交易 Agent/ORS/CTP 链路；不复制 shadow 密钥/策略/业务数据到 prod。
- 不做页面内 shadow/prod 切换按钮；环境由各自入口和服务端配置固定。
- 不改现有交易协议、Aeron/SBE schema 和 `QF_ENVIRONMENT` 语义。

## Decisions

- 保留共享运行脚本在 `deploy/`（或 `deploy/shared/`）并由部署脚本复制到 `/opt/quantlink-fin/<env>/deploy/`；环境专属模板放入 `deploy/shadow/`、`deploy/prod/`。
- 端口：shadow 18081/18443/8443；prod 18082/18444/8882。
- Deploy scripts：从自身目录定位 repo；支持 `--dry-run`、`--skip-build`、`--web-dist`、`--artifacts-dir`、`--env-file`、`--secrets-dir`、`--host`/`--repo-dir`；仅 root/sudo 可执行；主机差异只从外部 env/inputs 与密钥目录读取。
- prod 初始管理员账号 `admin`，随机密码只写 `/etc/quantlink-fin/prod/bootstrap-admin.txt`（0600）；DB 从 baseline schema+migrations 新建，admin 以 bcrypt hash 写入 users。
- 前端启动时读取 `/api/v1/health` 的 `deployEnv`；加载中/失败显示未知，不默认 shadow；同时写入 `data-deploy-env` 与页面标题前缀。
- 截图测试对 `/api/v1/health`、`/api/v1/system/status` 做确定性 mock；既有 `m0-skeleton` 基线因顶栏/登录变化使用 `pnpm visual:update` 更新并人工评审。

## Risks / Trade-offs

- 重新渲染 nginx/unit 可能影响现有 shadow 访问；模板默认值与 190 当前配置保持一致并通过 `nginx -t`、health、E2E 验证。
- 新增 18444/8882 可能需要云安全组/防火墙放行；先测试本机，并输出入口 URL。
- baseline 更新范围较大（现有 20 张 + 新环境截图）；先保存旧基线和 diff 证据，评审后提交，不静默覆盖无关页面。
