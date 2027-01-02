# CTP Adapter

薄 C++ 进程，负责 CTP 登录/行情/报单/撤单/查询，经 Aeron + SBE 与 ORS Core 通信。

## 配置

复用 quantlink-trading 的 `ors_server.cfg` 键名：

```ini
FRONT_ADDR_ORS = tcp://...
FRONT_ADDR_MD  = tcp://...
BROKER_ID      = ...
INVESTOR_ID    = ...
INVESTOR_ID_SHFE / DCE / ZCE / CFFEX = ...
PASSWORD       = ...
AUTH_CODE      = ...
APP_ID         = ...
PRODUCTION_MODE = 1
```

真实配置放在仓库外，例如 `~/.quantlink-fin/ors_server.cfg`，不要提交。

## 运行模型

- 单事件循环、单写者：Aeron order/cancel 请求、CTP Trader/MD 回调、异步查询响应和定时任务都只进入事件循环；只有事件循环线程修改共享状态（订单/持仓/查询/`orderMeta_`）和写 Aeron publication/buffer。
- CTP 回调线程只构造不可变事件并放入事件队列；`TraderSpi`/`MdSpi` 不再直接 publish 或写盘。
- 事件队列有优先级：订单/撤单/回报/成交/查询响应为高优先级，且不丢弃；行情和低优先级维护任务可延后，低优先级队列有界，满时丢最旧行情并计数告警。
- 定时任务用 `steady_clock` deadline 调度（健康文件、MD 静默检查/兜底查询、持仓/收盘查询、费率刷新检查等），不使用固定 100ms 主循环或循环计数取模；无事件时等待最近 deadline 或新事件唤醒，同时对 Aeron 订阅保留短空闲等待。
- `bridge->poll()` 不再固定只消费 10 笔后等待一轮：有消息时在时间/条数预算内连续消费 order/cancel 订阅；Aeron outbound 与 sequence 持久化由事件循环驱动 / writer 线程完成。
- 行情以异步推送为主路径；`ensureMarketData` 只用推送 tick 时间判断 5 秒静默（10 秒冷却重建），`queryDepthMarketData` 兜底返回记录独立时间戳，不会掩盖推送静默。

## 查询与文件写入

- 启动阶段：需要 Aeron bridge 且绑定账户时，启动查询门禁依次异步查询账户/持仓/委托/成交，默认整体截止时间 10 秒（`QF_STARTUP_QUERY_TIMEOUT_MS`）；任一查询错误、超时或缺少 `isLast` 都 fail-closed，拒绝进入就绪状态。
- 运行期：账户、持仓、委托、成交全部走 `requestId` 异步状态机（发送立即返回，响应收齐后由事件循环发布）；同一查询类型单在途，查询之间有 CTP 频率限制（默认 1100ms 间隔），默认单查询超时 5 秒（`QF_QUERY_TIMEOUT_MS`）。超时、错误、不完整响应（缺 `isLast`）丢弃并告警，不覆盖已有快照；迟到响应按 requestId 丢弃并告警。
- 费率/保证金刷新在后台 worker 线程执行，按 CTP 限流逐合约查询，结果由独立文件 writer 线程原子写入 CSV；刷新期间不阻塞订单/撤单/回报。
- `orderMeta_`、health 文件、费率/保证金 CSV 和 Aeron sequence 文件全部由独立 writer 线程限频写入（先写 `.tmp` 再 rename 原子替换）；写入失败只记录错误、不回滚内存状态、不阻塞事件循环。writer 中的 `orderMeta_` 访问与 CTP 回调/事件循环通过互斥保护。

## 报单语义

- TIF 映射：`DAY → GFD + AV + MinVolume=1`，`FAK → IOC + AV + MinVolume=1`，`IOC/FOK → IOC + CV + MinVolume=qty`。
- 委托回报/快照的 `remainingQty` 直接使用 CTP `VolumeTotal`，原始数量使用 `VolumeTotalOriginal`；不再二次减 `VolumeTraded`。
- 终态订单（FILLED/CANCELED/REJECTED/EXPIRED/SEND_FAILED）粘滞；迟到撤单失败、重复或过期回报不改变终态，记录告警与 `duplicate_reports`/`late_reports` 计数。
- 成交编号统一规范化为 `账户:交易日:原始tradeId`，回报、快照和去重共用同一格式；SBE 32 字节字段按同一截断/补零规则写入，避免来源间不一致。
- `OrderReport`/`TradeReport` 保留 `requestId`、`strategyKey`、`deploymentId`、`deploymentGeneration`、`orderEpoch`、`routeId`、`environment`；未知订单元数据记录告警，重启后从 `orderMeta_` 文件和委托查询恢复。

## 观测

- 日志统一经 `ctp-adapter/src/ctp_log.h` 输出单行 JSONL（schema_version=1、UTC 毫秒、service/instance/host/pid/thread/type/event/message 及结构化字段，敏感键脱敏为 `***`）；默认写 stderr，设置 `QF_LOG_FILE` 时同时写滚动文件（100MB×5），`QF_LOG_INSTANCE` 可覆盖实例名。
- 使用单调时钟记录：`order_queue_to_ctp`、`report_to_aeron`、`trade_to_aeron`、`tick_to_aeron`、`query_roundtrip`、`event_loop_wait`、`event_process`、`aeron_poll` 的 count/avg/max/p99 上界；计数器包含 `low_dropped`、`high_rejected`、`query_timeouts`、`query_errors`、`incomplete_queries`、`late_reports`、`duplicate_reports`、`unknown_orders`。退出时输出 `ctp.system.metrics` 与 `ctp.system.event_queue` JSONL 事件；关键失败/超时/迟到/队列满均输出告警事件。
- 单测：`ctp-adapter/test/ctp_reactive_test.cpp` 覆盖事件优先级/有界丢弃/并发入队、deadline 调度、20 笔突发预算内消费、异步查询状态机（完整/错误/部分/超时/不阻塞）、writer 非阻塞与原子写、MD 静默判定、TIF、`VolumeTotal`、终态粘滞、tradeId 与订单元数据；`ctp-adapter/test/ctp_reactive_benchmark.cpp` 提供改造前后同口径基线对比。

## 当前状态

- `--simulate`：非交易时间/CI 用；先运行 `bash tools/build_aeron_cpp.sh`，不需要 CTP SDK。
- 实盘 CTP：需要 Linux；Linux x86-64 SDK v6.7.11 已随仓库放在 `third_party/ctp/linux`。

## 实盘编译（Linux）

CTP live 兼容脚本（实际依赖 Aeron，产物 `qf-ctp-live`）：

```bash
bash tools/build_ctp_live.sh
.tools/bin/qf-ctp-live --config ~/.quantlink-fin/ors_server.cfg
```

需要覆盖 SDK 路径时显式设置 `CTP_HOME`。

带 Aeron bridge 的完整构建见下文“Aeron 直连订单（P0）”。

## 运行

```bash
bash tools/run_ctp_sim.sh
```

或：

```bash
.tools/bin/qf-ctp-adapter \
  --config ~/.quantlink-fin/ors_server.cfg \
  --simulate \
  --instrument au2612 --instrument ag2612
```

模拟/CI 运行示例（不阻塞轮询，按 deadline 定时退出）：

```bash
.tools/bin/qf-ctp-aeron \
  --config tests/fixtures/ors_server.sample.cfg \
  --simulate --no-md --stream 1 --account SIM-TEST
```

## 测试

在 190（Linux）上运行：

```bash
g++ -std=c++17 -O2 -pthread -I ctp-adapter/src \
  ctp-adapter/test/ctp_reactive_test.cpp -o .tools/bin/ctp_reactive_test
./.tools/bin/ctp_reactive_test
# C++ JSONL logger test
g++ -std=c++17 -O2 -pthread -I ctp-adapter/src \
  ctp-adapter/test/ctp_log_test.cpp -o .tools/bin/ctp_log_test
./.tools/bin/ctp_log_test
```

完整构建与既有测试：

```bash
bash tools/build_aeron_cpp.sh
AERON_RUNTIME="$PWD/.tools/aeron-src/build" bash tools/build_ctp_aeron.sh
bash tools/build_ctp_live.sh
```

## Aeron 直连订单（P0）

runner 直接发布 SBE `OrderRequest` 到 ORS 订单流；CTP Adapter 解码后
调用 CTP，并把 `OrderUpdate` / `Trade` 写回对应 update/trade 流。

`OrderRequest` / `OrderUpdate` / `Trade` 均包含：

```text
requestId
strategyKey
```

`requestId` 用于 HTTP/审计/订单/成交/告警关联；`strategyKey` 用于
成交归属 `strategy_positions`。

构建（Linux，带 Aeron C++ 头文件和 libaeron）：

```bash
bash tools/build_aeron_cpp.sh
bash tools/build_ctp_aeron.sh
```
