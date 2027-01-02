# Design

## Context

见 `proposal.md` 的 Why。当前 fin `ctp-adapter/` 是一个 C++ 进程：

- `src/main.cpp` 的主循环把 `bridge->poll()`、`session->poll()`、`i % N` 定时检查和末尾 `sleep_for(100ms)` 串在一起；
- `src/ctp_aeron_bridge.h` 每次 `poll()` 只对 order/cancel subscription 调用 `poll(..., 10)`；CTP 回调线程通过 `session_.set*Handler(...)` 直接进入 bridge 的 `publishOrder/publishTrade/publishTick`；
- `src/ctp_trader_session.h` 的 `CtpLiveSession` 在 CTP 回调线程里直接调用 `orderHandler_/tradeHandler_/tickHandler_`，查询方法同步等待柜台响应，部分方法用 `sleep(1100ms)` 节流，`orderMeta_` 与 `flushOrderMetaIfDirty` 与主循环共享；
- 外部不变约束：SBE 消息、Aeron 频道/stream（order 3140、cancel 3141、update 3142、trade 3143、md 1001 等）、控制面协议、部署方式和 `1 account = 1 ORS` 不变；构建/测试只在 190 进行。

## Goals / Non-Goals

**Goals:**

- 消除固定 100ms 主循环节拍和每轮 10 笔的固定报单消费上限，使订单、撤单、回报、成交按事件处理且不被查询/写盘阻塞。
- 建立单一事件循环与单写者状态所有权：所有共享状态修改和 Aeron 发布只在事件循环线程执行，CTP 回调只入队。
- 将柜台查询、费率/保证金刷新和文件写入移出事件循环热路径，查询支持 requestId 异步状态机、超时/不完整丢弃告警与限流。
- 修复 `ctp_trader_session.h` 的已知报单语义问题并在 190 上可测试、可观测。
- 保持 wire/协议/stream/部署契约不变，不复制 quantlink-new 的新架构。

**Non-Goals:**

- 不重写为 quantlink-new 的 L0/contract 0.2.0/stream 9000 结构。
- 不改 runner/策略计算、VolRevRunner 行情积压、控制面对账归属（对账迁移另案）。
- 不新增外部依赖或改变 CTP SDK、Aeron 版本、SBE schema。
- 不改变策略/账户/柜台映射和多账户架构。

## Decisions

1. **单事件循环 + 事件队列（单写者）**
   - `main.cpp` 成为一个事件循环：`steady_clock` 计算最近定时 deadline，等待事件/条件变量唤醒或 deadline 到；处理完高优先级事件后再处理低优先级事件；无事件时短暂 idle wait（例如 `condition_variable::wait_for(..., 100µs~1ms)` 或等价自适应退避），不再固定 `sleep(100ms)`。
   - 新增内部事件队列（线程安全 MPSC/有界队列）：
     - 高优先级：order/cancel Aeron 请求、委托回报、成交、查询响应、控制/生命周期事件；
     - 低优先级：行情 tick、内部维护事件；行情按合约保留最新或在预算内处理，不丢订单/回报/成交。
   - CTP `TraderSpi`/`MdSpi` 回调只构造不可变事件入队并唤醒事件循环；事件循环独占 `Aeron` 发布 buffer/publication 和共享可变状态。
   - 替代方案：继续多线程直接 publish（quantlink-new 现状）——会共享 `buffer_`/publication，存在数据竞争，不采用；继续单线程轮询只缩短 sleep——仍会丢优先级和阻塞，不采用。

2. **Aeron 消费预算**
   - `bridge.poll()` 返回处理片段数；有消息时在单次事件循环迭代内按时间/条数预算连续 `poll`（每次调用 fragmentLimit 可保留，例如 10，但循环 drain 直到无消息或预算耗尽），不再因固定 100ms 间隔把第 11 笔延后 100ms。
   - 订单与撤单/回报走各自队列/优先级；行情按合约合并或限频，避免行情洪峰饿死交易事件。

3. **真实时钟定时调度**
   - 用最小堆/有序 deadline 管理任务：健康文件（1s）、MD 静默检查/重建（5s 检测、10s 冷却）、MD 行情查询（`mdQueryIntervalSeconds`）、查询计划/持仓查询（`positionIntervalSeconds`）、费率刷新窗口（默认 15:05/02:35）、收盘查询（15:00/02:30）、`refresh.request` 检查（1s）。
   - 定时任务只触发工作（或投递后台任务），不执行阻塞等待；deadline 用 `steady_clock`，从触发时刻计算下一次，不因循环快慢漂移。
   - MD 兜底：保留异步推送为主通道；静默检测、重建 MD 会话与 `queryDepthMarketData` 兜底快照保留，但区分“推送 tick 时间”和“查询返回 tick 时间”，避免查询回包掩盖推送静默；查询也由定时 deadline 触发并异步处理。

4. **异步柜台查询状态机**
   - `CtpLiveSession`（或新增查询协调模块）为账户、持仓、委托、成交、费率、保证金查询维护 requestId → 查询类型/结果缓冲/截止时间；调用 `ReqQry*` 后立即返回；CTP `OnRspQry*` 回调把行数据和 `isLast` 投递给事件循环；收齐后由事件循环发布 snapshot/fee 文件输出。
   - 同一时间同一查询类型只保留一个在途请求；按 CTP 约 1 秒查询限流用 deadline 调度，不在主循环 `sleep(1100ms)`；超时/错误/不完整（缺 `isLast` 或错误码）丢弃并告警，不发布不完整快照。
   - 启动阶段若必须等待基础查询，使用明确的启动截止时间并 fail-closed；进入运行期后所有查询异步。当前启动时的 `publishQuery`/`queryAccount`/`queryPositions`/`queryOrders`/`queryTrades` 同步调用改为异步触发或启动阶段受控等待。
   - `queryFeeRates/queryMarginRates` 移到后台刷新任务（由定时 deadline 触发），结果写文件也在后台，不阻塞订单/回报。

5. **文件写入异步化**
   - 独立 writer 线程消费最新快照/增量任务：`orderMeta_` 文件、health 文件、fee/margin CSV；写临时文件后原子 rename；限频并合并更新；writer 失败只记录错误，不回滚内存状态、不阻塞事件循环。
   - `orderMeta_` 归事件循环所有（或显式互斥），CTP 回调只携带 clientOrderId；`flushOrderMetaIfDirty` 从主循环移除。

6. **报单语义修正（`ctp_trader_session.h`）**
   - 统一按 `OrderRequest.timeInForce` 映射 CTP 字段：FAK → IOC+AV+MinVolume=1，DAY → GFD+AV，IOC/FOK → IOC+CV+MinVolume=qty；修复硬编码 GFD。
   - 回报/快照 `remainingQty` 直接取 `VolumeTotal`，`qty`/原始数量取 `VolumeTotalOriginal`，不再二次减 `VolumeTraded`。
   - 终态（FILLED/CANCELED/REJECTED/EXPIRED/SEND_FAILED 等）粘滞；迟到撤单失败/重复回报不改变终态；未知/异常回报记录告警/审计。
   - 统一回报/快照 tradeId 规范化格式（账户+交易日+原始成交编号），保证对账/去重；保留 `OrderMeta` 归属字段填充。
   - 保留 `CtpSession` 公开接口兼容范围内的调用方式；内部实现可调整但不改外部 SBE/stream。

7. **观测与验收**
   - 事件循环打点（单调时钟）：Aeron order/cancel 入队→`ReqOrderInsert`/`ReqOrderAction`、CTP 回报/成交→Aeron publish、行情回调→Aeron、查询发出→响应→发布、主循环等待/处理时长、队列深度/丢弃/超时。
   - 用计数器/结构化日志输出（不阻塞热路径）；单测覆盖事件队列优先级、定时 deadline、query 状态机超时/不完整、FAK/TIF、remainingQty、终态粘滞、tradeId；190 上运行 C++ 单测，SimNow 日盘验证延迟与订单/回报路径。

## Risks / Trade-offs

- **单事件循环被阻塞会卡全账户** → 硬约束：事件循环内禁止同步查询、文件写、长日志/大序列化；所有慢操作走后台线程/异步状态机；加打点监控单次处理耗时与队列深度。
- **回调入队改变时序** → 原回调线程直接 publish 的时序变为队列后由事件循环 publish；需单测验证回调顺序、Aeron 发布顺序、订单/回报不丢；逐步在 190 SimNow 实测。
- **行情洪峰可能饿死交易事件** → 优先级队列 + 行情按合约合并/限频 + 有界队列背压策略（丢弃旧行情、保留订单/回报/成交，溢出显式计数告警）。
- **异步查询与 CTP 限流冲突** → 状态机保证单在途、1s 节流；超时/限流/不完整响应丢弃告警；启动查询单独超时 fail-closed。
- **orderMeta_ 持久化 writer 延迟/失败** → 内存状态权威、writer 合并最新快照并原子写；重启时从最后成功文件恢复并告警缺失；不阻塞事件循环。
- **与旧运行行为差异** → 保留 wire 契约、部署脚本和配置参数；先在 190 单测/SimNow 日盘验证，失败可回退旧版 adapter 二进制并保留配置。
- **`queryDepthMarketData` 兜底刷新静默时间戳** → 分开记录推送时间与查询返回时间；静默重建依据推送时间判断，查询仅作兜底数据来源。

## Migration Plan

1. Phase 0：加延迟打点/指标与基线记录（不改外部行为）。
2. Phase 1：事件循环、优先级队列、单写者发布、去 100ms/10 笔固定截断、timer deadline；保持外部接口。
3. Phase 2：异步查询状态机、费率/保证金后台刷新、文件 writer 线程、orderMeta 所有权/锁。
4. Phase 3：修复 `ctp_trader_session.h` 报单语义（TIF、VolumeTotal、终态粘滞、tradeId、orderMeta），补单测并在 190 构建验证。
5. 验收：190 编译/单测 → SimNow 日盘实测 → 记录指标；如失败按 commit/二进制回滚旧版本，不保留双路径/兼容开关。

## Open Questions

- 无阻塞问题；触发行情/查询的具体默认时间间隔沿用现有配置参数（`mdQueryIntervalSeconds`、`positionIntervalSeconds`、`feeRefreshTimes` 等），实现时以现有默认值启动，视 190 实测调整。
