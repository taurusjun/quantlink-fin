# home-laptop 交接 · VolRev 在途额度与 CTP 仿真回报

**状态：SimVenue PASS；CTP 柜台回报路径 2026-12-29 日盘已验证（挂单/撤单/CANCEL_FAILED/异步拒绝/平仓释放 PASS；FAK 发送层硬编码 GFD 待修，见[测试报告](../evidence/volrev-ctp-simtest-20261229/20261229-ctp-simtest-report.md)）；Runner-in-loop 矩阵行待复测。** 仅使用仿真环境，不接生产。首选 SimNow / TEST-001，按实际部署核实 Agent 和 ORS 绑定。若用 SimGuosheng / TEST-GUOSHENG，仅在日盘测试。不要启动同账户的第二个 Agent 或 ORS。不要上传密码、令牌、完整账号或未脱敏报文。

## 先确认发送条件，再解释回报

1. 记录 home-laptop 的 git SHA、实际 Runner 和 qf-ctp-aeron 构建版本、交易日、柜台、合约、交易时段及流号。核对部署版本与测试分支是否一致。
2. 从 Runner 的 OrderIntent、Aeron 请求到 ReqOrderInsert 逐层记录 timeInForce、TimeCondition、VolumeCondition、MinVolume。当前 [ctp_trader_session.h](../../ctp-adapter/src/ctp_trader_session.h) 按请求映射：`FAK → IOC + AV + MinVolume=1`，`DAY → GFD + AV + MinVolume=1`，`IOC/FOK → IOC + CV + MinVolume=qty`。若部署版本仍发 GFD，剩余委托可能留在簿上，**不能把它记作 FAK 测试通过**；先在仿真环境核清并撤净挂单。仅在实际发出的请求已确认是 IOC + AV（或 IOC + CV）时执行 FAK 结论判定。不要根据策略日志里的 FAK 字符串认定柜台收到了 FAK。
3. 检查 [OnRtnOrder 与委托查询](../../ctp-adapter/src/ctp_trader_session.h)。当前源码将原始状态 1（部成还在队列）、2（部成不在队列）都映射为 PARTIAL，4、5 映射为 CANCELED；终态由事件循环中的 OrderStateTracker 粘滞保护。若状态 2 之后没有其他终态，Runner 仍可能保留未确认余量和同腿锁。请保存原始序列及最终委托查询结果，不能把所有 PARTIAL 直接视为撤余。核对 VolumeTotalOriginal、VolumeTraded、VolumeTotal 及传出的 remainingQty：当前适配器将 `VolumeTotal` 直接作为 remainingQty，原始数量使用 `VolumeTotalOriginal`，不再重复减 `VolumeTraded`。额度不以 remainingQty 单独判定。
4. [CTP Aeron 桥](../../ctp-adapter/src/ctp_aeron_bridge.h) 会把 CANCEL_FAILED 编为 REJECTED 并在原因中附加 CANCEL_FAILED:；已终态订单的迟到 CANCEL_FAILED/重复回报会被 OrderStateTracker 抑制并计数告警，但仍需核对原始报文与 `late_reports`/`duplicate_reports`。另查账户、场所、fencing 校验失败的撤单请求是否只给普通 REJECTED，以及同步撤单失败是否有回报。无法区分原单拒绝和撤单拒绝时，记录为阻断问题，不能假设原单已撤。不要用修改账户绑定或绕过风控的方法造拒单。

## SimVenue 已验证的范围

[VolRevReservationTest](../../backend/runtime-runner/src/test/java/com/quantlink/fin/runner/volrev/VolRevReservationTest.java) 通过嵌入式 Aeron IPC 连接 SimVenueGateway 和深度撮合 SimExchange，使用 3140–3143。4 手限价 FAK 吃两档各 1 手，原撮合结果只有 PARTIAL，SimVenue 网关现在补发累计成交 2 手的 CANCELED。两个流解码后按相反顺序交给引擎，并重放重复回报。NEW 为测试注入。另测零成交自动撤余、撤单失败和账户不匹配拒单。未经过 CTP 或真实柜台。

复跑命令（仓库根目录，Windows）

```powershell
.\gradlew.bat :backend:runtime-runner:test --tests "*VolRevReservationTest" --rerun-tasks
```

## 仿真验收矩阵

选有可用盘口的同链两腿 A、B，另一链一腿 C。记录初始持仓和未结委托；示例从空仓开始。配置 lotQty=4、maxLotsPerContract=5、A/B 链 maxLots=4、策略 maxLotsTotal=6。逐事件记录真实持仓 H、在途预占 R 和各层剩余额度。必要时用仿真回放或调试器观察 entryRoom、entryPending、pending、reserved，不在交易热路径添加阻塞日志。部分成交无法稳定制造时记录未覆盖，保留真实报文供离线乱序复测，不把构造结果当作柜台结果。

|操作|通过条件|
|---|---|
|A 报买 4，未 NEW、已 NEW、重复 NEW|单腿、链、策略各占 4，可用分别 1、0、2。A 同腿锁住，B 不可再开，C 最多 2。|
|部成 2 仍排队|H=2、R=2，合计占用仍为 4。申请撤单、撤单被拒均不释放。|
|部成后撤余或 FAK 部成不排队|记录是否另发终态。终态累计 2 与两手明细对齐后 H=2、R=0，三级可用为 3、2、4。若只见 PARTIAL，标记映射待修，禁止用超时清零。|
|零成交撤单和原单拒绝|分别从空仓测试，确认累计 0 后三级全部恢复。同步发送失败和异步拒绝分别取证。|
|成交先到、终态先到、重复成交、迟到旧终态|只按唯一成交入账。两侧未对齐时不释放未确认部分，旧单回报不得释放新单。核对 TradeID、交易日和订单关联。|
|全成后部分平仓|全成仅将预占转持仓；平仓发单不增加额度，平仓成交几手才腾出几手。|

## 回传给审核人

每单给出原始事件时间线、映射后时间线和最终委托、成交、持仓查询三方对账。保留单调接收顺序和来源，跨主机不直接相减计算延迟。

```text
交易日 | 仿真场所 | 合约 | clientOrderId | OrderRef | OrderSysID | TradeID
接收序号 | 时间 | 来源/回调 | 原始OrderStatus/OrderSubmitStatus | 错误码/脱敏原因
原委托量 | 原始累计/剩余 | 单笔成交量 | 映射status/filledQty/remainingQty
单腿H/R/可用 | 链H/R/可用 | 策略H/R/可用 | 在途锁 | 通过/失败/未覆盖
```

失败时停止新增测试订单，先核对柜台活动单并撤净仿真余单，确认成交与持仓，再保存复现步骤。重启恢复与不明终态的自动对账不在本轮实现范围内。
