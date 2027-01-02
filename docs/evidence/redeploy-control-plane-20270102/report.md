# 190 控制面重新部署与日志修复验证 (2027-01-02)

## 部署

- 构建产物：`/root/tbtest/quantlink-fin-logging/backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar`
- 备份：`/root/backups/redeploy-control-plane-20270102-190730`（首次部署前）；`/root/backups/redeploy-control-plane-20270102-191414`（修复后部署前）
- 部署路径：`/opt/quantlink-fin/app/control-plane.jar`（quantlink:quantlink 0644）
- systemd drop-in `/etc/systemd/system/quantlink-fin-control.service.d/override.conf` 增加 `StandardOutput=journal` / `StandardError=journal`，避免与 Logback 文件 appender 双重写入同一日志文件。
- 服务状态：`quantlink-fin-control.service` active；`/api/v1/health` 返回 HTTP 200 `{"status":"UP",...}`。

## 首次部署发现并修复的问题

1. 控制面 bootJar 中的依赖 `shared/aeron` / `shared/logging` jar 携带根 `logback.xml`，导致 Spring Boot 加载到 `aeron-driver.log` 配置，日志写错文件。已删除库模块根 `logback.xml`，仅保留服务模块配置。
2. 框架日志（Spring/Hikari）缺少 `event`/`type` 字段。已让 `CommonFieldsJsonProvider` 在无结构化事件时补 `event=fin.system.framework`、`type=system`。

## 最终验证

- 190 上 `:backend:control-plane:bootJar` 重建成功；递归检查 bootJar 内无依赖 jar 根 `logback.xml`。
- 重启后 `/var/log/quantlink-fin/control-plane.log` 由 Logback 写入，当前 21 行全部为合法 JSONL；包含 `schema_version=1`、UTC `ts`、`service=control-plane`、host、数字 `pid`、`event`、`type`、`message`；框架日志补默认字段。
- `/var/log/quantlink-fin/aeron-driver.log` 保持 0 字节，无控制面日志误写。
- 启动及运行日志中未出现 `risk_thresholds` 缺失错误；`/api/v1/accounts/config` 未认证返回 401（安全配置正常），`/api/v1/health` 200。
- Java 代码审查：`fix/control-plane-logback` staged Java diff 重新扫描并记录 verdict。
