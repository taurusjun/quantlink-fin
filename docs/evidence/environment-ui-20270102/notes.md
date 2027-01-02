# Shadow / Prod 部署入口与环境标识验证

日期：2027-01-02
分支：`feat/shadow-prod-deploy-ui`
OpenSpec：`shadow-prod-deploy-split`

## 部署入口

- shadow：`https://101.43.54.190:8443/`（控制面 18081；本地 HTTP 18443；190 外网 18443 不可达）
- prod：`https://101.43.54.190:8882/`（控制面 18082；本地 HTTP 18444；`8444` 在 190 安全组不可达，改用 8882）
- prod 只部署控制面 + 前端 + 独立 PostgreSQL/ClickHouse/nginx/systemd，不部署 Agent/ORS/真实交易，不复制 shadow 数据或密钥。
- prod 初始管理员：用户名 `admin`，随机密码只写入 190 的 root-only `/etc/quantlink-fin/prod/bootstrap-admin.txt`（0600）。

## 验证结果

- `deploy/shadow/deploy.sh`（repo 构建 Java/前端）与 `deploy/prod/deploy.sh` 均在 190 执行成功；`--dry-run` 输出只包含自身环境。
- `/api/v1/health`：
  - shadow 返回 `{"deployEnv":"shadow","status":"UP",...}`
  - prod 返回 `{"deployEnv":"prod","status":"UP",...}`
- `/api/v1/system/status`：shadow 返回 `deployEnv=shadow, environment=SHADOW`；prod 返回 `deployEnv=prod, environment=LIVE`。
- 实际浏览器校验（Playwright，经 SSH tunnel 访问 190）见 `browser-check.json`：
  - shadow 登录页显示 `测试环境 · SHADOW`，标题 `[测试] 登录 · quantlink-fin`，`data-deploy-env=shadow`，不出现“正式环境”；
  - prod 登录页显示 `正式环境 · PROD`，标题 `[正式] 登录 · quantlink-fin`，`data-deploy-env=prod`，不出现“测试环境”；
  - 截图：`shadow-login-1440x900.png`、`prod-login-1440x900.png`。
- prod `/api/v1/me` 用初始管理员认证返回 admin/ADMIN；`/api/v1/system/status` 中 `controlPlane=UP`，无错误日志；prod PostgreSQL 102 张表与 shadow 基线一致。
- shadow 原有 Agent/ORS 未被 prod 部署影响；shadow control-plane/Aeron driver/SimNow7x24/Guosheng 单元保持 active，shadow status 返回 `agentOnline=true, orsRunning=true`（Guosheng 仍等待交易日窗口验证）。
- 部署脚本使用 `schema-full.sql` 初始化全新数据库，初始管理员 bcrypt hash 写入 `users`，初始库无业务数据/无 shadow 密钥。

## 截图基线与差异

- 新增确定性用例 `tests/visual/specs/deploy-env.spec.ts`（mock `/api/v1/health`、`/api/v1/system/status` 等，固定时间与 WebSocket），覆盖 shadow/prod 登录页与 shell、未知环境 fail-closed，以及 `data-deploy-env`、标题前缀、交易环境 chip 分离。
- 命令：`QF_WEB_URL=http://127.0.0.1:28443 npx playwright test tests/visual/specs/m0-skeleton.spec.ts tests/visual/specs/deploy-env.spec.ts --project=web-dark-1440x900 --project=web-dark-1920x1080`
  - 结果：30 passed（阈值默认 0.1% 像素差，用例内使用 `expect.toHaveScreenshot` 默认配置）。
- 既有 `m0-skeleton.spec.ts` 的旧路由/测试标识早已与当前页面不一致（如 `/manual`→`/manual-book`、`/strategies`→`/strategy-center`、缺少 `monitoring-page` 等）；本次同步更新到当前页面并补齐 `data-testid`，然后通过 `--update-snapshots` 显式更新 `tests/visual/baselines/web-dark-{1440x900,1920x1080}/*.png`（20 张），并复跑全部 30 个用例通过。
- 基线前后证据：`before-login-1440x900.png` / `before-login-1920x1080.png` 与 `after-login-1440x900.png` / `after-login-1920x1080.png`；新环境截图 `shadow-login-1440x900.png`、`prod-login-1440x900.png`。
- `docs/evidence/visual-baseline/{1440,1920,1280,900}/{dashboard,orders,strategy-center}.png` 已同步更新（1440/1920 取新基线，1280/900 从 190 shadow 当前页面复拍）。

## 已知限制 / 未执行项

- 190 外网安全组不允许 18444/8444；prod HTTPS 默认改为 8882，本地 HTTP 仍为 18444。
- 未执行“实际删除 190 shadow 全部数据后验证 prod 不受影响”的破坏性实测（避免破坏现有 shadow 运行链路）；隔离删除保护/哨兵测试与结构隔离扫描是当前验证依据。
- SimGuosheng 日盘 ORS 激活仍需交易日窗口验证。
