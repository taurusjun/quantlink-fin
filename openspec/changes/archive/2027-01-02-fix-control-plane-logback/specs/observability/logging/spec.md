# Spec Delta

## MODIFIED Requirements

### Requirement: 统一 JSONL 日志信封
Java 与 C++ 服务输出 SHALL 使用单行 JSONL，至少包含 `schema_version`、`ts`、`level`、`service`、`instance`、`host`、`pid`、`thread`、`type`、`event` 和 `message` 字段；`schema_version` MUST 为字符串 `"1"`，`ts` MUST 为 UTC `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`，`pid` 与数值字段 MUST 输出为 JSON 数字，消息中的换行 MUST 被转义为单行合法 JSON。框架日志无结构化事件时 MUST 补默认 `event=fin.system.framework`、`type=system`。服务模块 MUST 使用自己的 Logback 配置，库模块 MUST NOT 通过 classpath 根 `logback.xml` 覆盖依赖方配置。

#### Scenario: Java 服务日志
- **WHEN** Java 服务通过统一 logger 输出一条事件日志
- **THEN** 日志行为合法 JSONL，包含统一信封字段、UTC 毫秒时间戳和正确的 service/instance/host/pid/thread

#### Scenario: C++ ctp-adapter 日志
- **WHEN** C++ CTP adapter 输出一条会话、订单、行情、查询或传输日志
- **THEN** 输出为与 Java 同构的 JSONL，事件名使用点分命名且可被统一 type 分类

#### Scenario: 框架日志无结构化事件
- **WHEN** Spring/Hikari 等框架日志没有附加 `QuantLinkLog.event`
- **THEN** 日志仍包含 `event=fin.system.framework` 和 `type=system` 字段
