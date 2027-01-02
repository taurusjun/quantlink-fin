# Tasks

## 1. 打点与基线

- [x] 1.1 在 `ctp-adapter` 订单请求、CTP 回报/成交、行情、查询与事件循环等待路径加入单调时钟打点和队列深度/丢弃/超时计数器；验证：190 上编译通过且日志/指标能输出各段耗时。
- [x] 1.2 在 190 上记录改造前基线（至少 100 笔订单请求延迟、20/40 笔突发处理、查询耗时、行情回调延迟）；验证：基线数据保存并与改造后同口径对比。

## 2. 事件循环与单写者发布

- [x] 2.1 实现 `ctp-adapter` 内部有界事件队列与优先级（订单/撤单/回报/成交/查询响应高优先级，行情低优先级，订单/回报不丢）；验证：新增单测覆盖优先级排序、队列满策略、事件不丢失，190 上运行通过。
- [x] 2.2 重构 `ctp-adapter/src/main.cpp`：去掉固定 `sleep(100ms)` 与 `i % N` 计数，改为按 `steady_clock` deadline 的定时任务调度与条件变量/短空闲等待；验证：单测覆盖 deadline 计算、空闲等待被新事件唤醒、定时不随循环变慢漂移。
- [x] 2.3 修改 `ctp_aeron_bridge.h`：`poll()` 返回处理条数，事件循环在预算内连续消费 order/cancel subscription，不再固定 10 笔后等待 100ms；验证：单测/压测模拟 20 笔突发请求在一次预算内处理完成，不出现额外 100ms 等待。
- [x] 2.4 让 CTP `TraderSpi`/`MdSpi` 回调只入队不可变事件，事件循环为唯一修改订单/持仓/查询状态和唯一写 Aeron publication/buffer 的线程；移除回调线程直接 publish 路径；验证：并发测试无共享 buffer 竞态，190 上编译通过，现有编解码/SimCtpSession 测试保持通过。
- [x] 2.5 保证 `orderMeta_` 访问在事件循环或明确互斥保护内，补充并发测试；验证：回调填充元数据与主循环读写并发测试无竞态、回报归属字段正确。

## 3. 异步查询与文件写入

- [x] 3.1 实现账户/持仓/委托/成交查询的 requestId 异步状态机：发送立即返回、回调收齐后由事件循环发布、同类型单在途、按 CTP 频率限制调度；验证：单测覆盖完整响应、错误、部分/缺 isLast、超时丢弃告警，且查询不阻塞事件循环。
- [x] 3.2 将 `queryFeeRates`/`queryMarginRates` 移到后台刷新任务，移除主循环同步 `sleep(1100ms)`；验证：单测/190 运行证明费率刷新期间订单请求可立即处理；输出 CSV 内容正确。
- [x] 3.3 分离启动阶段查询门禁与运行期查询：启动阶段查询有明确超时并 fail-closed，运行期全部异步；验证：单测覆盖启动查询超时拒绝就绪、运行期查询不阻塞事件循环。
- [x] 3.4 将 `orderMeta_`/health/fee CSV 写入移出事件循环到独立 writer 线程，限频并原子替换；验证：单测模拟慢文件写入时事件循环仍处理事件，写入失败不影响内存状态。
- [x] 3.5 保持 MD 异步推送主路径，调整静默检查/重建与 `queryDepthMarketData` 兜底为 deadline 触发、分别记录推送 tick 与查询返回时间；验证：单测/SimCtpSession 验证推送静默触发重建且兜底查询不会掩盖静默判定。

## 4. 报单语义修复

- [x] 4.1 修复 `ctp_trader_session.h` 的 TIF 映射：按请求 timeInForce 设置 `TimeCondition/VolumeCondition/MinVolume`（DAY/FAK/IOC/FOK），去掉硬编码 GFD；验证：单测断言各 TIF 字段，190 上编译通过。
- [x] 4.2 修复 `remainingQty` 使用 `VolumeTotal`（原始数量用 `VolumeTotalOriginal`），不再重复扣减 `VolumeTraded`；验证：单测覆盖部分成交、全成、撤单剩余量。
- [x] 4.3 实现终态粘滞与迟到回报处理：已终态不被迟到撤单失败/重复回报回退，未知/异常回报告警记录；验证：单测覆盖迟到 cancel reject、重复回报、未知 clientOrderId。
- [x] 4.4 统一成交编号规范化格式（账户+交易日+原始 tradeId）用于回报、快照与去重；验证：单测覆盖同笔成交跨来源一致性与跨日/跨账户区分。
- [x] 4.5 校验并补充订单归属元数据（requestId/strategyKey/deploymentId/deploymentGeneration/orderEpoch/routeId/environment）在回报与重启恢复后的填充；验证：单测覆盖已知订单、未知订单与重启恢复。

## 5. 集成验收与文档

- [x] 5.1 在 190 上同步代码并按 `tools/build_aeron_cpp.sh`、`tools/build_ctp_aeron.sh`（及 `tools/build_ctp_live.sh`）构建 `qf-ctp-aeron`；验证：构建成功且相关单测全部通过（记录命令+结果）。
- [x] 5.2 更新 `ctp-adapter/README.md` 和相关 runbook 中关于主循环/查询/文件写入行为变化的说明；验证：文档描述与实现一致、无旧 100ms 轮询描述残留。
- [ ] 5.3 在 190 做 SimNow 日盘验证：20/40 笔订单突发、查询与报单同时发生、回报/成交顺序与延迟打点；验证：查询不增加报单延迟、订单/回报不丢失、目标延迟指标被记录，结果写入交接记录。 — BLOCKED: 190 当前周末/假期且 SimNow/Guosheng 账户已被现有进程占用，需交易日协调后补测（见 docs/evidence/fin-ctp-adapter-reactive-20270101/report.md）
- [x] 5.4 对照打点基线核对改造前后延迟与吞吐，确认没有回归并记录遗留问题；验证：基线/改造后指标对比表完成，未解决项列入最终报告。
