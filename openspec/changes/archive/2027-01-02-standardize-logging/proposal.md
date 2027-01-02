# Proposal

## Why

fin 当前日志格式不统一：Java 服务使用文本 pattern、部分模块缺少 logback，主代码中仍有约 98 处 `System.out/err` 和 69 处字符串拼接日志，Aeron error handler 仍使用 `printStackTrace`；C++ `ctp-adapter` 仍使用零散的 `std::cout/std::cerr`。而 `quantlink-new` 已形成统一的 JSONL 日志信封（`quantlink-java-logging` 与 C++ `Log.cpp`/`OrderLog`），无法跨语言按统一字段检索、告警和对账。需要把 fin 全部服务日志标准化到同一格式。

## What Changes

- 在 fin 新增共享 Java 日志模块 `backend/shared/logging`，按 `quantlink-java-logging 1.0.2` 移植统一信封/上下文/事件 helper/Logback JSON encoder 配置。
- 所有 Java 应用与服务模块统一接入 JSONL 日志：
  - 输出字段：`schema_version/ts/level/service/instance/host/pid/thread/type/event/message` 加结构化参数与 `stack_trace`。
  - `ts` 使用 UTC `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`；支持 stdout 与滚动文件（50MB/文件、30 天、2GB）。
  - 入口调用 `LoggingContext.install(service, instance)`；保留 `requestId` MDC 字段；订单事件使用共享字段 helper。
  - 替换服务路径的 `System.out/err`、字符串拼接日志和 `printStackTrace`；CLI/benchmark 的纯结果输出保留为显式例外。
- C++ `ctp-adapter` 新增统一 JSONL 日志实现（仅标准库，无新增外部依赖），字段、时间、级别、类型分类和敏感字段脱敏与 Java 侧一致；替换 `ctp-adapter/src` 中所有日志式 stdout/stderr 输出，CLI 结果输出例外。
- 增加 Java/C++ 日志单测与静态扫描检查；更新开发/运维日志说明。

## Capabilities

### New Capabilities

- `observability/logging`: 定义 fin Java 与 C++ 服务统一的 JSONL 日志信封、字段、级别、事件分类、结构化上下文、脱敏和滚动/落盘行为。

### Modified Capabilities

无。

## Impact

- 新增 `backend/shared/logging` 模块及日志配置、测试。
- 修改 `backend/**` Java 生产代码、`build.gradle.kts`、Logback/application 配置，以及 `ctp-adapter/src` C++ 文件。
- 不改变业务协议、Aeron stream、SBE schema、数据库结构或部署参数语义；不接入第三方日志服务。
