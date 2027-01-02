# fin-ctp-adapter-reactive 验证报告

日期：2027-01-02（190 时间 +08）
Change：`openspec/changes/fin-ctp-adapter-reactive`

## 构建与单测（190）

工作目录：`/root/tbtest/fin-ctp-adapter-work`（与现有 `/root/quantlink-fin-src` 隔离，未覆盖其未提交改动）

```text
bash tools/build_aeron_cpp.sh                         -> Aeron C++ build OK
AERON_RUNTIME=$PWD/.tools/aeron-src/build bash tools/build_ctp_aeron.sh -> built .tools/bin/qf-ctp-aeron
bash tools/build_ctp_live.sh                          -> built .tools/bin/qf-ctp-live
g++ ... ctp-adapter/test/ctp_reactive_test.cpp         -> ctp reactive tests OK
g++ ... ctp-adapter/test/ctp_config_test.cpp           -> ctp config/sim test OK
g++ ... ctp-adapter/test/sim_exchange_test.cpp         -> sim exchange test OK
g++ ... ctp-adapter/test/sim_exchange_acceptance_test.cpp -> ACCEPTANCE PASSED: 20/20
g++ ... ctp-adapter/test/sbe_codec_test.cpp            -> C++ SBE codec OK
g++ ... ctp-adapter/tests/price_sanitize_test.cpp      -> price sanitizer ok
```

日志见 `validation.log`。`sbe_v2_codec_test` 依赖未随仓库提交的生成产物
`backend/shared/sbe/build/sbe-golden/{marketdata_v2.bin,venue_session.bin}`，隔离工作目录中没有该产物，
因此本次未执行；c++ SBE codec 测试通过。主程序编译仅有生成 SBE 头文件既有的
`-Wstringop-overread` 告警。

## 基线 vs 改造后同口径 benchmark

原始基线按改造前主循环语义实测：每轮最多 10 笔、固定 100ms 等待、同步查询等待上限和费率刷新逐笔
1100ms。改造后使用生产 `ctp_runtime.h` 的 `EventQueue/AsyncQueryScheduler/AsyncWorker` 实测。
原始输出见 `baseline.txt` 与 `after.txt`。

| 指标 | 改造前基线 | 改造后 |
|---|---:|---:|
| 100 笔订单请求平均延迟 | 450.255 ms | 0.009 ms |
| 100 笔订单请求最大延迟 | 900.525 ms | 0.012 ms |
| 20 笔突发完成时间 | 100.053 ms | 0.001 ms |
| 40 笔突发完成时间 | 300.155 ms | 0.002 ms |
| 账户查询等待/阻塞 | 3000.067 ms | 0 ms（异步发送立即返回） |
| 持仓/委托/成交查询等待 | 5000 ms x3 | 0 ms（异步） |
| 查询期间订单延迟 | 3000.067 ms | 0.000 ms |
| 费率刷新阻塞 | 2200.118 ms | 0 ms（后台 worker） |
| 行情回调→发布平均延迟（1000 tick 低优排队场景） | 0.040 us（直接调用基线口径） | 202.128 us |

说明：行情基线是直接函数调用口径；改造后 1000 个低优 tick 连续入队后集中消费的平均排队延迟为
202us，仍远低于 5ms 目标；正常高频行情会按低优有界队列消费/丢弃并计数。

## Aeron 集成压测（40 笔突发）

私有 `aeronmd_s` + `qf-ctp-aeron --simulate --aeron-dir ... --stream 6` + SBE `OrderRequestV2`
突发发布器（`ctp_order_burst_publisher`）。原始输出见 `burst40-aeron.log`。

```text
published=40 updates=40 elapsed_ms=0.580724 first20_ms=0.568972 all_ms=0.569844
order_queue_to_ctp={count=40,avg_us=5.184,max_us=74.209,p99_upper_us=131.072}
report_to_aeron={count=40,avg_us=15.193,max_us=35.557,p99_upper_us=65.536}
query_roundtrip={count=4,avg_us=2.865,max_us=3.196,p99_upper_us=4.096}
event_queue lowDropped=0 highRejected=0
startup queries ready
```

同一验证中发现并修复：原 `drainOutbound` 遇到队首未连接 publication（例如无订阅者的账户流快照）会
阻塞其后的订单回报帧；现按 publication 标记阻塞并继续发送其他流，同时保持单流内顺序。

## 查询、文件写入与报单语义验证

- 事件队列：单测覆盖高/低优先级、低优有界丢弃计数、高优满拒绝不静默丢弃、4 线程并发入队不丢。
- 定时/deadline：单测覆盖 deadline 计算、到期触发、晚触发按触发时刻重排不补跑、空闲 wait 被新事件唤醒。
- 异步查询：`AsyncQueryScheduler` 单测覆盖完整完成、错误计数、部分/缺 `isLast` 超时丢弃、同类型单在途、
  1100ms 频率限制、查询在途时事件循环继续处理高优事件；Aeron 集成中 4 类启动查询收齐后 `startup queries ready`。
- 后台文件写入：单测覆盖 writer 非阻塞提交、慢写期间事件循环继续处理、原子替换成功/失败路径；
  simulate smoke 验证 health 文件由 writer 原子写入；`orderMeta_`/sequence/fee CSV 均经同一 writer。
- MD 静默：`MarketDataSilenceTracker` 单测验证兜底查询返回不刷新推送静默时间，重建冷却生效。
- 报单语义：单测覆盖 FAK/DAY/IOC/FOK TIF 字段、VolumeTotal 作为 remainingQty（部分成/全成）、
  终态粘滞（FILLED 后迟到 CANCEL_FAILED/重复回报抑制）、订单归属元数据格式/重启恢复解析、
  tradeId `账户:交易日:原始tradeId` 跨来源一致与跨日/跨账户区分。
- 启动门禁 fail-closed：模拟 bridge 启动门禁 smoke 运行至 `startup queries ready` 并正常退出 0；
  超时/错误路径由调度器单测覆盖并会在主循环中拒绝就绪。

## SimNow 日盘验证（Task 5.3）外部阻塞

未能执行真实 SimNow 日盘验收，原因是外部条件而非代码阻塞：

1. 190 当前时间 `2027-01-02 14:56 +08` 为周末/新年假期，非交易日，SimNow/SimGuosheng 日盘不可用。
2. 190 上已有两个运行中的旧 `qf-ctp-aeron` 进程分别占用 SimNow `TEST-001` 和 SimGuosheng
   `TEST-GUOSHENG` 账户（`/opt/quantlink-fin/ctp-adapter/qf-ctp-aeron`）。按 `1 account = 1 agent = 1 ORS`
   规则，未停止现有进程、也未用同账户启动第二个登录。

后续在交易日执行（先协调停掉或换独立测试账户，避免互踢）：

```text
# 1. 停止/协调现有同账户 qf-ctp-aeron（或换用专门测试账户）
# 2. 使用新二进制部署到 /opt/quantlink-fin/ctp-adapter/qf-ctp-aeron
# 3. 记录启动门禁 4 类查询耗时与启动日志
# 4. 日盘发布 20/40 笔 OrderRequestV2 突发，同时触发账户/持仓查询
# 5. 收集 [ctp] metrics、[ctp] event_queue、订单/回报/成交顺序与延迟
```

## 遗留问题 / 风险

1. SimNow/Guosheng 日盘实测待交易日执行（上述外部阻塞）；当前只完成模拟交易所 + 真实 Aeron IPC 压测和单测。
2. 启动查询门禁按 CTP 频率限制串行发起 4 类查询，默认约 3.3s 完成；`QF_STARTUP_QUERY_TIMEOUT_MS`
   默认 10s，可按实际柜台响应调整。
3. 交易时段健康检查/写入频率与订单序列文件写入已移到 writer；`orderMeta_` flush 默认每秒一次，退出时补一次。
4. 现有生成 SBE `put*` 对短字符串字面量的 `-Wstringop-overread` 告警未改动；本次对 tradeId 使用固定 32 字节
   缓冲消除该字段的越界读，其他字段保持既有生成代码。
