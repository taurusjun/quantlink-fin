# Design

## Context

Control-plane bootJar 同时包含自身 `logback-spring.xml` 与依赖库 jar 的 `logback.xml`；Spring Boot Logback 初始化优先找到依赖中的根 `logback.xml`，加载为 `aeron-driver.log` 配置。

## Decisions

- 库模块不携带 `logback.xml`；仅服务模块保留 Logback 配置。
- 框架日志默认字段由 `CommonFieldsJsonProvider` 补齐，仅当 logger 参数中没有结构化 event/type 时写入，避免与 `QuantLinkLog.event` 重复。
- 不在共享 logging 模块提供隐式根配置，避免再次污染依赖方。

## Risks / Trade-offs

- 无自行配置 Logback 的 CLI/库模块若输出 SLF4J 日志会走 Logback 默认文本；服务模块均已配置，CLI 机器可读 stdout 例外保持不变。
