# Tasks

## 1. Java 共享日志模块

- [x] 1.1 新增 `backend/shared/logging` 模块，移植 `LoggingContext`、`QuantLinkLog`、`OrderLog`、`CommonFieldsJsonProvider`、`logback-quantlink.xml`，补齐 `request_id` 输出；验证：模块单测覆盖信封字段、事件分类、UTC、request_id。
- [x] 1.2 在根构建和所有可运行 Java 模块接入 shared logging/logback 依赖与 JSONL Logback 配置；验证：各模块可编译，启动日志输出合法 JSONL。
- [x] 1.3 在各 Java 服务入口调用 `LoggingContext.install(service, instance)` 并更新 logback/application 配置；验证：启动日志 service/instance/host/pid 正确。

## 2. Java 日志内容清理

- [x] 2.1 将生产服务路径 `System.out/err` 替换为 SLF4J 结构化日志（保留显式 CLI/benchmark 结果输出白名单）；验证：扫描非 CLI 生产代码无 System.out/err。
- [x] 2.2 将 `printStackTrace` 改为 SLF4J error 日志（异常作为最后参数）；验证：扫描生产代码无 printStackTrace。
- [x] 2.3 将字符串拼接日志改为参数化占位符和事件 helper，补充 request/order/account/strategy/ors/instrument 上下文字段；验证：扫描无 `log.*(... + ...)`，关键业务日志字段抽检通过。

## 3. C++ ctp-adapter 日志

- [x] 3.1 新增 `ctp-adapter/src/ctp_log.h` 统一 JSONL logger（UTC 毫秒、级别、事件分类、脱敏、线程安全/异常日志保留）；验证：新增 C++ 单测编译运行通过并输出合法 JSONL。
- [x] 3.2 替换 `ctp-adapter/src` 中所有日志式 `std::cout/std::cerr/printf` 为 `ctp_log`，保留纯 CLI 结果输出；验证：190 构建与现有测试通过，静态扫描无服务路径 stdout/stderr 日志。

## 4. 验证与文档

- [x] 4.1 在 190 上运行 Java/C++ 构建和相关测试，运行日志扫描/样例 JSONL 校验；验证：测试通过、样例日志满足信封与脱敏断言。
- [x] 4.2 更新 README/日志规范文档，按分支流程提交 PR 并归档 OpenSpec；验证：文档与实现一致，归档校验通过。
