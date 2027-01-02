# Design

## Context

设计来源：`docs/superpowers/specs/2027-01-02-environment-isolation-design.md` 与 `docs/superpowers/plans/2027-01-02-environment-isolation.md`。当前 190 仅运行 shadow，正式 prod 尚未创建；外部 Redis 行情缓存为共享只读依赖。

## Goals / Non-Goals

**Goals:**
- shadow 与 prod 的配置、密钥、数据、日志、程序、备份、数据库、ClickHouse、服务、cron、nginx 完全独立。
- 删除 shadow 全部资源后 prod 链路不受影响。
- 缺失或错配环境变量时所有服务和脚本 fail-closed。

**Non-Goals:**
- 不部署 prod；不修改交易协议、Aeron stream schema 和业务表结构。
- 不迁移旧平铺路径或提供兼容 fallback；不修改外部共享 Redis 的 key 结构。

## Decisions

- `QF_DEPLOY_ENV` 是部署环境标识，允许 `shadow|prod`；测试隔离运行显式使用 `test` 且只允许临时根目录和 `quantlink_fin_test_*` 数据库。
- 根目录规则：`/etc/quantlink-fin/<env>/`、`/var/lib/quantlink-fin/<env>/`、`/var/log/quantlink-fin/<env>/`、`/opt/quantlink-fin/<env>/`、`/var/backups/quantlink-fin/<env>/`。
- PostgreSQL 使用 `quantlink_fin_<env>` 与独立角色；ClickHouse 使用 `quantlink_fin_<env>` 与独立账号；应用启动校验库名与 `QF_DEPLOY_ENV` 匹配。
- 外部 Redis 只读共享，不新增写命令或 key 前缀。
- 首版保持单一 `quantlink` OS 用户，通过目录结构和启动校验隔离；独立 OS 用户作为后续加固。
- JSONL 日志增加 `deploy_env` 字段；服务文件日志按环境根目录写入。
- 190 shadow ClickHouse 遥测视为可丢弃测试数据，按 `quantlink_fin_shadow` 重建 schema，旧 `quantlink_fin` 切换验证后删除。
- shadow 删除脚本只允许 shadow 资源，所有目标在删除前校验路径/库名/unit 后缀；默认拒绝 prod。

## Risks / Trade-offs

- 大量硬编码路径需要静态扫描与运行期校验兜底，遗漏可能仍写共享目录。
- 190 迁移涉及服务、nginx 和 ClickHouse 切换，需先备份并在切换后执行 E2E 验证。
- 真实 prod 尚未部署，“删 shadow 不影响 prod”的最终实测需 prod 存在后执行；当前用 prod 根哨兵和沙箱删除演练覆盖。
