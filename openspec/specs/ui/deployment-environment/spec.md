# ui/deployment-environment Specification

## Purpose
定义控制面控制台登录页、主壳与子布局对 shadow 与 prod 部署环境的可见标识、fail-closed 未知环境处理以及确定性 Playwright 截图基线要求。

## Requirements

### Requirement: Backend SHALL expose deployment environment

`/api/v1/health` 与 `/api/v1/system/status` MUST 返回 `deployEnv`，值为 `shadow` 或 `prod`，来源为 `QF_DEPLOY_ENV`；登录前通过公开 `/api/v1/health` 可读取。

#### Scenario: Health reports environment before login

- **WHEN** 客户端未认证调用 `GET /api/v1/health`
- **THEN** 响应包含 `deployEnv=shadow|prod` 且不包含认证要求

### Requirement: Login page SHALL clearly distinguish shadow and prod

登录页 MUST 在用户输入账号前显示部署环境标识：shadow 显示 `测试环境 · SHADOW`（模拟数据提示），prod 显示 `正式环境 · PROD`（真实资金警告）；未知/加载失败 MUST 显示 `部署环境未知`，不得默认成 shadow。页面标题和页面根节点 MUST 带对应环境前缀/属性。

#### Scenario: Shadow login page

- **WHEN** `/api/v1/health` 返回 `deployEnv=shadow` 打开登录页
- **THEN** 页面显示 `测试环境 · SHADOW` 且不显示“正式环境”字样

#### Scenario: Prod login page

- **WHEN** `/api/v1/health` 返回 `deployEnv=prod` 打开登录页
- **THEN** 页面显示 `正式环境 · PROD` 和真实资金提示，且不显示“测试环境”字样

### Requirement: Shell and secondary layouts SHALL display deployment environment

AppShell、VolDeskLayout、OptionPanelLayout MUST 显示部署环境 badge，AppShell 中部署环境 badge 与交易环境 chip 分离显示；浏览器标题 MUST 加 `[测试]`/`[正式]` 前缀。

#### Scenario: Authenticated shell differentiates deploy env and trading env

- **WHEN** AppShell 收到 `deployEnv=shadow` 且交易环境为 `SHADOW`
- **THEN** 顶栏同时显示部署环境 `测试 · SHADOW` 与交易环境 `交易 SHADOW`，两者可区分

### Requirement: UI environment changes SHALL have screenshot baselines

页面改动 MUST 有确定性 Playwright 截图用例，使用 mock `/api/v1/health`、`/api/v1/system/status` 覆盖 shadow/prod 登录页与壳层；既有受影响基线 MUST 通过显式 `pnpm visual:update` 更新并经 diff 评审，提供截图/差异证据。

#### Scenario: Screenshot regression check

- **WHEN** `pnpm visual:test` 执行
- **THEN** 所有受影响页面与新环境用例 MUST 在阈值内通过，截图证据归档到 `docs/evidence/`
