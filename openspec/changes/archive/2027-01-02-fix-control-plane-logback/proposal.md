# Proposal

## Why

部署新 `control-plane.jar` 后，Spring Boot 从依赖 jar 中加载了库模块的根 `logback.xml`（`shared/aeron` / `shared/logging`），导致控制面日志写入 `/var/log/quantlink-fin/aeron-driver.log` 而不是 `control-plane.log`；同时 Spring/Hikari 等框架日志缺少 `event`/`type` 字段。需修正后再部署。

## What Changes

- 删除库模块（`backend/shared/logging`、`backend/shared/aeron`）classpath 根目录的 `logback.xml`，避免污染依赖方配置选择。
- `CommonFieldsJsonProvider` 对没有结构化 `event`/`type` 的框架日志补默认 `event=fin.system.framework`、`type=system`。
- `deploy/run-aeron-driver.sh` 补 `LOG_FILE=aeron-driver.log` 默认值。
- 增加框架日志默认字段单测。

## Capabilities

### Modified Capabilities

- `observability/logging`: 保持统一信封字段，修正多模块 Logback 配置选择与框架日志缺字段。

## Impact

- 删除两个库资源文件，修改共享日志 provider、测试、部署脚本；不改业务协议/DB。
