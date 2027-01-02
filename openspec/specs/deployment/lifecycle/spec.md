# deployment/lifecycle Specification

## Purpose
定义 repo 内统一的 shadow 与 prod 独立部署脚本、目录/数据库/端口隔离方式以及环境入口验证要求，确保任何主机都只运行仓库中的脚本完成部署。

## Requirements

### Requirement: Deployment scripts SHALL live in repo and be environment-specific

部署入口 MUST 为 `deploy/shadow/deploy.sh` 与 `deploy/prod/deploy.sh`，各自只允许对应环境；脚本 MUST 从自身位置定位 repo，不得依赖当前工作目录、主机临时脚本或硬编码主机地址，并 MUST 支持 `--dry-run`、`--skip-build`、`--web-dist`、`--artifacts-dir`、`--env-file`、`--secrets-dir`、`--host`/`--repo-dir`。

#### Scenario: Cross-environment deploy is rejected

- **WHEN** 运行 shadow 部署脚本并试图传入 prod 目标路径、端口、DB 或 unit 名
- **THEN** 脚本 MUST 在修改任何文件/服务前失败

#### Scenario: Dry run makes no changes

- **WHEN** `deploy/shadow/deploy.sh --dry-run` 或 `deploy/prod/deploy.sh --dry-run` 执行
- **THEN** 脚本 MUST 只打印自身环境的目录/端口/DB/unit/nginx 计划且不创建/修改任何文件或服务

### Requirement: Shadow and prod resources SHALL be independent

shadow 与 prod MUST 使用各自的根目录、端口、PostgreSQL/ClickHouse 数据库、systemd unit、nginx 配置与前端目录；prod 首次部署 MUST 创建独立数据库与初始管理员，不得复制 shadow 的业务数据或密钥。

#### Scenario: Prod entry deployment leaves shadow untouched

- **WHEN** 在已有 shadow 的主机执行 `deploy/prod/deploy.sh`
- **THEN** shadow 的进程、配置、数据库与前端入口保持可用，prod 在 18082/18444/8882 提供独立入口

### Requirement: Deploy scripts SHALL deploy the built frontend

部署脚本 MUST 将同一份 `web/dist` 前端产物安装到目标环境的 `/opt/quantlink-fin/<env>/web`，并验证前端根路径与 `/api/v1/health` 返回 200。

#### Scenario: Frontend is reachable after deploy

- **WHEN** 部署脚本完成并验证入口
- **THEN** `http://<host>:<UI_HTTP_PORT>/` 与对应 health 接口均可用，且 API 代理指向本环境控制面端口
