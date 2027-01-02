# observability/logging Specification

## Purpose
定义 fin Java 与 C++ 服务统一的 JSONL 日志契约，保证跨语言日志可按相同字段、级别、事件类型和上下文检索、脱敏与运维。

## Requirements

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

### Requirement: 日志级别与事件类型分类
日志 SHALL 支持 TRACE、DEBUG、INFO、WARN、ERROR、CRITICAL 级别；事件 `type` MUST 按事件名的点分段和约定映射为 `order`、`market_data`、`rms`、`transport`、`account`、`session`、`system` 之一，MUST NOT 仅依赖整串 contains。

#### Scenario: 订单与行情分类
- **WHEN** 事件名为 `fin.control.order.accepted`、`fin.runner.runner.md.tick` 或 `ctp.order.submitted`
- **THEN** 对应 `type` 分别为 `order`、`market_data`、`order`

#### Scenario: 会话与查询分类
- **WHEN** 事件名包含 `session`/`login` 或 `query`/`position`
- **THEN** 对应 `type` 分别为 `session` 或 `account`

### Requirement: 上下文与订单字段标准化
日志 SHALL 支持 `request_id`、`client_order_id`、`order_id`、`account_id`、`strategy_id`、`ors_id`、`instrument_id` 等结构化字段；Java 请求链路 MUST 保留 `requestId` MDC 并作为 `request_id` 输出；订单生命周期日志 MUST 包含订单归属及 `status/side/offset/price/quantity/filled_quantity/remaining_quantity` 等可用字段。

#### Scenario: 请求链路日志
- **WHEN** 请求携带 requestId 进入 Java 控制面并触发日志
- **THEN** 日志 JSON 包含 `request_id` 字段且值为该请求 ID

#### Scenario: 订单生命周期日志
- **WHEN** 订单提交、回报、撤单或成交产生日志
- **THEN** 日志包含可用的订单结构化字段，且消息使用参数化占位符而非字符串拼接

### Requirement: 敏感信息脱敏
日志 MUST 对 `password`、`auth_code`、`app_id`、`secret`、`token` 等敏感键输出 `***` 或等价脱敏值；MUST NOT 在日志中打印明文密码、AuthCode、AppID、完整令牌或未脱敏连接凭据。

#### Scenario: 敏感字段
- **WHEN** 日志字段键名包含 password/auth_code/app_id/secret/token（大小写不敏感）
- **THEN** 输出值脱敏为 `***`

### Requirement: 日志配置与滚动
所有可运行 Java 服务 SHALL 通过共享 Logback 配置输出 JSONL，支持 stdout 与滚动文件（默认单文件 50MB、保留 30 天、总上限 2GB）；C++ ctp-adapter SHALL 使用标准库实现线程安全的统一日志输出，异步或有界缓冲不得丢失 ERROR/CRITICAL；CLI/benchmark 的纯结果 stdout 可作为显式例外。

#### Scenario: 服务启动日志
- **WHEN** 任一 Java/C++ 服务启动并输出启动日志
- **THEN** 日志输出为 JSONL 且服务名/实例名/host/pid 正确，文件配置按限制滚动

#### Scenario: 生产日志扫描
- **WHEN** 扫描生产代码
- **THEN** 非 CLI 服务路径不存在 `System.out/err`、`printStackTrace`、`std::cout/cerr` 日志式输出，也不存在 `log.*` 字符串拼接调用
