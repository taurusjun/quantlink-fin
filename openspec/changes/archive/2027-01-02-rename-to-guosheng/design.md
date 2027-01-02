# Design

## Context

见 `proposal.md` 的 Why。改名同时涉及仓库代码/文档/SQL/部署示例与 190 运行环境；必须先完成仓库改名和验证，再在确认的维护窗口处理主机配置、密钥和数据库。项目规范禁止旧标识兼容路径和旧数据迁移，数据库采用更新后的 schema/seed/迁移重建。

## Goals / Non-Goals

**Goals:**
- 仓库所有已跟踪文本、SQL、配置、测试和文档统一使用 `GUOSHENG/Guosheng/guosheng/国盛`。
- 190 活跃配置、密钥条目、systemd/启动脚本和数据库使用一致的国盛标识。
- 保留 stream 编号、SBE 字段和控制面协议。

**Non-Goals:**
- 不改 Git 历史，不修改二进制 `.docx`/图片内容。
- 不添加旧 `SHENGLI` 兼容映射、双写或旧数据迁移。
- 不修改 `SIMNOW`、`SIMVENUE` 或策略交易逻辑。

## Decisions

- 机械替换保持大小写映射：`SHENGLI→GUOSHENG`、`Shengli→Guosheng`、`shengli→guosheng`、`盛立→国盛`；逐文件检查大小写混合形式。
- `AeronStreams` 中常量名改为 `GUOSHENG_*`，数值保持 `2013/2015/2016/2017`；`VenueResolver` 的 `SHENGLI` 分支改为 `GUOSHENG` → `SIMGUOSHENG`。
- 部署文件、任务文档文件名同步重命名；更新 `tools/gen_task_docs.py` 避免重新生成旧名文档。
- 190 主机在维护窗口执行：备份 DB/配置/密钥 → 停控制面/Agent/ORS → 重命名 `/etc/quantlink-fin` 与 `/opt/quantlink-fin/run` 文件、systemd/cron 和 `ctp.enc` 中账户条目 → 使用更新后的 schema/seed/迁移重建 `quantlink_fin_shadow`（旧库仅保留备份，不迁移测试数据）→ 启动验证。
- 二进制 `.docx` 与历史截图不在代码改名范围；文本证据和 `.archify` 文本一起更新。

## Risks / Trade-offs

- [数据库主键/外键引用旧标识] → 采用重建 shadow 库而非原地改 ID；执行前备份并跑迁移验证。
- [密钥条目改名失败导致 ORS 无法渲染配置] → 用 `ctp_secrets.py` 解密重加密并验证 render，不打印密钥，保留备份。
- [190 仍有运行进程使用旧配置] → 维护窗口先停旧服务，验证无旧进程后再启动新名字服务。
- [二进制与历史文档仍含旧字] → 明确列为范围外，仅记录不修改。
