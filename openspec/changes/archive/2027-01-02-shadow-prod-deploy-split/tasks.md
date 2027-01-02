# Tasks

## 1. Repo 部署结构拆分与清理

- [x] 1.1 拆分 `deploy/{shadow,prod}` 模板并清理历史 unit/timer/旧配置/Windows 文档
- [x] 1.2 实现 repo 统一部署入口 `deploy/shadow/deploy.sh`、`deploy/prod/deploy.sh`（dry-run/env 防护/构建/DB/CH/nginx/systemd/前端验证）
- [x] 1.3 更新 README/runbook/打包脚本引用

## 2. 后端与前端部署环境标识

- [x] 2.1 `/api/v1/health` 与 `/api/v1/system/status` 返回 `deployEnv`
- [x] 2.2 前端 `useDeployEnv`/`DeployEnvBadge`，登录页与 AppShell/VolDesk/OptionPanel 显示测试/正式标识与标题前缀
- [x] 2.3 前端构建并通过 190 shadow/prod 入口验证

## 3. Prod 入口与 190 部署

- [x] 3.1 用 `deploy/shadow/deploy.sh` 更新 shadow 前端/配置/后端并回归
- [x] 3.2 用 `deploy/prod/deploy.sh` 在 190 创建 prod 控制面/DB/CH/前端/nginx 入口（18082/18444/8882）
- [x] 3.3 验证 shadow 与 prod 登录页、API、隔离互不影响

## 4. 截图基线

- [x] 4.1 新增确定性 Playwright deploy-env 测试（shadow/prod 登录与壳层）
- [x] 4.2 运行 visual:update 更新受影响基线，保存前后 diff/截图证据并复跑 visual:test
- [x] 4.3 归档证据、Java review gate、提交并合并 PR
