# Design

## Context

见 proposal.md 的 Why。参考实现位于 `/Volumes/DevDisk/git/quantlink-new/quantlink-java-logging` 与 `/Volumes/DevDisk/git/quantlink-new/quantlink-ors/src/infra/Log.cpp`、`OrderLog.cpp`、`LogFacade.*`。fin 目前有 49 个使用 SLF4J 的类、188 处日志调用、98 处生产 `System.out/err`、69 处字符串拼接、4 处 `printStackTrace`，C++ adapter 约 109 处 stdout/stderr 输出；部分服务模块尚未声明 logback 运行依赖。

## Goals / Non-Goals

**Goals:**
- Java/C++ 服务日志使用相同 JSONL 信封、时间格式、级别名称、事件分类和脱敏规则。
- 所有 Java 应用入口接入统一日志上下文和 Logback JSON 配置。
- 清理服务代码中的 `System.out/err`、`printStackTrace`、字符串拼接日志；保留必要的 CLI 输出。
- 新增日志模块/C++ logger 的自动化测试和静态扫描验证。

**Non-Goals:**
- 不接入 Elasticsearch/Loki/Splunk 等外部日志采集，不修改控制面 API、SBE/Aeron 协议或数据库结构。
- 不把 CLI/benchmark 的机器可读结果输出改成 JSON（仅其诊断日志标准化）。
- 不修改 Python/Shell 工具的标准输出格式，不部署 190 正在运行的旧二进制（仅构建与测试验证）。

## Decisions

- 新建 `backend/shared/logging`，包名沿用 `com.quantlink.logging`，移植 `LoggingContext`、`QuantLinkLog`、`OrderLog`、`CommonFieldsJsonProvider` 与 `logback-quantlink.xml`；补充 `request_id` MDC 输出，依赖 `slf4j-api 2.0.16`、`logback-classic 1.5.20`、`logstash-logback-encoder 9.0`。
- 各可运行模块依赖 `:backend:shared:logging`；入口在启动早期调用 `LoggingContext.install(service, instance)`，service 默认模块名、instance 取 `QF_LOG_INSTANCE`/hostname；logback 配置引用共享 include，环境变量控制 `LOG_DIR/LOG_FILE`。
- Java 控制面保留 `RequestIdFilter` 的 MDC requestId；`CommonFieldsJsonProvider` 写入 `request_id`（若存在）。
- 事件命名采用点分域：控制面 `fin.control.*`、运行器 `fin.runner.*`、Agent `fin.agent.*`、仿真场所 `fin.venue.*`/`fin.sim.*`、指标 `fin.indicator.*`、CTP adapter `ctp.*`；type 分类按参考实现按点分段映射。
- C++ 新建 header-only `ctp-adapter/src/ctp_log.h`（仅标准库），提供 JSON 转义、UTC 毫秒、字段序列化、脱敏、线程安全异步队列（容量 8192，满时丢弃 DEBUG/INFO 并保留 ERROR/CRITICAL），输出 JSONL 到 stderr；支持 `QF_LOG_FILE` 时使用简易滚动文件（100MB×5）。
- 服务路径的 `System.out/err` 全部替换为 logger 结构化调用；`OrsBench`、`ReplayCli`、`AeronEchoCli`、`ConfigCheck`、`SyntheticChainCli`、`CenterWarmupMain`、`PanelStressMain`、`ChainContractsMain`、`VolRevReplayMain` 等纯 CLI 结果输出保留 stdout，诊断和异常走 logger。
- 评测/静态扫描：Java 扫描生产非 CLI 代码禁止 `System.out/err`、`printStackTrace`、`log.*("..." + ...)`；C++ 扫描 `ctp-adapter/src` 非 CLI 路径日志式 `std::cout/cerr`；新增 Java/C++ 日志单元测试验证信封、分类、脱敏、UTC、单行 JSON。

## Risks / Trade-offs

- [日志格式变化影响现有日志监控/人工检索] → 统一 JSONL 既有字段已对齐 new，先保留 service/instance/event/message 与旧日志关键字段，更新 README/runbook。
- [Logback/Logstash 依赖下载或版本冲突] → 使用 new 已验证版本（logback 1.5.20、logstash 9.0），在 190 构建验证；若依赖不可用则退回使用现有 logback + 自写 JSON encoder（不改格式契约）。
- [C++ 异步日志在 shutdown 丢日志] → logger 析构时 flush，ERROR/CRITICAL 优先；同步 fallback 到 stderr。
- [大规模替换可能误改 CLI 输出或测试断言] → 明确 CLI 例外清单，保留机器可读输出；所有测试在 190 回归。

## Migration Plan

1. 添加共享 Java 日志模块、版本依赖和测试；接入各服务模块与 Logback 配置。
2. 批量替换 Java 服务日志并清理 System.out/err/printStackTrace/字符串拼接。
3. 添加 C++ `ctp_log.h`、替换 ctp-adapter 日志输出并加单测。
4. 190 上构建/运行 Java/C++ 单测与静态扫描，校验样例 JSONL 字段，更新文档后提交 PR 归档 OpenSpec。

## Open Questions

无阻塞问题；若 190 无法访问 Maven Central 获取 logstash-logback-encoder，将按 Risks 中替代方案实现本地 JSON encoder，不改变日志契约。
