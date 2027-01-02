# ctp-adapter/event-loop Specification

## Purpose
定义 fin CTP adapter 的事件驱动运行约束：单写者事件循环、优先级处理、真实时钟定时、异步柜台查询、非阻塞文件写入与可观测性。

## Requirements

### Requirement: 统一事件循环与单写者发布
adapter SHALL 在单一事件循环线程中处理 Aeron order/cancel 请求、CTP 回报/成交/行情/查询响应和定时任务；所有共享状态（订单、持仓、查询状态、orderMeta_）的修改以及 Aeron publication/buffer 的写入 MUST 只由该事件循环执行；CTP 回调线程 MUST 只投递不可变事件，不得直接写共享状态或 Aeron。

#### Scenario: 回调线程与主循环并发产生事件
- **WHEN** CTP Trader/MD 回调线程产生回报、成交或行情，同时主循环正在处理其他事件
- **THEN** 回调线程只把事件放入队列，由事件循环串行处理，Aeron publication/buffer 不存在并发写

#### Scenario: 订单/撤单请求串行处理
- **WHEN** order/cancel 流中同时有多条请求
- **THEN** 事件循环按到达顺序逐条调用 CTP 下单/撤单并发布结果，保持单写者语义

### Requirement: 订单与回报优先于低优先级事件
事件循环 SHALL 优先处理订单请求、撤单、委托回报和成交；这些事件 MUST 不丢弃、不合并；行情和低优先级维护任务 MAY 延后或合并，但 MUST 不得阻塞订单和回报路径。

#### Scenario: 行情洪峰与订单回报同时到达
- **WHEN** 大量行情事件与订单回报/成交同时积压
- **THEN** 事件循环先处理订单回报/成交，行情按优先级延后或合并，订单回报/成交不丢失

#### Scenario: 查询响应与订单请求同时到达
- **WHEN** 柜台查询响应到达时已有待处理订单请求或回报
- **THEN** 订单请求/回报先处理，查询结果随后发布，不阻塞交易路径

### Requirement: 真实时钟定时任务
adapter SHALL 使用单调时钟截止时间调度周期任务，MUST NOT 使用固定 `sleep(100ms)` 或按循环次数取模作为周期时钟；无事件时事件循环 MUST 等待最近截止时间或新事件到达。

#### Scenario: 空闲等待
- **WHEN** 没有待处理事件且最近定时任务在 5 秒后到期
- **THEN** 事件循环等待事件或该截止时间，不执行固定 100ms 轮询；新订单事件到达时立即唤醒

#### Scenario: 周期任务不随循环速度漂移
- **WHEN** 主循环因短暂负载变慢或变快
- **THEN** 健康文件、MD 静默检查、查询、费率刷新和收盘查询仍按各自 deadline 触发，不依赖循环次数

### Requirement: Aeron order/cancel 消费不固定截断
adapter SHALL 在有消息时按时间或条数预算连续消费 Aeron order/cancel subscription；MUST NOT 因每轮固定 fragmentLimit=10 和固定 100ms 间隔使第 11 笔之后的请求额外延迟 100ms；无消息时 SHOULD 短暂空闲退避或等待。

#### Scenario: 突发 20 笔请求
- **WHEN** order/cancel 流一次积压 20 笔请求
- **THEN** 事件循环在预算内连续消费并处理，不等待下一轮 100ms

#### Scenario: 无消息空闲
- **WHEN** order/cancel 流为空且无到期任务
- **THEN** 事件循环进入空闲等待，不无界忙等

### Requirement: 异步柜台查询不阻塞交易路径
账户、持仓、委托、成交、费率、保证金等柜台查询 SHALL 发送请求后立即返回并按 requestId 异步关联响应；同一时间与 CTP 查询频率约束内的调度 MUST 在后台/定时任务进行；运行期查询 MUST NOT 阻塞事件循环或订单/回报；响应超时、失败或不完整时 MUST 丢弃并告警，不得发布完整快照。

#### Scenario: 查询无响应或超时
- **WHEN** 运行期发起账户或持仓查询后柜台长时间不返回
- **THEN** 事件循环继续处理订单和回报，查询到期后告警且不发布不完整快照

#### Scenario: 查询完整返回
- **WHEN** 某查询的响应以 isLast 收齐且无错误
- **THEN** 事件循环发布对应快照或查询结果

#### Scenario: 部分响应或错误
- **WHEN** 查询返回错误或只返回部分数据
- **THEN** 结果被丢弃并记录告警，不覆盖已有快照

#### Scenario: 费率或保证金刷新
- **WHEN** 到达费率/保证金刷新时间
- **THEN** 刷新任务在后台执行并按限流发送，不阻塞订单、撤单和回报

### Requirement: 启动查询与运行期查询分离
启动阶段需要的基础查询 SHALL 在有限期限内等待并有超时 fail-closed 处理；进入运行期后所有柜台查询 MUST 使用异步非阻塞路径。

#### Scenario: 启动查询超时
- **WHEN** 启动阶段基础查询在限定时间内未完成
- **THEN** adapter 拒绝进入可交易就绪状态并记录告警，不能假装数据完整

#### Scenario: 运行期查询
- **WHEN** adapter 已运行后收到查询请求
- **THEN** 请求异步发出，事件循环不被等待结果阻塞

### Requirement: 文件写入移出事件循环
orderMeta_ 快照、健康文件、费率/保证金 CSV 等文件写入 SHALL 由独立 writer 线程异步、限频并优先原子替换完成；事件循环 MUST NOT 同步写盘。

#### Scenario: 新订单伴随订单元数据变化
- **WHEN** 事件循环处理新订单并更新 orderMeta_
- **THEN** 文件写入由 writer 线程在后台完成，事件循环立即继续处理后续事件

#### Scenario: 写文件失败
- **WHEN** writer 线程写文件失败
- **THEN** 记录错误并保留内存中权威状态，不影响交易事件循环

### Requirement: 订单元数据访问线程安全
orderMeta_ 的读写 SHALL 仅在事件循环单写者内完成，或由明确的互斥保护；CTP 回调线程 MUST NOT 无锁读写 orderMeta_；orderMeta 持久化与重启恢复 MUST 保持与现有 clientOrderId 映射一致。

#### Scenario: 回调填充订单元数据
- **WHEN** 订单回报到达并需要填充 requestId/strategyKey/deploymentId 等元数据
- **THEN** 元数据读取在事件循环内完成或受锁保护，无并发读写竞态

### Requirement: 延迟和队列可观测
adapter SHALL 使用单调时钟记录订单请求入队到 CTP 发送、CTP 回报/成交到 Aeron 写入、行情到 Aeron、查询发出到响应发布、事件队列深度和事件循环等待时间；指标/日志 MUST 能在不阻塞热路径的前提下汇总。

#### Scenario: 延迟与积压观测
- **WHEN** adapter 处理订单、回报、行情和查询
- **THEN** 各段耗时与队列深度被记录，可比较改动前后 p99 并识别查询超时或积压

### Requirement: 启动查询瞬时流控重试
启动门禁查询遇到 CTP 瞬时流控错误（`ReqQry... rc=-2`、`rc=-3`）或会话尚未就绪时，ADAPTER SHALL 在 `QF_STARTUP_QUERY_TIMEOUT_MS` 内按查询间隔重试并保持 fail-closed；MUST NOT 因单次瞬时流控错误立即退出。

#### Scenario: 登录后首次账户查询返回 rc=-2
- **WHEN** 登录流程刚完成且 CTP 查询流控返回 `ReqQryTradingAccount rc=-2`
- **THEN** adapter 重新将账户查询入队，等待查询间隔后重试；在超时前成功则继续启动，超时则失败退出
