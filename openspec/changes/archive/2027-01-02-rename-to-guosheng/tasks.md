# Tasks

## 1. 仓库文本与文件名改名

- [x] 1.1 盘点并替换所有已跟踪文本文件中的 `SHENGLI→GUOSHENG`、`Shengli→Guosheng`、`shengli→guosheng`、`盛立→国盛`；验证：`git grep -i shengli` 与 `git grep 盛立` 在 active 文本中无旧标识残留（二进制/历史白名单除外）。
- [x] 1.2 重命名含旧名的 deploy 文件和 `docs/tasks/T-020-CTP-Adapter（盛立-CTP）.md`，并修正引用路径；验证：`git ls-files | grep -Ei 'shengli|盛立'` 为空。
- [x] 1.3 更新 SQL/schema/seed/migrations、`tools/security/ctp_secrets.py`、部署示例、systemd 单元、cron/启动脚本和 `AGENTS.md` 映射；验证：SQL 中旧标识清零，相关脚本引用新文件名/账户。
- [x] 1.4 更新文档、`.archify` 文本、测试用例和 generated 任务文档输入；验证：文本残留检查通过，生成脚本不再产生旧名。
- [x] 1.5 更新 `AeronStreams`/`VenueResolver`/snapshot consumers 及相关 Java/TS 测试；验证：流编号保持 2013/2015/2016/2017，相关单测通过。

## 2. 190 主机配置与数据库（需维护窗口批准）

- [x] 2.1 备份 `quantlink_fin_shadow`、`/etc/quantlink-fin`、`/opt/quantlink-fin/run` 并校验备份可恢复；验证：`pg_restore --list` 和备份清单通过。
- [x] 2.2 停止控制面/Agent/ORS，重命名 `/etc/quantlink-fin` 的 shengli 配置、systemd unit、run cfg、health/日志路径及 cron 引用；验证：无活跃旧文件名/服务引用。
- [x] 2.3 用 `ctp_secrets.py` 将 `ctp.enc` 的 `TEST-SHENGLI` 条目改为 `TEST-GUOSHENG`（不打印密钥），验证 render/list 成功。
- [x] 2.4 使用更新后的 schema/seed/迁移重建 `quantlink_fin_shadow` 并重新导入必要配置，不迁移旧测试数据；验证：accounts/venues/runtime_agents/ors_instances/strategy 配置全部为新标识，对账闸门状态正常。
- [x] 2.5 启动新配置服务，验证控制面 API/agent 心跳/ORS 登录/行情与账户快照使用 `SIMGUOSHENG`、`TEST-GUOSHENG`、`agent-guosheng-01`、`ors-guosheng-test-guosheng`。

## 3. 验证、归档与合并

- [x] 3.1 在 190 上运行相关构建/单测（backend/Aeron/control-plane/web/CTP adapter 脚本检查）并确认无旧标识；验证：测试结果与残留 grep 结果记录进证据。
- [x] 3.2 更新 OpenSpec 校验与归档，按分支流程在独立分支提交、推送并创建 PR 合并回 `main`；验证：`openspec validate --specs`、PR 合并成功且临时分支清理。
