# 旧名 → Guosheng 改名验证报告

日期：2027-01-02（190 本地时间 +08）
变更：`openspec/changes/rename-to-guosheng`

## 统一映射

- 旧英文大写标识 → `GUOSHENG`
- 旧英文首字母大写标识 → `Guosheng`
- 旧英文小写标识 → `guosheng`
- 旧中文名 → `国盛`

## 仓库改名

- 已跟踪文本文件共 108 个完成替换；3 个文件名重命名：
  - `deploy/quantlink-fin-runtime-agent-guosheng.service`
  - `deploy/runtime-agent-guosheng.properties.example`
  - `docs/tasks/T-020-CTP-Adapter（国盛-CTP）.md`
- 测试夹具 `backend/shared/aeron/src/test/resources/ctp-order-trade.bin` 中的旧标识按原字段宽度更新为新标识。
- 残留检查：`git grep -In -i -e 旧名 -e 旧名` 在 active 源码/文档/配置中无残留（OpenSpec 变更文档及二进制 `.docx` 历史内容除外）。
- `AeronStreams` 常量名改为 `GUOSHENG_*`，流编号 `2013/2015/2016/2017` 保持不变；`VenueResolver` 分支改为 `GUOSHENG → SIMGUOSHENG`。

## 190 主机配置与密钥

- 活跃配置改名并替换：
  - `/etc/quantlink-fin/runtime-agent-guosheng.properties`
  - `/etc/quantlink-fin/ctp/ors_server_guosheng.cfg.tpl`
  - `/etc/quantlink-fin/ctp/ors_server_guosheng.cfg`
  - `/etc/systemd/system/quantlink-fin-runtime-agent-guosheng.service`
  - `/opt/quantlink-fin/run/ors-guosheng.cfg`
- 旧 `.bak-*`/旧健康文件/旧日志目录归档到备份目录，活跃 `/etc/quantlink-fin`、`/opt/quantlink-fin/run`、`/var/lib/quantlink-fin/health` 旧标识残留为 0。
- `/etc/quantlink-fin/secrets/ctp.enc` 条目 `TEST-旧名` 已改名为 `TEST-GUOSHENG`，`ctp_secrets.py list` 与 render 成功（未输出密钥）。
- systemd：`quantlink-fin-control.service`、`quantlink-fin-runtime-agent-guosheng.service` 运行中；旧 `旧名` 单元已移除。
- RuntimeAgent/CTP Adapter 进程命令行已全部使用 `SIMGUOSHENG`、`TEST-GUOSHENG`、`agent-guosheng-01`、`ors-guosheng-test-guosheng`；SimNow Agent/Runner 已恢复运行。

## 190 数据库

- 备份：
  - DB dump：`/root/backups/rename-旧名-guosheng-20270102-181116/quantlink_fin_shadow.dump`
  - 配置/系统单元/run 配置 tar 同目录；`pg_restore -l` 校验 629 行对象列表。
- 旧库保留并改名为 `quantlink_fin_shadow_pre_guosheng_20270102`。
- 新 `quantlink_fin_shadow` 使用改名后的 schema/seed/migrations 重建，并补充旧运行环境缺失的迁移表/列（t039、t044、t047、t048、t049、t052、t053）；从旧库迁移了交易配置（账户/柜台/Agent/ORS/策略版本与部署/绑定/指标/费率/保证金/合约等），未迁移测试历史流水。
- 新库动态全表扫描旧标识命中 0 行；`accounts`/`venue_configs`/`runtime_agents`/`ors_instances` 均为 `TEST-GUOSHENG`/`SIMGUOSHENG`/`agent-guosheng-01`/`ors-guosheng-test-guosheng`。
- 控制面 API `/api/v1/calendar/status` 返回 200；`/api/v1/accounts/config` 返回新国盛账户/柜台；Agent 心跳在线。

## 测试

- 190 目标测试结果（XML）：
  - `RecordedCtpOrderTradeFramesTest`：1/1 通过
  - `VenueContractConformanceTest`：12/12 通过
  - `VenueEnvelopeCodecTest`：3/3；`VenueEnvelopeValidatorTest`：3/3；`VenuePortsTest`：6/6；`AeronVenueMarketDataPortTest`：1/1
  - `VenueResolverTest`：3/3；`VenueRegistryServiceTest`：1/1；`VenueStreamGuardTest`：2/2
  - `ExecutionControllerTest`：5/5；`BrokerTestMonitorTest`：5/5；`BookPositionServiceTest`：2/2；`MarketDataServiceTest`：4/4；`CtpSnapshotServiceTest`：2/2；`IndicatorCanonicalizerTest`：5/5
  - `IndicatorSpecBuilderTest`：4/4
- 结果：测试通过，0 failures/errors。

## 已知遗留

- 已部署的旧 `control-plane.jar`（非本次改名源码新构建）启动后会周期性记录 `relation "risk_thresholds" does not exist` 告警（该旧表已由当前 schema 的 t071 移除）；API 正常。后续部署按当前源码重新构建的 control-plane 包即可消除。
- 二进制 `.docx` 内嵌旧字未改写；OpenSpec 变更/归档文档中的旧→新映射保留旧名。
