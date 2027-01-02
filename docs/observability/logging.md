# 日志规范

fin Java 服务与 C++ `ctp-adapter` 统一输出单行 JSONL，字段、时间格式、事件分类和脱敏规则与 `quantlink-new` 保持一致。

## 统一字段

| 字段 | 说明 |
|------|------|
| `schema_version` | 固定字符串 `"1"` |
| `ts` | UTC `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'` |
| `level` | `TRACE` / `DEBUG` / `INFO` / `WARN` / `ERROR` / `CRITICAL` |
| `service` | 服务名，例如 `control-plane`、`runtime-agent`、`ctp-adapter` |
| `instance` | 实例名，默认 `QF_LOG_INSTANCE` 或 hostname |
| `host` | 主机名 |
| `pid` | 进程号（JSON 数字） |
| `thread` | 线程名 |
| `type` | `order` / `market_data` / `rms` / `transport` / `account` / `session` / `system` |
| `event` | 点分事件名，例如 `fin.control.order.accepted`、`ctp.order.submitted` |
| `message` | 可读消息 |
| `stack_trace` | 异常堆栈（存在异常时） |

可选字段按结构化参数输出，数值保持 JSON 数字；订单生命周期事件包含 `client_order_id`、`request_id`、`account_id`、`strategy_id`、`instrument_id`、`status`、`side`、`offset`、`price`、`quantity`、`filled_quantity`、`remaining_quantity` 等可用字段。

## 分类与事件命名

事件名按点分段，`type` 依据分段映射，不依赖整串 contains。命名域：

- 控制面：`fin.control.*`
- 运行器：`fin.runner.*`
- RuntimeAgent：`fin.agent.*`
- SimVenue / SimExchange：`fin.venue.*` / `fin.sim.*`
- 指标引擎：`fin.indicator.*`
- CTP adapter：`ctp.*`

## 脱敏

键名包含 `password`、`auth_code`、`app_id`、`secret`、`token`（大小写不敏感）的字段值一律输出 `***`。禁止打印明文 CTP 密码、AuthCode、AppID、完整令牌或未脱敏连接凭据。

## Java

- 共享模块：`backend/shared/logging`；入口在启动早期调用 `LoggingContext.install(service)`（或 `install(service, instance)`）。
- 事件 helper：`QuantLinkLog.event(event[, fields])`；订单事件使用 `OrderLog.event(event, fields)`。
- Logback 共享配置：`com/quantlink/logging/logback-quantlink.xml`；默认 stdout + 滚动文件（50MB/文件、30 天、总上限 2GB）。
- 环境变量：`LOG_DIR`（默认 `/var/log/quantlink-fin`）、`LOG_FILE`（按服务默认名）、`LOG_LEVEL`（默认 `INFO`）、`QF_LOG_INSTANCE`。
- HTTP 请求链路保留 `requestId` MDC，`CommonFieldsJsonProvider` 自动输出为 `request_id`。


### 框架日志与多模块配置约束

- `CommonFieldsJsonProvider` 会为没有结构化事件的框架日志补齐 `event=fin.system.framework`、`type=system`。
- 库模块（如 `backend/shared/logging`、`backend/shared/aeron`）不得在 classpath 根目录携带 `logback.xml`；仅服务模块保留自己的 Logback 配置，避免 Spring Boot 启动时误加载依赖 jar 中的配置。
- 190 控制面当前通过 systemd drop-in 将 stdout/stderr 转 journald，日志文件由 Logback 文件 appender 写入 `/var/log/quantlink-fin/control-plane.log`，避免双重追加。

## C++ ctp-adapter

- 统一 logger：`ctp-adapter/src/ctp_log.h`（仅标准库，header-only）。
- 输出 JSONL 到 stderr；设置 `QF_LOG_FILE` 时同时写入滚动文件（100MB × 5）。
- 异步有界队列容量 8192，满时丢弃 `DEBUG`/`INFO`，保留 `ERROR`/`CRITICAL`。
- 启动时可调用 `qf::log::init(service, instance[, filePath])`；`QF_LOG_INSTANCE` 提供默认实例名。
- 单测：`ctp-adapter/test/ctp_log_test.cpp`。

## CLI / benchmark 例外

以下纯 CLI/benchmark 的机器可读结果/帮助输出保留 stdout，不强制改成 JSONL：
`OrsBench`、`ReplayCli`、`AeronEchoCli`、`ConfigCheck`、`SyntheticChainCli`、`CenterWarmupMain`、`PanelStressMain`、`ChainContractsMain`、`VolRevReplayMain`、`ArchiveReplaySpike`、`ArchiveToEngineSpike`；C++ 的 `usage:` 帮助行保留纯文本。

## 验证

```bash
python3 tools/quality/logging_scan.py
# 190 上：
./gradlew test
g++ -std=c++17 -O2 -pthread -I ctp-adapter/src ctp-adapter/test/ctp_log_test.cpp -o .tools/bin/ctp_log_test
./.tools/bin/ctp_log_test
```

静态扫描会检查：非 CLI Java 代码无 `System.out/err`、`printStackTrace`、logger 调用字符串拼接且均带结构化事件；C++ `ctp-adapter/src` 除 logger 实现/usage 帮助外无 stdout/stderr 日志。
