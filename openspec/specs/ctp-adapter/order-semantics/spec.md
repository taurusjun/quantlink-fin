# ctp-adapter/order-semantics Specification

## Purpose
定义 fin CTP adapter 的报单语义契约：有效期映射、剩余数量、终态粘滞、成交编号与订单归属字段，保证报告与柜台语义一致。

## Requirements

### Requirement: 报单有效期按订单类型映射
adapter SHALL 根据订单请求的 timeInForce 设置 CTP 报单的 TimeCondition、VolumeCondition 和 MinVolume；FAK MUST 映射为 IOC + AV + MinVolume=1，DAY MUST 映射为 GFD + AV + MinVolume=1，IOC/FOK MUST 映射为 IOC + CV + MinVolume=qty；MUST NOT 对所有订单硬编码 GFD。

#### Scenario: FAK 报单
- **WHEN** 订单请求的时间条件为 FAK
- **THEN** 发给 CTP 的请求使用 IOC、AV、MinVolume=1，未成交部分在柜台不残留

#### Scenario: DAY 报单
- **WHEN** 订单请求的时间条件为 DAY
- **THEN** 发给 CTP 的请求使用 GFD、AV、MinVolume=1

#### Scenario: IOC/FOK 报单
- **WHEN** 订单请求的时间条件为 IOC 或 FOK
- **THEN** 发给 CTP 的请求使用 IOC、CV、MinVolume 等于订单数量

### Requirement: 剩余数量直接使用 CTP VolumeTotal
adapter SHALL 在委托回报和委托快照中直接使用 CTP `VolumeTotal` 作为 remainingQty，MUST NOT 再用 `VolumeTotal - VolumeTraded` 二次扣减；原始数量 SHALL 使用 `VolumeTotalOriginal`。

#### Scenario: 部分成交的剩余量
- **WHEN** CTP 回报原始数量 5、已成交 2、VolumeTotal 为 3
- **THEN** remainingQty 为 3 而不是 1

#### Scenario: 全部成交
- **WHEN** CTP 回报 VolumeTotal 为 0
- **THEN** remainingQty 为 0，与 FILLED 终态一致

### Requirement: 终态订单不被迟到回报回退
已进入终态（FILLED、CANCELED、REJECTED、EXPIRED、SEND_FAILED 等）的订单 SHALL 保持终态；迟到的撤单失败、重复或过期回报 MUST NOT 将终态改回非终态或改变已确认的终态状态。

#### Scenario: 迟到撤单失败
- **WHEN** 订单已经处于 FILLED 或 CANCELED 后收到撤单失败回报
- **THEN** 订单终态保持不变，迟到回报被记录但不覆盖状态

#### Scenario: 重复回报
- **WHEN** 同一订单的回报重复到达
- **THEN** 幂等处理，不重复记账、不产生状态回退

### Requirement: 成交编号格式统一
adapter 与柜台快照的成交编号 SHALL 使用可比较的统一格式，包含账户、交易日和原始成交编号等必要作用域；委托回报、成交回报、查询快照和去重 MUST 使用同一格式与口径。

#### Scenario: 回报与快照对账
- **WHEN** 本地成交回报与柜台成交快照描述同一笔成交
- **THEN** 两者规范化后的成交编号一致，可正确去重和对账

#### Scenario: 跨日成交编号
- **WHEN** 同一原始成交编号出现在不同交易日或账户
- **THEN** 规范化后的键仍能区分，不误判为重复成交

### Requirement: 回报保留订单归属元数据
OrderReport 和 TradeReport SHALL 保留下单请求的 requestId、strategyKey、deploymentId、deploymentGeneration、orderEpoch、routeId、environment 等归属字段；元数据缺失或未知订单 MUST 明确告警/审计，不得静默丢失或错误归属。

#### Scenario: 已知订单的回报与成交
- **WHEN** 已知 clientOrderId 的委托回报或成交回报到达
- **THEN** 报告中的归属字段与下单请求一致

#### Scenario: 未知或元数据缺失的回报
- **WHEN** 回报对应未知 clientOrderId 或元数据缺失
- **THEN** 不静默丢弃，记录告警/审计并按既定异常路径处理
