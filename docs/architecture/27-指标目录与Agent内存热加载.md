# 27. 指标目录与 Agent 内存热加载设计

- 日期：2026-11-11
- 状态：V1 设计
- 关联：
  - `docs/tasks/T-058-indicator-producer-ownership.md`
  - `quantlink-trading/docs/architecture/tbsrc-indicator-calculation.md`

## 1. 结论

V1 采用最简模型：

```text
指标必须绑定柜台
同柜台所有指标共享
Agent 全量载入本柜台指标目录
运行期不读指标数据库
新增/删除指标热加载
值放在 Agent 内存 KV
策略只按 key 读值
```

不再引入：

```text
全局指标
策略私有指标
STRATEGY_GROUP
definition/scope 双层
```

指标的唯一归属是：

```text
counterparty_id
```

pair 指标也属于柜台，所有同柜台策略都可以选择。

## 2. 四层对象

```text
Operator          代码里的运算函数：EMA / PAIR_SPREAD / ...
Indicator         一条指标配置：operator + inputs + params + timeframe + counterparty
IndicatorState    运行期状态：窗口、上一期 EMA、bar 等
IndicatorValue    对外值：value + status + asOf + version
```

### 2.1 Operator

Operator 是代码，不热加载：

```java
public interface IndicatorOperator {
    String code();
    int version();
    IndicatorState createState(IndicatorSpec spec);
}
```

新增/修改 operator 代码仍然需要发布和重启 Agent。  
热加载只负责新增/删除/修改 **指标配置**。

### 2.2 Indicator

```json
{
  "key": "v1|SIMNOW|SHFE|au2612|EMA|1m|period=13|field=last",
  "counterpartyId": "SIMNOW",
  "operator": "EMA",
  "operatorVersion": 1,
  "inputs": [
    {"counterparty": "SIMNOW", "exchange": "SHFE", "instrument": "au2612"}
  ],
  "params": {"period": 13, "field": "last"},
  "timeframe": "1m",
  "displayName": "EMA(au2612, 13, 1m) @ SIMNOW",
  "producerId": "agent-simnow-01",
  "enabled": true
}
```

pair：

```json
{
  "key": "v1|SIMNOW|SHFE|au2612,ag2612|PAIR_SPREAD|1m|ratio=0.82",
  "counterpartyId": "SIMNOW",
  "operator": "PAIR_SPREAD",
  "inputs": [
    {"counterparty": "SIMNOW", "exchange": "SHFE", "instrument": "au2612"},
    {"counterparty": "SIMNOW", "exchange": "SHFE", "instrument": "ag2612"}
  ],
  "params": {"ratio": 0.82},
  "timeframe": "1m"
}
```

### 2.3 IndicatorState

每个 key 在 Agent 中只有一份：

```text
IndicatorState
  ├─ 输入窗口 / EMA 状态 / bar 状态
  ├─ lastInputAsOf
  ├─ warmup 计数
  └─ operator 私有字段
```

### 2.4 IndicatorValue

```java
record IndicatorValue(
    double value,
    IndicatorStatus status,   // OK / WARMUP / STALE / NO_DATA / STOPPED
    long asOf,
    long seq,
    long catalogVersion,
    String producerId
) {}
```

`value` 和 `state` 必须分开：

- `state` 可变，只由 producer 线程写
- `value` 对外是不可变快照
- 策略只读 `value`，不能读 `state`

## 3. 指标 key

key 是唯一身份，不含策略：

```text
v1|<counterparty>|<exchange>|<inputs>|<operator>|<timeframe>|<params>
```

示例：

```text
v1|SIMNOW|SHFE|au2612|EMA|1m|period=13|field=last
v1|SIMNOW|SHFE|au2612,ag2612|PAIR_SPREAD|1m|ratio=0.82
```

规则：

- `operatorVersion` 参与 key
- 参数顺序固定
- 数字规范化，`13` 和 `13.0` 相同
- 相同 key 复用已有指标
- 不同柜台生成不同 key
- 显示名由后端生成，客户端不传名称
- 名称生成细节见 `T-058` 第 3.12 节

## 4. 总体架构

```text
┌──────────────── Control Plane ────────────────┐
│ 指标定义 DB / 校验 / 版本 / 管理 UI           │
│ Catalog Builder                               │
└───────────────────┬───────────────────────────┘
                    │ Catalog Snapshot / Delta
                    │ Aeron 或 HTTP+WS
┌───────────────────▼───────────────────────────┐
│ Agent（每个柜台一个 active producer）        │
│                                               │
│  CatalogStore        版本化指标目录            │
│  OperatorRegistry    指标算子代码              │
│  RouteIndex          行情 -> 指标 key          │
│  StateStore          key -> IndicatorState     │
│  ValueKV             key -> IndicatorValue     │
│  MarketDataSubscriber                         │
└───────────────────┬───────────────────────────┘
                    │ Aeron / WS
         策略 Runner / 管理页面
```

职责边界：

```text
控制面：配置、校验、版本、下发，不计算指标
Agent：载入目录、订阅行情、计算、写 KV、发布
数据库：管理面存储、历史、审计
策略：按 key 读值，不计算共享指标
```

## 5. Agent 启动

```text
1. 读取本地 last-known-good catalog 文件
2. 连接控制面，检查 catalogVersion
3. 控制面版本更新 -> 拉取全量 snapshot
4. 校验 operator/version/params/input/key
5. 构建 RouteIndex
6. 为每个 key 创建 IndicatorState
7. 从本地 warmup 历史恢复状态
8. 订阅本柜台行情
9. 状态置 READY，上报 catalogVersion
```

Agent 启动不直接读指标数据库。

本地文件：

```text
<agent-data>/indicator-catalog.json
<agent-data>/indicator-warmup/
```

如果本地没有 catalog，且控制面不可用：

```text
fail closed
不启动指标计算
策略不能使用指标
```

不能用空目录假装 READY。

## 6. Catalog

### 6.1 全量快照

```json
{
  "catalogVersion": 42,
  "counterpartyId": "SIMNOW",
  "generatedAt": "2026-11-11T15:00:00+08:00",
  "checksum": "sha256:...",
  "operators": {
    "EMA": 1,
    "PAIR_SPREAD": 1
  },
  "indicators": [
    {
      "key": "...",
      "operator": "EMA",
      "operatorVersion": 1,
      "inputs": [...],
      "params": {...},
      "timeframe": "1m",
      "displayName": "...",
      "enabled": true
    }
  ]
}
```

### 6.2 增量

```json
{
  "baseVersion": 42,
  "newVersion": 43,
  "adds": [ ... ],
  "updates": [ ... ],
  "removes": ["v1|..."]
}
```

规则：

- 版本单调递增
- 幂等：同一版本重复应用不产生副作用
- 版本跳跃：请求全量 snapshot
- checksum 不匹配：拒绝整批
- 任一条校验失败：拒绝整批，保留旧版本

## 7. 热加载

### 7.1 新增

```text
UI -> DB -> Catalog v43 -> Agent ADD delta
Agent:
  1. 校验 operator 是否存在
  2. 校验 inputs 是否属于本柜台
  3. 校验 key 是否重复
  4. 创建 IndicatorState
  5. warmup
  6. 加入 RouteIndex
  7. ACK v43
```

状态先为 `WARMUP`，满足样本后变 `OK`。  
不能预热期间发布 0 冒充有效值。

### 7.2 删除

```text
1. 检查 strategy_indicator_binding
2. 有策略引用 -> 409，不允许删除
3. 无引用 -> REMOVE delta
4. Agent 移除路由
5. 状态 STOPPED
6. 释放 State
7. ACK
```

不能让策略在删除后静默读到旧值。

### 7.3 修改

语义字段变更必须生成新 key：

```text
inputs
operator
operatorVersion
params
timeframe
```

显示名、颜色、备注等非语义字段可以原地更新。

参数变更示例：

```text
旧：v1|SIMNOW|SHFE|au2612|EMA|1m|period=13
新：v1|SIMNOW|SHFE|au2612|EMA|1m|period=21
```

两个 key 并存，旧策略继续用旧 key，迁移后旧 key 再 retire。

### 7.4 原子切换

Agent 不能在收 tick 时半更新目录。使用 copy-on-write：

```java
AtomicReference<CatalogPlan> planRef;
```

```text
1. 基于旧 plan 构建新 plan
2. 新 plan 包含 specs + routeIndex + states
3. 全量校验
4. 一次性 swap
5. 在途 tick 继续使用旧 plan
6. 旧 plan 引用归零后释放
```

tick 路径不加锁。

### 7.5 ACK

```json
{
  "agentId": "agent-simnow-01",
  "counterpartyId": "SIMNOW",
  "catalogVersion": 43,
  "status": "APPLIED",
  "appliedAt": "...",
  "indicatorCount": 128
}
```

失败：

```json
{
  "status": "REJECTED",
  "reason": "OPERATOR_NOT_FOUND: EMA2"
}
```

控制面管理页必须显示每个 Agent 的加载版本和错误。

## 8. 计算路径

```text
SIMNOW tick
  -> (SIMNOW, SHFE, au2612)
  -> RouteIndex
  -> 受影响的 key 列表
  -> 每个 key 的 IndicatorState.onTick
  -> 计算新值
  -> ValueKV.put
  -> 发布增量
```

“全部指标载入内存”不等于每个 tick 全量重算。

正确语义：

```text
所有 enabled 指标都有 State
tick 只驱动输入命中的指标
```

pair 指标注册到两条 leg：

```text
(SIMNOW, SHFE, au2612) -> PAIR_SPREAD key
(SIMNOW, SHFE, ag2612) -> PAIR_SPREAD key
```

任一条 leg 更新都触发：
- 更新对应 leg 状态
- 检查两腿是否新鲜
- 计算 spread
- 任一腿缺失 -> `STALE` / `NO_DATA`

## 9. Value KV

```text
ValueKV: Map<IndicatorKey, IndicatorValue>
```

要求：

- 一个 key 一个 writer
- 读者无锁
- value 不可变
- 每次写入带 `seq` 和 `asOf`
- 定期发布 heartbeat，避免 UI 无法区分“未更新”和“没数据”

状态机：

```text
LOADED -> WARMUP -> OK
                 -> STALE
                 -> NO_DATA
                 -> STOPPED
```

判定：

```text
没有行情             -> NO_DATA
样本不足             -> WARMUP
行情超过阈值未更新   -> STALE
指标被删除/禁用      -> STOPPED
```

策略读取：

```java
var v = kv.get(key);
if (v == null || v.status() != OK || stale(v)) {
    // 禁止新开仓；平仓仍允许
}
```

不能 fallback 到其他柜台，也不能用 0 代替。

## 10. 策略如何使用

策略配置只存 key：

```text
strategy_indicator_binding:
  strategy_id = PAIR-B
  indicator_key = v1|SIMNOW|SHFE|au2612,ag2612|PAIR_SPREAD|1m|ratio=0.82
```

运行期：

```text
同进程：直接读 Agent ValueKV
跨进程：Agent 通过 Aeron 发布快照/增量，策略进程维护只读副本
```

策略不计算共享指标。

策略自己的入场/出场阈值、仓位状态、风控参数不是指标，保存在策略配置里。

## 11. Pair 指标

pair 指标是普通柜台共享指标：

```text
PAIR_SPREAD(au2612, ag2612, ratio=0.82) @ SIMNOW
```

特点：

- 一个 key
- 多个 inputs
- 一个 producer
- 所有 SIMNOW 策略可选
- 不同 ratio 生成不同 key
- 不依赖策略持仓或订单

V1 限制：

```text
所有 inputs 必须属于同一 counterparty
```

跨柜台 pair 暂不支持。  
以后需要时扩展为每个 input 独立 counterparty，并引入显式跨柜台 producer，不能退回全局行情。

## 12. 管理面板

指标中心只有一层：

```text
柜台选择：SIMNOW
指标列表
```

列表列：

```text
指标名称
输入合约
算子/参数
value / asOf / status
producer
被哪些策略引用
catalogVersion
Agent 加载状态
```

操作：

```text
新增
删除（有引用则 409）
禁用（STOPPED）
查看使用策略
查看热加载状态
```

创建：

```text
选择柜台
选择输入合约
选择算子/参数
后端生成 key 和 displayName
同 key 已存在 -> 返回已有指标
```

不再有：

```text
私有指标
策略组
发布为公共
```

## 13. 失败与一致性

### 控制面不可用

```text
Agent 使用 last-known-good catalog 继续运行
不能热加载
告警
```

### Agent 重启

```text
本地 catalog
+ 本地 warmup 历史
-> 恢复 State
-> 重新订阅行情
```

### 热加载失败

```text
保留旧 CatalogPlan
新版本不生效
ACK REJECTED
管理页显示原因
```

### Agent 崩溃

```text
策略读到 STALE/NO_DATA
禁止新开仓
平仓允许
告警
```

### 多 Agent 同柜台

```text
一个 counterparty 只能有一个 active producer
用 lease/fencing 保证唯一
standby Agent 可以加载 catalog，但不发布值
```

## 14. 内存与容量

需要估算：

```text
IndicatorSpec 数量
每个 State 的窗口长度
bar 历史长度
期权链指标数量
ValueKV 条目数
```

建议：

- key 内部用 `int indicatorId` 索引，避免热路径字符串 hash
- State 用原始数组/环形缓冲
- tick 路径不分配对象
- value 只在变化或心跳时发布
- 对期权链按 underlying/expiry 批量管理

“全部载入”指当前 Agent 所属柜台的全部 enabled 指标，  
不是所有柜台的全部指标。

## 15. API / 协议

管理面：

```text
GET  /api/v1/counterparties/{id}/indicator-catalog
GET  /api/v1/indicator-catalog/version
POST /api/v1/indicators
DELETE /api/v1/indicators/{key}
GET  /api/v1/indicators/{key}/value
GET  /api/v1/agents/{agentId}/indicator-status
```

Agent 内部：

```text
GET  /internal/indicator-catalog?counterpartyId=SIMNOW
POST /internal/indicator-catalog/delta
POST /internal/indicator-catalog/ack
```

如果使用 Aeron，则用对应的 control stream：

```text
CATALOG_SNAPSHOT
CATALOG_DELTA
CATALOG_ACK
```

## 16. 与 tbsrc 的关系

继承：

```text
配置驱动指标
tick 增量计算
按 instrument 路由
多合约指标注册到多条 leg
时间窗口指标
Instrument 派生价格
```

替换：

```text
每策略 new 一套指标对象
if/else 工厂
字符串参数无校验
只有 value/isValid
Calculate() 改 last_value
无历史/无 warmup
配置顺序依赖
```

目标：

```text
tbsrc 的增量计算
+ 柜台级共享
+ 版本化 Catalog
+ 内存热加载
+ 统一 KV
```

## 17. 实施顺序

```text
1. OperatorRegistry + 参数 schema
2. Indicator key + Catalog schema
3. Agent 本地 catalog 快照
4. RouteIndex + StateStore + ValueKV
5. 全量加载 + warmup
6. Catalog Delta 热加载 + 原子切换 + ACK
7. 策略按 key 读值
8. 管理面板指标中心
9. 删除保护、版本迁移、故障回滚
```

## 18. 验收

- Agent 启动后不查指标数据库
- 本柜台所有 enabled 指标在内存中
- 新增 EMA/PAIR_SPREAD 指标不重启 Agent
- 删除被引用指标返回 409
- 热加载失败保留旧版本
- catalog 版本跳跃自动拉全量
- tick 只更新受影响指标
- pair 指标被同柜台所有策略共享
- 一条 leg 缺失返回 STALE，不返回 0
- Agent 重启后从本地 catalog + warmup 恢复
- 策略停止不影响公共指标
- 同柜台只有一个 active producer

## 19. 不做的事

```text
不做全局指标
不做策略私有指标
不做跨柜台 pair（V1）
不做管理面计算指标
不做运行期读指标 DB
不做任意代码热加载
```

Operator 代码新增/修改仍需发布和重启；  
热加载只针对指标配置。

## 20. 最终模型

```text
Agent   = 版本化指标目录 + 内存计算引擎 + KV
控制面  = 指标配置 + 校验 + 版本 + 下发
数据库  = 管理面存储 + 历史 + 审计
策略    = 按 key 读值
```

一句话：

```text
指标属于柜台，目录在 Agent 内存，值在 KV，热加载只换配置不换进程。
```
