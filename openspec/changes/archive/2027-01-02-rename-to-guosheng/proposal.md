# Proposal

## Why

项目中的 CTP 仿真柜台仍使用 `SIMSHENGLI` / `TEST-SHENGLI` / `Shengli` / `盛立` 等旧标识，而对外和当前环境统一使用“国盛 / Guosheng”。旧标识分布在代码、测试、部署配置、SQL/seed、文档、架构图和 190 主机配置/数据库中，继续保留会造成身份不一致、配置引用错误和运维歧义。需要一次性统一改名为 `GUOSHENG` / `Guosheng` / `guosheng` / `国盛`，不保留旧标识兼容分支。

## What Changes

- 对仓库所有已跟踪文本文件执行统一重命名：
  - `SHENGLI` → `GUOSHENG`
  - `Shengli` → `Guosheng`
  - `shengli` → `guosheng`
  - `盛立` → `国盛`
- 重命名含旧名的文件名：
  - `deploy/runtime-agent-shengli.properties.example` → `deploy/runtime-agent-guosheng.properties.example`
  - `deploy/quantlink-fin-runtime-agent-shengli.service` → `deploy/quantlink-fin-runtime-agent-guosheng.service`
  - `docs/tasks/T-020-CTP-Adapter（盛立-CTP）.md` → `docs/tasks/T-020-CTP-Adapter（国盛-CTP）.md`
- 同时更新代码/测试、部署示例与脚本、SQL schema/seed/migrations、`tools/security/ctp_secrets.py`、文档/架构图文本及 `AGENTS.md` 的场所/账户映射。
- 更新 190 主机运行配置、systemd 服务、运行目录配置、密钥条目和 `quantlink_fin_shadow` 数据库中的旧标识（需要在确认的维护窗口执行停机和数据库重建/重建配置）。
- 不修改 SBE 字段、Aeron stream 数值、协议契约；不改写 Git 历史；不改二进制 `.docx` 内嵌文本。

## Capabilities

### New Capabilities

- `venue-identity/guosheng`: 规定 CTP 仿真柜台的统一命名标识、配置/数据库/文档一致性及禁止旧标识残留。

### Modified Capabilities

无。

## Impact

- 仓库约 94 个已跟踪文本文件（代码、测试、deploy、tools、SQL、docs、`.archify` 文本）。
- 3 个含旧名的文件名。
- 190 主机 `/etc/quantlink-fin`、`/opt/quantlink-fin`、systemd/cron、密钥存储和 `quantlink_fin_shadow` 数据库。
- 不改变 `SIMNOW`、`SIMVENUE` 标识；不改变 stream 编号和 SBE schema。
