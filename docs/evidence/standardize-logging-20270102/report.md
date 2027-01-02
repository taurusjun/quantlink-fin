# 日志标准化验证报告 (2027-01-02)

## 变更

- 新增 `backend/shared/logging`（`com.quantlink.logging`）：`LoggingContext`、`QuantLinkLog`、`OrderLog`、`CommonFieldsJsonProvider`、`logback-quantlink.xml`，补充 `request_id` MDC 输出与敏感字段脱敏；依赖 `slf4j-api 2.0.16`、`logback-classic 1.5.20`、`logstash-logback-encoder 9.0`。
- 所有 Java 服务模块接入共享日志依赖与 JSONL Logback 配置（stdout + 50MB/30天/2GB 滚动文件），启动入口调用 `LoggingContext.install`。
- Java 生产代码服务路径 `System.out/err`、`printStackTrace`、字符串拼接日志清理；日志调用补充 `QuantLinkLog.event` / `OrderLog.event` 结构化事件。纯 CLI/benchmark 结果输出保留白名单。
- 新增 `ctp-adapter/src/ctp_log.h` header-only JSONL logger（标准库；异步有界队列 8192，满时丢弃 DEBUG/INFO，保留 ERROR/CRITICAL；敏感键脱敏；可选 `QF_LOG_FILE` 100MB×5 滚动文件）；`ctp-adapter/src` 日志式 stdout/stderr 全部迁移，usage 帮助保留纯文本。
- 新增 `tools/quality/logging_scan.py` 静态检查；新增 Java/C++ 日志单测；更新 `docs/observability/logging.md`、`README.md`、`ctp-adapter/README.md`、`AGENTS.md` / `CLAUDE.md`（强制 java-code-review 规则）。

## 验证（190）

工作目录：`/root/tbtest/quantlink-fin-logging`、`/root/tbtest/fin-ctp-adapter-work`

- Java：`./gradlew test --no-daemon --console=plain` → `BUILD SUCCESSFUL`（含新增 `LogEnvelopeTest` 的 `request_id`、敏感字段脱敏、`market_data` 分类断言）。
- C++：
  - `ctp_log_test.cpp` → `ctp log tests OK`（信封字段、UTC、类型分类、脱敏、换行转义、`QF_LOG_FILE`）。
  - `ctp_reactive_test.cpp` → `ctp reactive tests OK`
  - `ctp_config_test.cpp` → `ctp config/sim test OK`
  - `sim_exchange_test.cpp` → `sim exchange test OK`
  - `tools/build_ctp_live.sh` → 构建 `qf-ctp-aeron` / `qf-ctp-live` 成功；`sim_exchange_runner.cpp`、`fee_refresh_main.cpp` 编译成功。
- 静态扫描：`python3 tools/quality/logging_scan.py` → `logging scan OK`。
- JSONL 样例校验：Java 测试产物与 C++ logger 输出逐行 `json.loads` 通过，字段包含统一信封、`schema_version="1"`、UTC `Z` 时间戳、数字 `pid`、合法 `type` 与脱敏 `***`。
- 未部署/重启 190 现有旧二进制，避免影响运行中的服务；旧 `control-plane.jar` 的 `risk_thresholds` 告警仍按原阻塞项跟踪。
