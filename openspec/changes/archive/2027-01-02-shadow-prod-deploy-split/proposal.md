# Proposal

## Why

`deploy/` 目录长期累积了手工迁移、历史 systemd 模板、cron、Windows 脚本和旧配置示例，shadow 部署停留在 190 主机手工操作，prod 没有独立入口和部署方式。需要把 shadow/prod 部署统一收敛到 repo 脚本，并让登录页与页面明确区分测试（shadow）和正式（prod）。

## What Changes

- 部署脚本统一收口到 repo：`deploy/shadow/deploy.sh`、`deploy/prod/deploy.sh` 各自独立，不依赖主机临时脚本、不依赖当前目录、不写死主机地址；目标主机可 checkout repo 后直接运行。
- 清理 `deploy/` 历史/重复文件：删除与 cron 重复的 timer/一次性 unit、未部署的 archive/indicator/simvenue unit、旧 YAML 配置、docker-compose stub、journald、Windows 旧脚本等；修正 README 与实际 systemd 运行的矛盾。
- `/api/v1/health`、`/api/v1/system/status` 返回 `deployEnv=shadow|prod`。
- 登录页、AppShell、VolDesk/OptionPanel 显示环境标识：
  - `测试环境 · SHADOW`（琥珀色描边，模拟数据，非真实资金）
  - `正式环境 · PROD`（红色实心，真实资金，操作前确认）
  - 未知环境 fail-closed 显示 `部署环境未知`。
- 增加 `prod` 入口（控制面 18082、前端 18444/8882、独立 PG/ClickHouse/目录/unit/nginx），不复制 shadow 数据/密钥，不启动真实交易 Agent/ORS。
- 页面改动增加确定性 Playwright 环境截图用例，并按 `docs/ui/03-视觉验收规范.md` 更新/评审 baseline 与截图证据。

## Capabilities

### New Capabilities

- `deployment/lifecycle`: 统一在 repo 的 shadow/prod 独立部署脚本与部署结构。
- `ui/deployment-environment`: 控制面板与登录页的 shadow/prod 环境标识与截图基线。

## Impact

- `deploy/` 目录结构、共享运行脚本、shadow/prod 模板与部署脚本。
- `backend/control-plane` 健康/系统状态 API。
- `web/src` 登录页、AppShell、VolDesk/OptionPanel 布局。
- `tests/visual` 基线、`docs/evidence/`、`docs/runbooks/`。
- 190 新增 prod 控制面/前端/nginx/PG/ClickHouse，并更新 shadow 前端。
