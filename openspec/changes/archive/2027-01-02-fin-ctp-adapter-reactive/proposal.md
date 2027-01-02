# Proposal

## Why

fin 的 CTP adapter 目前用固定 100ms 主循环、计数器定时和同步柜台查询驱动业务：报单/撤单请求每轮只取 10 笔且最多延迟 100ms，柜台查询最长阻塞主循环 18 秒，CTP 回调线程与主循环还直接并发写 Aeron publication。这违反项目延迟目标（tick→决策 p99 < 5ms、决策→Aeron p99 < 1ms），并在行情或回报突发时造成不可预期的延迟和竞态。

## What Changes

- 移除 `ctp-adapter/src/main.cpp` 的固定 `sleep(100ms)` 与 `i % N` 计时方式，改为事件驱动主循环 + 真实时钟 deadline 调度。
- `ctp_aeron_bridge.h` 的 order/cancel Aeron 订阅不再每轮固定只取 10 个 fragment；有消息时按预算连续处理，空闲时短暂退避。
- 所有状态修改和 Aeron 发布统一到单一事件循环/单写者；CTP Trader/MD 回调线程只投递事件，不直接写共享状态或 publication。共享的 `buffer_`/订单状态/`orderMeta_` 不再跨线程并发写。
- 柜台查询（账户、持仓、委托、成交、费率、保证金）改为异步 requestId 状态机：发送即返回，CTP 回调收齐后由事件循环发布；超时/失败/不完整响应丢弃并告警，不发布不完整快照；运行期查询不阻塞主循环，启动门禁允许等待但超时 fail-closed。
- 委托信息文件（`orderMeta_`）、健康文件与费率 CSV 写入移出主循环，由独立 writer 线程限频/原子写入。
- 修正 CTP 报单语义缺陷：按订单类型正确映射报单有效期（FAK/IOC/FOK/DAY），`remainingQty` 直接使用 CTP `VolumeTotal`，迟到撤单失败不覆盖终态，成交编号格式统一。
- 增加订单请求→CTP 发送、回报/成交→Aeron、查询发出→响应→发布、行情→Aeron 及定时等待的单调时钟打点/指标，用于验证延迟目标。
- **BREAKING**：内部运行时序和线程模型变更（主循环不再固定 100ms、回调不再直接写 Aeron）；外部 SBE/stream 映射、控制面协议和现有运行配置保持兼容不变。

## Capabilities

### New Capabilities

- `ctp-adapter/event-loop`: CTP adapter 的事件驱动主循环、单写者发布、定时调度、异步查询与回调解耦行为。
- `ctp-adapter/order-semantics`: CTP 报单有效期映射、剩余量、终态与成交编号等订单语义。

### Modified Capabilities

（无：项目当前没有 OpenSpec 主规范）

## Impact

- 仅影响 `ctp-adapter/` C++ 代码及其测试：`src/main.cpp`、`src/ctp_aeron_bridge.h`、`src/ctp_trader_session.h`（及必要辅助头文件/单测）。
- 不改 fin 的 SBE 消息/字段、Aeron stream 编号、控制面 API/数据库协议、runner/策略逻辑；不改 `quantlink-new` 代码。
- 运行期外部行为变化：报单/撤单和回报不再受 100ms 节拍与每轮 10 笔截断；查询不再阻塞报单/回报；回调线程不再直接写 Aeron。
- 验证需在 190 上构建/单测，并在 SimNow（CTP）做日盘实测；VolRevRunner 行情积压与对账归属迁移不在本次范围。
