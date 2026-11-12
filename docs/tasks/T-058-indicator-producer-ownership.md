# T-058 指标生产者所有权与 OPT 指标修复

> 状态：修复方案，待实施  
> 关联问题：`OPT_*` 指标不更新、Agent 加载定义未按策略过滤、控制面不校验生产者  
> 关联文档：`docs/architecture/24-实时推送与Agent计算边界.md`  
> V1 简化模型：`docs/architecture/27-指标目录与Agent内存热加载.md`  
> 说明：本文第 3.13-3.15 节的 PRIVATE/GROUP 是历史方案，V1 不实现；V1 以 `27` 号文档为准。  
> V1 明确：无私有指标、pair 指标同柜台共享、不支持指标依赖指标、不支持跨柜台 pair。  
> 本文中与此冲突的验收和实现步骤均以 `27` 号文档为准。  
> 正文中的 `indicator_defs.strategy_id`、`indicator_values`、owner 校验、PRIVATE/STRATEGY_GROUP 和旧表迁移步骤仅作历史参考，禁止按正文实施。

## 1. 问题结论

当前指标链路不是“策略按 `strategy_id` 自动关联”，而是以下四个缺口叠加：

1. `indicator_defs.strategy_id` 已存在，但 Agent 查询没有使用它。
2. `IndicatorDefMapper` 只加载 `EMA/SPREAD`，没有加载 `OPT_*`。
3. `IndicatorPublisher` 没有 `OPT_IV_RANK` 实现。
4. `IndicatorStreamConsumer` 只按 `indicator_id` 入库，不校验发布者是否是该指标的 owner。

结果是：

```text
策略 A 的 Runner 可能加载并计算策略 B 的私有指标
OPT 指标没有定义加载，永远不会发布
旧值没有生产者更新时，UI 继续显示历史值
```

## 2. 修复原则

### 2.1 单指标单生产者

```text
私有指标：只有 strategy_id 对应的策略 Runner 可以发布
全局指标：只有管理面或指定的独立生产者可以发布
```

### 2.2 定义查询必须显式限定 owner

数据库里的 `strategy_id` 只是归属字段，SQL 不会自动过滤。Agent 必须查询：

```sql
WHERE enabled
  AND strategy_id = #{strategyId}
  AND indicator_type IN (...)
```

全局指标不能在每个 Runner 中重复计算；如果要保留全局指标，需要单独的全局生产者和 `producer_id`。

### 2.3 不发布假值

没有行情、没有历史、没有成交时：

```text
不发布 0
发布 stale=true 或 NO_DATA
或者不发布并让管理面显示 N/A
```

### 2.4 消费端做 owner 校验

即使 Agent 错误发布，控制面也不能静默写入：

```text
decoded indicator_id -> indicator_defs.strategy_id
发布消息中的 strategy_id / producer_id
不匹配则丢弃 + 告警 + 计数
```

### 2.5 三层指标与市场维度

建议把“指标”拆成三层，但这三层是**归属/可见性层**，不是行情作用域：

```text
GLOBAL           跨策略可见；可以是模板、聚合值或指定唯一生产者的共享指标
COUNTERPARTY     绑定 counterparty_id（可再加 exchange）的柜台指标
STRATEGY_PRIVATE 绑定 strategy_id/account_id 的策略私有指标
```

行情维度仍然必须独立存在：

```text
counterparty_id
exchange
instrument_id       具体合约，例如 au2612C920
underlying_id       标的，例如 au2612
expiry / call_put / strike  期权元数据，从 instrument 主数据取
timeframe
```

规则：

1. **GLOBAL 不能等于“无行情作用域”**
   - 如果同一 `au2612` 在 SIMNOW/SIMSHENGLI/SIMVENUE 价格不同，全局指标不能只存一个未标注的值。
   - 要么是明确的聚合值（写明成员和聚合规则），要么是“公共定义 + 每个柜台一个实例”。

2. **COUNTERPARTY 指标**
   - 必须带 `counterparty_id`，并建议带 `exchange`。
   - 由该柜台对应的 Agent/生产者计算。
   - 只允许该柜台的行情驱动，不能回退到其他柜台。

3. **STRATEGY_PRIVATE 指标**
   - 带 `strategy_id`，并继承策略绑定的 `counterparty_id/account_id`。
   - 只能由该策略 Agent 发布。
   - 策略配置里的 `indicators` 应该引用私有实例；引用公共指标时必须显式带柜台作用域。

### 推荐数据模型

```text
indicator_definition          -- 公共定义/模板，不含行情值
  definition_id
  indicator_type
  name
  underlying_id
  exchange
  params_json
  timeframe

indicator_scope               -- 具体的生产者/可见性/行情作用域
  scope_id
  definition_id
  scope_type                -- GLOBAL / COUNTERPARTY / STRATEGY
  counterparty_id           -- COUNTERPARTY/STRATEGY 必填；GLOBAL 聚合可为空
  account_id
  strategy_id               -- STRATEGY 必填
  producer_id               -- 唯一生产者
  aggregation_rule          -- 仅 GLOBAL 聚合使用
  enabled
  UNIQUE (definition_id, scope_type, counterparty_id, account_id, strategy_id)

indicator_value
  scope_id                  -- 值挂在 scope，不直接挂在 definition
  ts
  value
  status                    -- OK / STALE / NO_DATA
```

如果暂时不拆表，至少要在现有 `indicator_defs` 上补：

```text
scope_type
counterparty_id
exchange
underlying_id
instrument_id
producer_id
aggregation_rule
```

并保证：

```text
私有指标：counterparty_id = 策略绑定柜台
柜台指标：counterparty_id 非空
全局聚合：aggregation_rule + 成员范围明确
```

### 公共定义相同、不同柜台行情怎么驱动

推荐：

```text
一个公共 definition
  -> N 个 counterparty scope
  -> 每个 scope 有自己的 producer 和 value
```

例如：

```text
definition: EMA(au2612, 13/51)
  scope: SIMNOW/SHFE      producer=agent-simnow-01
  scope: SIMSHENGLI/SHFE  producer=agent-shengli-01
  scope: SIMVENUE/SHFE    producer=agent-simvenue-01
```

每个 scope 只读自己的 `(counterparty, exchange, au2612)` 行情，分别发布。  
如果页面要显示一个“全局值”，必须明确它来自：

- 当前选中的柜台，还是
- 聚合规则（例如最新更新时间优先、指定主柜台、加权等）

不能把三个柜台的值互相覆盖。

### 合约/品种维度

需要，但用途不同：

```text
instrument_id：具体行情和指标计算对象，必填
underlying_id：期权标的/价差组合的标的，期权指标必填
product_id：品种聚合/页面分组，可从 instrument 主数据派生，通常不必单独存
exchange：同一合约的交易所维度，应随 counterparty 一起校验
```

因此建议的最小业务键：

```text
definition_id + scope_type + counterparty_id + exchange
              + instrument_id/underlying_id + timeframe
```

`symbol` 文本不能单独作为唯一键，因为它无法区分柜台、交易所和期权行权价。

### 2.6 指标名称唯一性

指标名称的规则：

```text
策略私有指标名称
  不能与全局指标名称重复
  不能与柜台指标名称重复
  不能与其他策略的私有指标名称重复
```

即：**显示名称全局唯一**，技术 ID 仍然按 scope 唯一。

#### 推荐做法

定义名只存在公共定义层：

```text
indicator_definition
  name = "EMA(au2612, 13/51)"
```

柜台实例不单独命名，显示时派生：

```text
EMA(au2612, 13/51) @ SIMNOW
EMA(au2612, 13/51) @ SIMSHENGLI
```

策略私有指标如果确实需要独立参数，则拥有自己的定义名：

```text
SIMNOW-NIGHT-OPT · EMA(au2612, 12/26)
```

这样不会出现“同一个公共定义在三个柜台各存一个名字”的重复数据。

#### 数据库约束

```sql
CREATE UNIQUE INDEX uq_indicator_definition_name
ON indicator_definition (lower(btrim(name)));
```

应用层还要做：

- trim
- 连续空格归一
- 大小写不敏感
- 中文/英文统一按规范化后的 key 比较
- 重名返回 HTTP 409，不要静默加后缀

#### 策略私有指标的命名

创建策略私有指标时，默认建议：

```text
<策略显示名> · <基础指标名>
```

例如：

```text
SIMNOW-NIGHT-OPT · EMA(au2612, 13/51)
```

复制策略时：

```text
新策略名 · <基础指标名>
```

不能直接复制原名称，否则会与源策略或公共指标重名。

#### 什么时候不该新建私有指标

如果参数完全相同：

```text
同一个 counterparty
同一个 instrument
同一个 EMA 参数
同一个 timeframe
```

应该直接引用柜台公共指标实例，而不是创建一个名称不同的私有副本。私有指标只用于：

- 参数不同
- 行情作用域不同
- 策略需要独立历史/独立计算
- 策略隔离要求

#### 测试

- 创建私有指标名称 = 全局指标名称 → 409
- 创建私有指标名称 = 已有柜台定义名称 → 409
- 两个策略创建同名私有指标 → 第二个 409
- 大小写/前后空格不同但规范化相同 → 409
- 复制策略自动生成不重名的私有指标名
- 公共定义在多个柜台有实例，但定义名只出现一次

### 2.7 不应存在“无柜台的全局行情指标”

系统中的行情只有：

```text
counterparty + exchange + instrument
```

不存在一个“全局行情”可以同时代表 SIMNOW / SIMSHENGLI / SIMVENUE。  
因此按行情驱动的指标不应该有“全局值”。

正确的指标层级调整为：

```text
INDICATOR_DEFINITION    公共定义/模板，不是值
COUNTERPARTY           柜台公共指标，必须有 counterparty_id
STRATEGY_PRIVATE        策略私有指标，必须有 strategy_id
COMPOSITE               可选的跨柜台聚合，必须声明成员和聚合规则
```

“全局”只允许出现在两种非值场景：

1. **公共定义**
   - 例如 `EMA(au2612, 13/51)` 这个公式可以共享
   - 但值仍然按柜台实例分别存在

2. **显式聚合值**
   - 例如“SIMNOW/SIMSHENGLI 双柜台 au2612 最新价均值”
   - 必须记录 `members` 和 `aggregation_rule`
   - 不能作为任何绑定单一柜台策略的默认行情
   - 没有明确规则时，宁可不提供

### 迁移规则

现有 `strategy_id IS NULL` 的指标：

```text
不能继续作为“全局行情指标”
```

按以下方式处理：

- 能从 instrument/来源确定柜台的：回填 `counterparty_id`，转为柜台公共指标
- 无法确定来源的：标记 `UNSCOPED`、禁用，并告警
- `delta_pf`、`vega_pf` 这类依赖策略/持仓的“全局”指标：删除或改为策略私有
- 所有行情驱动的指标必须在创建/启用时强制要求 `counterparty_id`

### 最终判定

```text
没有全局行情指标
只有柜台公共指标和策略私有指标
全局只能表示“共享定义”，不能表示“共享行情值”
```

## 3. 代码修改点

### 3.1 `IndicatorDefMapper`

当前：

```java
@Select("""
    SELECT id, indicator_type, symbol
    FROM indicator_defs
    WHERE enabled AND indicator_type IN ('EMA', 'SPREAD')
""")
List<Map<String, Object>> enabledEmaSpread();
```

改为：

```java
@Select("""
    SELECT id, indicator_type, symbol, strategy_id
    FROM indicator_defs
    WHERE enabled
      AND strategy_id = #{strategyId}
      AND indicator_type IN (
          'EMA', 'SPREAD', 'OPT_ATM_IV', 'OPT_25D_RR'
      )
    ORDER BY id
""")
List<Map<String, Object>> enabledForStrategy(@Param("strategyId") String strategyId);
```

`OPT_IV_RANK` 暂不放进 Agent 的实时发布列表；如果实现，再由历史任务或 Agent 计算。

需要同时修改：

- `IndicatorPublisher` 构造时传入 `strategyId`，不要只存字段
- `loadDefinitions()` 调用 `enabledForStrategy(strategyId)`
- 定义变更后支持重新加载，不能只在进程启动时加载一次

### 3.2 `IndicatorPublisher`

需要补：

1. `OPT_ATM_IV`
   - 已有计算，保留
   - 无有效期权报价时发布 `stale=true`，不要发布 0
2. `OPT_25D_RR`
   - 已有计算，保留
   - call/put 25Δ 任一侧缺失时发布 stale
3. `OPT_IV_RANK`
   - 不能使用当前 IV 直接冒充；需要 N 日历史 IV 的 min/max
   - 推荐由独立 `IndicatorHistoryTask` 从 `indicator_daily_history` 计算，或由 Agent 读取历史后发布
   - 实现前应该禁用该定义，不能显示旧值
4. `VEGA`
   - 当前没有生产分支；要么实现组合/单合约 Vega，要么下线该定义
5. 全局 `DELTA`
   - 当前 `delta()` 要求 `strategyId` 非空，`delta_pf` 永远 stale
   - 要么禁止全局 DELTA，要么指定全局生产者/策略归属

### 3.3 `IndicatorStreamConsumer`

当前只做：

```java
indicators.insertValue(id, value, stale ? "STALE" : "OK", "");
```

需要增加：

```text
1. 根据 indicator_id 查询 indicator_defs.strategy_id
2. 对私有指标，要求消息的 strategyId == definition.strategy_id
3. 对全局指标，要求 producer_id == 指定全局生产者
4. 校验失败：丢弃、计数、告警，不写 indicator_values
```

建议新增：

```text
indicator_defs.producer_id
indicator_defs.producer_type
```

如果不加字段，至少用 SBE 消息里的 `strategyId` + definition.strategy_id 做 owner 校验。

### 3.4 指标定义生效

需要明确：

```text
新建/编辑指标后，Runner 什么时候重新加载？
```

当前只在 `IndicatorPublisher` 构造时加载一次。建议：

- 通过 `IndicatorDefMapper` 每次 `publish` 前按 30 秒周期刷新
- 或由 Agent 接收配置版本/generation 通知后重载
- 指标禁用/删除后，立即停止发布并从 UI 标为 `NO_DATA`

## 3.9 数据流与管理面板影响

### 数据流变化

当前：

```text
CTP/SimVenue tick
  -> scoped market-data cache
  -> 每个策略 Runner 各自加载 indicator_defs
  -> Agent IndicatorPublisher 计算
  -> Aeron 2012
  -> IndicatorStreamConsumer 按 indicator_id 入库/WS
```

调整为：

```text
CTP/SimVenue tick
  -> 每个 counterparty 的公共指标 producer
       -> COUNTERPARTY scope 值
  -> 策略私有 producer
       -> STRATEGY scope 值
  -> Aeron 2012（带 scope/producer）
  -> 控制面校验 owner/counterparty 后入库/WS
```

关键变化：

1. **同一个公共定义按柜台产生多个实例**
   - 不能再用一个 `indicator_id` 代表所有柜台。
   - `indicator_id` 建议继续作为 scope 实例 ID；公共定义另有 `definition_id`。
2. **策略 Runner 不再计算公共指标**
   - 公共指标由独立的 per-counterparty producer 计算。
   - 策略 Runner 只算私有指标。
   - 避免策略 A 停止导致策略 B 的公共指标断流。
3. **行情订阅从“策略需要什么”变成“柜台公共指标需要什么”**
   - 公共 producer 要订阅该柜台所有被公共指标引用的 instrument/option strikes。
   - 订阅规模会上升，但计算和网络发布不会乘以策略数量。
4. **消费端校验变复杂**
   - 需要校验 `indicator_id -> scope -> producer/counterparty/strategy`。
   - 需要缓存 ownership，避免每条指标消息查 DB。
5. **事件和存储需要 scope 字段**
   - WS 指标事件至少带 `scopeType`、`counterpartyId`、`exchange`、`instrumentId`。
   - 数据库 `indicator_values`/`indicator_daily_history` 通过 scope ID 区分。
6. **历史/分位计算按 scope**
   - `OPT_IV_RANK` 的历史必须是 `SIMNOW/au2612` 或 `SIMSHENGLI/au2612` 各自的历史，不能合并。
7. **PAIR 指标不适合作为公共柜台指标**
   - 历史方案：PAIR_SPREAD/ZSCORE/HEDGE_LATENCY 依赖策略配对的 legs 和阈值，曾建议保持 STRATEGY_PRIVATE。
   - V1 已改为：pair 指标属于同柜台共享指标，由 CounterpartyIndicatorEngine 计算；见 doc 27。
   - 公开的只能是单合约/标的级指标。
8. **数据量**
   - definitions 数量不会按策略无限膨胀；scopes 约等于柜台数 × 指标定义数。
   - 值更新频率仍由 tick/1s 决定，但重复计算减少，写入目标更明确。
9. **故障影响面**
   - 一个柜台 producer 故障会影响该柜台所有使用公共指标的策略。
   - 这是共享指标的代价，需要 producer 健康检查、stale 状态和告警。

### 管理面板影响

#### 指标中心

当前页面是平铺列表 + “策略 / 未关联”筛选：

```text
/api/v1/indicators        全量
filterStrategy=__none__   未关联
```

调整后：

- 一级切换：
  ```text
  柜台公共 | 策略私有 | 待迁移/UNSCOPED
  ```
- 筛选：
  ```text
  counterparty
  exchange
  instrument/underlying
  strategy
  indicator_type
  status/age
  ```
- 列表列增加：
  ```text
  scope
  counterparty
  exchange
  definition
  producer
  value/asOf
  ```
- “未关联”不应再表示“全局指标”，应改为“待迁移/无作用域”，且默认禁用。
- 新建指标必须选择 scope：
  ```text
  柜台公共：counterparty_id 必填
  策略私有：strategy_id 必填
  ```
- 名称唯一：
  - 公共定义名唯一
  - 柜台实例显示为 `定义名 @ 柜台`
  - 私有名称全局不重复

#### 策略中心/策略向导

- 选择指标时只显示：
  ```text
  当前策略私有
  + 当前策略绑定 counterpary 的公共指标
  ```
- 不再显示其他柜台的公共指标。
- 策略详情：
  - 公共指标显示来源柜台/age
  - 私有指标显示 owner
  - 不再把多个柜台的值混在一个 indicator 卡里
- 复制策略：
  - 私有指标复制并改名
  - 公共指标直接复用，不复制

#### 驾驶舱/期权链

- 驾驶舱指标卡必须显示 scope，例如：
  ```text
  SIMNOW · au2612 · ATM IV
  ```
  或提供柜台选择器。
- 如果要做跨柜台总览，必须使用显式 COMPOSITE，并标注成员和聚合规则。
- 期权链继续按 counterpary/exchange 查询，不能使用“全局 ATM IV”。

#### 告警/规则

- 告警规则要引用 scope，不只引用 indicator_id。
- 相同定义在不同柜台可能同时告警，需要按 scope 分组去重。
- `WARN/CRIT/STALE/NO_DATA` 的状态必须带 counterpary/age。

#### API/兼容性

- `GET /api/v1/indicators` 建议增加：
  ```text
  scopeType
  counterpartyId
  strategyId
  instrumentId
  includeLegacy
  ```
- 旧客户端不传 scope 时：
  - 默认只返回策略私有 + 待迁移，不返回跨柜台混合值
  - 或返回 400，强制调用方明确 scope
- `indicator_id` 变为 scope 实例 ID；策略配置必须迁移。
- WS `indicator` 事件补 scope 字段；旧字段保留一段时间。

### 迁移影响

```text
现有 strategy_id IS NULL 的指标
  -> 有明确来源的回填 counterparty_id
  -> 无法确定的标 UNSCOPED/disabled
  -> PAIR_*/DELTA/VEGA 等策略相关指标转为 private 或下线
```

必须处理的兼容项：

1. 已有策略 config 引用旧 indicator_id。
2. `indicator_versions`/`indicator_daily_history` 的 scope 迁移。
3. 指标名称重复清理。
4. 前端指标筛选和策略向导。
5. E2E/API 测试更新。

### 推荐实施顺序

```text
1. 先增加 scope/producer/counterparty 字段，不删除旧数据
2. 迁移能确定来源的指标，冻结 UNSCOPED
3. 公共 producer + 消费端 owner 校验
4. 策略只引用私有/本柜台公共 scope
5. 指标中心/策略向导/驾驶舱 UI
6. 删除 global fallback 和旧字段
```

### 3.10 柜台公共指标由谁计算

推荐：

```text
CounterpartyIndicatorProducer
每个 counterparty 一个独立 producer
```

它不是策略 Runner，也不是管理面。

职责：

```text
1. 只订阅该柜台的 scoped 行情
2. 只计算该柜台的 COUNTERPARTY scope 指标
3. 以 producer_id + counterparty_id + scope_id 发布
4. 发布心跳、health、stale 状态
5. 不处理订单、不持有策略持仓、不依赖某个策略生命周期
```

部署位置两种可选：

### 方案 A：Agent 内的独立 producer（推荐）

```text
Runtime Agent (agent-simnow-01)
  ├─ strategy runners
  └─ counterparty indicator producer
       └─ CTP/SimNow scoped market data
```

优点：

- 能直接使用该 Agent 已登录的柜台行情
- 不需要第二条 CTP 登录
- 与策略 Runner 分离，策略停止不影响公共指标
- 后续可给 producer 单独健康检查和重启

要求：

- 同一 counterparty 只能有一个 active producer
- 用 `indicator_scopes.producer_id` 或 Agent lease 做 leader 约束
- producer 不能从策略私有的临时行情缓存里取价，必须使用柜台 scoped tick

### 方案 B：独立数据进程/服务

```text
CounterpartyIndicatorService
  -> 订阅 Aeron MD scoped stream
  -> 计算公共指标
  -> 发布 Aeron 2012
```

优点：

- 完全不绑定策略 Runner
- 可单独扩容/重启
- 适合后续多品种、多期权链

代价：

- 需要独立进程管理和行情订阅
- 需要处理与 Agent 的 leader/fencing

### 不推荐

- **管理面计算公共指标**：违反“管理面不计算行情/指标”的架构边界
- **每个策略 Runner 各自计算**：重复计算、互相覆盖、策略停止就断流
- **CTP Adapter 主循环直接计算**：Adapter 负责行情/交易转发，不应把指标计算耦合进热路径
- **多个 Agent 同时计算同一柜台公共指标**：必须 leader 唯一

### OPT_IV_RANK 的特殊性

`OPT_IV_RANK` 不是纯 tick 指标：

```text
ATM IV 当前值
  + N 日历史样本
  -> IV Rank
```

建议：

- `OPT_ATM_IV` / `OPT_25D_RR` 由 counterparty producer 实时计算
- `OPT_IV_RANK` 由同一个 producer 读取该 scope 的 `indicator_daily_history`，或由独立指标历史任务定时计算
- 无历史时发布 `NO_DATA`，不能用当前 IV 冒充

### 策略如何读取

策略 Runner 不计算公共指标，只读：

```text
scopeType=COUNTERPARTY
counterpartyId=自己的绑定柜台
indicatorScopeId=对应实例
```

策略私有指标仍由策略 Runner 自己计算。

### 3.11 示例：EMA(au2612)@SIMNOW 从定义到计算

以 `EMA`、周期 13、1 分钟、`last`、合约 `au2612`、交易所 `SHFE`、柜台 `SIMNOW` 为例。

#### 四层对象

| 层 | 例子 | 存放位置 | 谁创建 | 何时创建 |
|---|---|---|---|---|
| 运算函数 | `EMA(series, period)` | Java 代码 + OperatorRegistry | 开发人员 | 发布版本时 |
| 指标定义 | `EMA(au2612, 13, 1m)` | `indicator_definition` 表 | 用户/策略向导/API | 配置指标时 |
| 柜台作用域 | `EMA(au2612, 13, 1m) @ SIMNOW` | `indicator_scope` 表 | 绑定柜台时 | 创建 scope 时 |
| 指标值 | `500.71` | `indicator_value` / history 表 | counterparty producer | 行情触发计算时 |

#### 1. EMA 运算函数写在哪里

EMA 的算法本身写在代码里，例如：

```java
public final class EmaOperator implements IndicatorOperator {
    @Override
    public String code() {
        return "EMA";
    }

    @Override
    public double compute(double previous, double close, int period) {
        double alpha = 2.0 / (period + 1);
        return alpha * close + (1 - alpha) * previous;
    }
}
```

它只描述：

```text
输入：上一期 EMA、当前收盘价、周期
输出：本期 EMA
```

它不知道：

```text
au2612
SIMNOW
SHFE
1 分钟
```

所以 `EMA` 是**无合约、无柜台的运算函数**，不是一条指标值。

#### 2. 输入 au2612 后成为 EMA(au2612)

当用户在指标中心或策略向导里选择：

```text
指标类型：EMA
合约：au2612
交易所：SHFE
周期：13
时间框架：1m
价格字段：last
```

这时写入一条 **指标定义**：

```text
indicator_definition
  id             = def-ema-au2612-13-1m
  operator_code  = EMA
  exchange       = SHFE
  instrument_id  = au2612
  params_json    = {"period":13,"field":"last","timeframe":"1m"}
  name           = "EMA(au2612, 13, 1m)"
```

这一步才是：

```text
EMA  +  au2612  ->  EMA(au2612, 13, 1m)
```

关键点：

- 不是修改 EMA 运算函数
- 不是每个 tick 创建一次定义
- 是配置阶段创建一条定义记录
- `au2612` 是 **input binding**，不是 EMA 算法的一部分

#### 3. 与 SIMNOW 关联后成为 EMA(au2612)@SIMNOW

定义本身仍然没有柜台。绑定 SIMNOW 时再写一条 **scope**：

```text
indicator_scope
  id              = scope-simnow-ema-au2612-13-1m
  definition_id   = def-ema-au2612-13-1m
  scope_type      = COUNTERPARTY
  counterparty_id = SIMNOW
  strategy_id     = NULL
  producer_id     = agent-simnow-01
  status          = ENABLED
```

唯一约束：

```text
(definition_id, counterparty_id, strategy_id)
```

因此：

```text
同一个 EMA(au2612, 13, 1m)
  @ SIMNOW     -> scope A
  @ SIMSHENGLI -> scope B
```

它们共享定义，但值完全独立。

显示名称是派生的：

```text
def name:  EMA(au2612, 13, 1m)
scope 显示: EMA(au2612, 13, 1m) @ SIMNOW
```

不要为每个柜台再单独取一个指标名。

#### 4. 谁负责触发 SIMNOW 的 au2612 计算

由 SIMNOW 的 `CounterpartyIndicatorProducer` 负责，不是策略 Runner。

Producer 启动时加载自己的 scope：

```sql
SELECT s.id AS scope_id, s.definition_id, d.operator_code,
       d.exchange, d.instrument_id, d.params_json
FROM indicator_scope s
JOIN indicator_definition d ON d.id = s.definition_id
WHERE s.scope_type = 'COUNTERPARTY'
  AND s.counterparty_id = 'SIMNOW'
  AND s.status = 'ENABLED';
```

然后建立订阅索引：

```text
(SIMNOW, SHFE, au2612)
  -> scope-simnow-ema-au2612-13-1m
```

行情到达：

```text
CTP tick:
  counterparty = SIMNOW
  exchange     = SHFE
  instrument   = au2612
  last         = 505.0
  ts           = ...
```

Producer 的处理顺序：

```text
1. 用精确 key 路由：(SIMNOW, SHFE, au2612)
2. 找到该 key 下的所有 scope
3. 更新对应 scope 的 1 分钟 bar
4. bar 收盘时取出 close
5. 用 EMA 定义里的 period=13 计算
6. 写入/发布 scope 的值
```

EMA 计算：

```text
alpha = 2 / (13 + 1) = 0.142857
ema_t = alpha * close_t + (1 - alpha) * ema_{t-1}
```

例如前 13 根 bar 的收盘均值是 500.00：

```text
close = 505.00
ema   = 0.142857 * 505.00 + 0.857143 * 500.00
      = 500.714
```

发布消息：

```text
IndicatorValue
  scopeId       = scope-simnow-ema-au2612-13-1m
  definitionId  = def-ema-au2612-13-1m
  counterparty  = SIMNOW
  exchange      = SHFE
  instrument    = au2612
  value         = 500.714
  asOf          = bar close time
  producerId    = agent-simnow-01
  status        = OK
```

消费端：

```text
IndicatorStreamConsumer
  -> 校验 scope/producer/counterparty
  -> 写 indicator_value
  -> 写 history
  -> WebSocket 推送
```

策略和页面只读取这个 scope 的值，不再自己算。

#### 5. 行情没来会怎样

```text
没有 au2612 tick
  -> 没有新 bar
  -> 不计算
  -> scope 状态为 NO_DATA / STALE

不能用全局行情或 SHFE 其他合约代替
不能用 0 冒充
```

#### 6. EMA(13/51) 怎么办

`EMA(au2612, 13/51)` 不是一个单窗口 EMA。推荐拆成：

```text
EMA(au2612, 13) @ SIMNOW
EMA(au2612, 51) @ SIMNOW
```

如果业务需要一个 `13/51` 组合信号，再定义一个 **COMPOSITE**：

```text
EMA_PAIR(au2612, 13/51) @ SIMNOW
  members:
    scope-simnow-ema-au2612-13
    scope-simnow-ema-au2612-51
  aggregation:
    fast - slow
```

这样每个基础值仍有唯一 owner，组合值也有明确来源。

#### 7. 一句话总结

```text
EMA 算法写在代码里
au2612 写在指标定义里
SIMNOW 写在 scope 里
值由 SIMNOW 的 producer 在 au2612 tick 到达后计算
策略只引用 scope，不参与计算
```

### 3.12 指标定义命名规则

`EMA(au2612, 13, 1m)` 适合展示，但不适合做：

- 数据库主键
- URL path
- 文件/日志 key
- 唯一索引
- 跨系统交换 ID

#### 三个名称分开

```text
definition_id    不透明 ID，永不复用
name_key         安全字符的规范化 key，用于唯一约束
display_name     人类可读名称，可以含括号、逗号、中文
```

示例：

```text
definition_id = def_01J9Z6Y8K4QW3
name_key      = ema_shfe_au2612_1m_p13_last_7f3c2a91b4d2
display_name  = EMA(au2612, period=13, field=last, timeframe=1m)
short_name    = EMA(au2612, 13, 1m)
```

#### 名称不是身份

不要把 `display_name` 反向解析成参数。参数以结构化字段为准：

```json
{
  "operator": "EMA",
  "exchange": "SHFE",
  "instrumentId": "au2612",
  "timeframe": "1m",
  "params": {
    "period": 13,
    "field": "last"
  }
}
```

后端根据这些字段生成 `name_key` 和 `display_name`。  
API 不应要求客户端传一个完整名称再解析。

#### 定义 key 的规范化

参与 key 的字段：

```text
operator_code
operator_version
exchange
instrument_id
timeframe
effective_params
```

`operator_version` 必须参与 key：EMA 的初始化方式、复权方式或边界处理一旦变化， 同一个名称下的历史值就不再可比。

不参与 key 的字段：

```text
display_name
color
thresholds
counterparty_id
strategy_id
producer_id
created_at
```

因为柜台和策略属于 scope，不属于定义。

规范化步骤：

1. `exchange` 用交易所主数据规范为大写，例如 `SHFE`
2. `instrument_id` 用合约主数据规范，不做字符串猜测
3. `timeframe` 用枚举，例如 `1m`，不允许 `60s`/`1min` 混用
4. `params` 合并算子默认值，得到 effective params
5. 数字用 `BigDecimal.stripTrailingZeros()`，`13` 和 `13.0` 归一
6. 枚举值转小写并校验
7. 按算子 schema 定义的参数顺序排序，不依赖 JSON map 顺序
8. 生成 canonical JSON，再计算 SHA-256

```text
canonical =
EMA|v1|SHFE|au2612|1m|field=last|period=13

hash = sha256(canonical).substring(0, 12)
```

#### 安全 name_key 生成

```text
name_key =
  slug(operator)
  + "_" + slug(exchange)
  + "_" + slug(instrument)
  + "_" + slug(timeframe)
  + "_" + slug(重要参数可选)
  + "_" + hash12
```

其中 `slug` 只保留：

```text
a-z 0-9 -
```

其他字符统一替换为 `-`，连续 `-` 合并，首尾 `-` 去掉。  
因此 `name_key` 天然适合 URL、日志、文件、索引。

示例：

```text
EMA + SHFE + au2612 + 1m + period=13 + field=last
-> ema_shfe_au2612_1m_p13_last_7f3c2a91b4d2
```

hash 后缀保证：

- 参数值含任意字符也不会破坏 key
- 参数很长也不会超过字段长度
- 不同参数不会因为 slug 截断而碰撞
- 参数顺序不同但语义相同，得到同一个 key

#### display_name 生成模板

基础指标：

```text
<OPERATOR>(<instrument>, <param>=<value>, ..., timeframe=<timeframe>)
```

示例：

```text
EMA(au2612, period=13, field=last, timeframe=1m)
```

短名称可以按算子 schema 使用位置参数：

```text
EMA(au2612, 13, 1m)
```

但短名称只用于展示，不参与唯一性判断。

多腿指标：

```text
SPREAD(leg1=au2612, leg2=ag2612, timeframe=1m)
```

期权指标：

```text
OPT_ATM_IV(underlying=au2612, timeframe=1m)
OPT_25D_RR(underlying=au2612, expiry=2612, timeframe=1m)
```

scope 显示名：

```text
<display_name> @ <counterparty>
```

例如：

```text
EMA(au2612, period=13, field=last, timeframe=1m) @ SIMNOW
```

`@ SIMNOW` 是派生展示，不单独存入定义名。

#### 唯一约束

```sql
-- 定义语义唯一
CREATE UNIQUE INDEX uq_indicator_definition_key
ON indicator_definition (definition_key);

-- 展示名规范化后唯一
CREATE UNIQUE INDEX uq_indicator_definition_name
ON indicator_definition (name_key);
```

规则：

- 相同 `definition_key`：复用已有定义，不重复创建
- 相同 `name_key` 但不同语义：返回 `409 Conflict`
- `display_name` 可以修改，但不能改变 `definition_id`/`definition_key`
- 修改参数必须创建新定义，不能原地改语义

#### API 设计

创建请求只接收结构化字段：

```json
{
  "operator": "EMA",
  "exchange": "SHFE",
  "instrumentId": "au2612",
  "timeframe": "1m",
  "params": {"period": 13, "field": "last"}
}
```

后端返回：

```json
{
  "id": "def_01J9Z6Y8K4QW3",
  "definitionKey": "ema_shfe_au2612_1m_p13_last_7f3c2a91b4d2",
  "displayName": "EMA(au2612, period=13, field=last, timeframe=1m)"
}
```

不要接受客户端直接提交：

```text
name = "EMA(au2612, 13, 1m)"
```

然后从字符串反解参数。  
名称是输出，不是输入。

#### 实现位置

新增：

```text
IndicatorOperatorSchema       参数类型/default/顺序
IndicatorNameGenerator        display_name + name_key
IndicatorDefinitionKeyFactory definition_key + hash
IndicatorNameNormalizer       NFKC/trim/casefold
```

`IndicatorController.create` 改为：

```text
校验结构化参数
-> 生成 definition_key
-> 查重
-> 生成 name_key/display_name
-> 插入
```

当前 `IndicatorController` 直接接收 `id`/`name`/`symbol`/`paramsJson`，需要改成后端生成标识，避免客户端传入特殊字符和伪造 ID。

### 3.13 私有指标的定义开放边界

结论：

```text
可以开放“定义能力”
不开放“跨策略可见性”
```

#### 三种“开放”要分开

| 需求 | 是否允许 | 说明 |
|---|---|---|
| 策略所有者自定义私有指标 | 允许 | 在策略作用域内创建、修改、预览 |
| 其他策略直接引用私有指标 | 不允许 | 私有 scope 只属于一个策略 |
| 私有指标直接变成柜台公共指标 | 不允许 | 必须走发布/审核，生成公共 scope |
| 私有指标上传任意 Java/Groovy 代码 | 不允许 | 使用安全 DSL/AST 或受控算子 |
| 私有指标引用本柜台公共指标 | 允许 | 必须同 counterparty |
| 私有指标引用其他策略私有指标 | 不允许 | 避免隐式耦合 |

#### 私有指标的定义方式

建议支持三类，按风险从低到高：

```text
1. 参数化算子
   EMA(period=13)
   RSI(period=14)

2. 算子组合
   EMA(13) - EMA(51)
   (close - SMA(20)) / ATR(14)

3. 受限表达式 DSL
   if(ema(close,13) > ema(close,51), 1, 0)
```

DSL 只允许：

```text
算术运算
比较运算
白名单函数：ema/sma/std/atr/rank/abs/min/max/if
有界窗口
有界循环/无循环
只读当前策略可见的行情和指标
```

禁止：

```text
网络/文件/数据库访问
反射/类加载
线程/定时器
随机数
当前系统时间参与计算
访问其他策略数据
无限循环/无限窗口
```

#### 数据流

```text
策略 Runner
  -> 加载 strategy_id 对应的私有定义
  -> 解析依赖
  -> 读取本柜台公共 scope 值
  -> 读取本策略私有状态
  -> 计算私有指标
  -> 发布 STRATEGY scope 值
```

策略 Runner 只发布自己的私有 scope，不能发布公共 scope。

#### 依赖规则

```text
私有指标 A
  -> 可以依赖：本柜台公共指标、同策略私有指标
  -> 不可以依赖：其他柜台公共指标、其他策略私有指标
```

必须做：

- 依赖环检测
- 缺失依赖时 `NO_DATA`，不能填 0
- 依赖的 as-of 时间不得晚于当前计算时间
- 依赖跨柜台直接拒绝保存

#### 命名和版本

私有定义仍然遵守统一命名规则：

```text
definition_key = operator|version|exchange|instrument|timeframe|params
name_key       = 安全字符 + hash
display_name   = 策略名 · 指标名
```

建议显示：

```text
PAIR-A · EMA(au2612, 13, 1m)
```

但 `display_name` 全局不重复。

私有定义必须版本化：

```text
strategy 配置固定 private_definition_version
编辑参数 -> 生成新版本，不原地修改
已部署策略继续使用旧版本
升级版本必须显式操作
```

#### 管理面板

策略详情增加“私有指标”区域：

```text
新建
编辑（生成新版本）
复制
预览
启用/禁用
查看依赖
查看历史
```

编辑器能力：

- 选择算子/参数
- 组合已有指标
- 表达式校验
- 依赖图/环检测
- 历史回放预览
- 保存前显示生成后的 display_name 和 name_key

权限：

```text
策略 owner/管理员：可定义
其他用户：只读或不可见
```

#### API

```text
POST /api/v1/strategies/{strategyId}/private-indicators
```

请求只接收结构化定义：

```json
{
  "operator": "EXPRESSION",
  "expression": "ema(close, 13) - ema(close, 51)",
  "timeframe": "1m",
  "inputs": ["close"]
}
```

返回：

```json
{
  "id": "def_private_...",
  "scopeId": "scope_strategy_...",
  "definitionKey": "...",
  "displayName": "PAIR-A · EMA(au2612, 13/51, 1m)",
  "version": 1
}
```

#### 发布为公共指标

私有指标不能直接改 `scope_type`。  
发布流程必须是：

```text
私有指标
  -> 申请发布
  -> 参数/依赖/性能/命名审核
  -> 创建公共定义
  -> 创建 COUNTERPARTY scope
  -> 由柜台 producer 接管计算
```

历史数据不能自动合并：

- 公式/参数相同：可以复用定义，但历史要标注生产者和 scope
- 公式/参数不同：新建定义，不继承旧历史

### 3.14 策略专有指标：PAIR_SPREAD 算私有吗

算。判断标准不是“输入是不是公共行情”，而是：

```text
输出是否只属于一个策略
是否依赖策略自己的 legs、比例、窗口、阈值或持仓
```

如果是，就是 `STRATEGY_PRIVATE`。

#### 示例

策略 `PAIR-A`：

```text
leg1 = au2612 @ SIMNOW / SHFE
leg2 = ag2612 @ SIMNOW / SHFE
ratio = 0.82
spread = leg1.last - ratio * leg2.last
zscore = (spread - mean_20) / std_20
```

指标定义：

```text
indicator_definition
  id            = def_pair_spread_au2612_ag2612_r082
  operator      = PAIR_SPREAD
  params_json   = {"leg1":"au2612","leg2":"ag2612","ratio":0.82}
  name          = "PAIR_SPREAD(au2612, ag2612, ratio=0.82)"
```

作用域：

```text
indicator_scope
  id              = scope_pair_a_pair_spread
  definition_id   = def_pair_spread_au2612_ag2612_r082
  scope_type      = STRATEGY
  strategy_id     = PAIR-A
  counterparty_id = SIMNOW
  producer_id     = runner-pair-a
```

显示：

```text
PAIR-A · PAIR_SPREAD(au2612, ag2612, ratio=0.82)
```

或：

```text
PAIR_SPREAD(au2612, ag2612, ratio=0.82) @ PAIR-A
```

#### 输入可以是公共的，输出仍是私有的

这是关键：

```text
EMA(au2612, 13) @ SIMNOW   公共输入
EMA(ag2612, 13) @ SIMNOW   公共输入
PAIR_SPREAD(...) @ PAIR-A  私有输出
```

私有指标可以读公共指标，但公共指标不能反过来依赖私有指标。  
Privacy 是输出和 scope 的属性，不是输入数据的属性。

#### 什么时候可以变成公共指标

只有同时满足才考虑：

```text
1. 不依赖策略持仓、订单、阈值、运行状态
2. legs、比例、窗口完全固定
3. 只使用一个 counterparty 的行情
4. 多个策略确实需要同一个值
5. 通过发布审核
```

如果 legs 或 ratio 是策略参数，通常应保持私有。

如果 pair 跨柜台：

```text
au2612 @ SIMNOW
ag2612 @ SIMSHENGLI
```

则不能塞进单个 `COUNTERPARTY` scope。只能：

- 作为显式多源私有指标，声明每个 leg 的 counterpary/exchange/instrument
- 或作为显式 COMPOSITE，列出成员 scope 和聚合规则

不能使用“全局行情”或隐式 fallback。

#### 私有 pair 指标的依赖

```text
PAIR-A 私有指标
  -> SIMNOW / SHFE / au2612
  -> SIMNOW / SHFE / ag2612
  -> 本柜台公共指标（可选）
```

禁止：

```text
PAIR-A 私有指标
  -> PAIR-B 的私有指标
  -> 未声明来源的全局行情
```

#### 数据流

```text
SIMNOW 的 au2612 tick ─┐
SIMNOW 的 ag2612 tick ─┤
                       ├─> PAIR-A Runner
                       │      -> 更新两条 leg 的状态
                       │      -> 计算 spread/zscore
                       │      -> 发布 STRATEGY scope
                       │
                       └─> 只对 PAIR-A 可见
```

如果一条 leg 没有行情：

```text
status = NO_DATA / STALE
不计算 spread
不用 0 或其他合约代替
```

#### 阈值算不算指标

建议区分：

```text
PAIR_SPREAD / PAIR_ZSCORE   -> 私有指标
entry/exit threshold        -> 策略参数
hedge ratio                 -> 策略参数或私有指标参数
```

阈值本身不是行情指标，不需要单独的 indicator scope。  
如果阈值需要在 UI 上展示，可以作为策略配置字段，不要伪装成公共指标。

#### 命名与版本

```text
name_key = pair_spread_simnow_au2612_ag2612_..._hash
display  = PAIR-A · PAIR_SPREAD(au2612, ag2612, ratio=0.82)
```

策略部署固定私有指标版本。  
修改 ratio 或窗口必须生成新版本，不能原地改已部署策略。

#### 管理面板

在策略详情的“私有指标”里显示：

```text
作用域：PAIR-A
类型：策略专有
输入：
  SIMNOW / SHFE / au2612
  SIMNOW / SHFE / ag2612
生产者：runner-pair-a
状态：OK / STALE / NO_DATA
版本：v3
```

其他策略的指标选择器里不能出现它。

#### 测试

- PAIR-A 可以读取自己的 pair 指标
- PAIR-B 读取 PAIR-A 的 pair scope 返回 403/404
- PAIR-A 停止后指标状态为 STOPPED/STALE
- 缺少一条 leg 时返回 NO_DATA，不计算
- 跨柜台 leg 必须显式声明来源
- 修改 ratio 生成新版本
- 同名私有指标创建返回 409

### 3.15 策略专有指标如何被其他 pair 策略选择

需求：

```text
PAIR-A 创建了一个 pair 指标
其他 pair 策略也能选择它
```

可以，但必须明确共享层级。  
不能让 PAIR-B 直接读取 PAIR-A 的 `STRATEGY_PRIVATE` scope。

#### 三种可见性

| 可见性 | 谁可读 | 典型场景 | 生产者 |
|---|---|---|---|
| `PRIVATE` | 仅创建策略 | 参数/阈值/持仓相关 | 策略 Runner |
| `STRATEGY_GROUP` | 指定策略组 | 所有 pair 策略共享，但不对普通策略开放 | 组级 producer |
| `COUNTERPARTY` | 同柜台所有策略 | 纯市场统计，固定 legs/params | 柜台 producer |

选择规则：

```text
只有一个策略使用                 -> PRIVATE
只有 pair 类策略使用             -> STRATEGY_GROUP
同柜台所有策略都可以使用         -> COUNTERPARTY
```

#### 方案 A：GROUP 共享（最符合“pair 专有但可复用”）

增加组作用域：

```text
indicator_scope
  id              = scope_pair_group_spread_au_ag_r082
  definition_id   = def_pair_spread_au2612_ag2612_r082
  scope_type      = STRATEGY_GROUP
  group_id        = PAIR_STRATEGIES
  counterparty_id = SIMNOW
  producer_id     = producer-pair-group
```

所有属于 `PAIR_STRATEGIES` 的策略可以选择：

```text
PAIR-A
PAIR-B
PAIR-C
```

非组策略不可见。

显示：

```text
PAIR_SPREAD(...) @ SIMNOW / PAIR_STRATEGIES
```

#### 方案 B：升级为柜台公共指标

如果这个 pair 指标其实是纯市场统计：

```text
不依赖策略持仓
不依赖订单
不依赖策略阈值
legs/ratio 固定
只使用同一柜台行情
```

则可以发布为：

```text
scope_type      = COUNTERPARTY
counterparty_id = SIMNOW
```

显示：

```text
PAIR_SPREAD(...) @ SIMNOW
```

同柜台所有策略都能选。  
创建者只保留审计字段，不保留独占权。

#### 方案 C：选择定义，但各自创建私有 scope

如果其他策略要使用同一个公式，但需要独立参数/独立历史：

```text
定义：PAIR_SPREAD(au2612, ag2612, ratio=...)
PAIR-A -> 私有 scope，ratio=0.82
PAIR-B -> 私有 scope，ratio=0.75
```

这不是共享同一个值，而是共享模板。  
参数不同必须创建不同定义/scope，不能共用同一个指标值。

#### 不要让消费者依赖创建者的生命周期

不推荐：

```text
PAIR-A 的 Runner 计算
PAIR-B 读取 PAIR-A 的私有 scope
PAIR-A 停止 -> PAIR-B 指标断流
```

推荐：

```text
GROUP scope -> 组级 producer 计算
或
COUNTERPARTY scope -> 柜台 producer 计算
```

这样消费策略的生命周期不会影响共享指标。

#### 选择指标时的校验

PAIR-B 选择时检查：

```text
1. scope 的 visibility 是否允许 PAIR-B 所在 group
2. counterparty 是否与策略绑定一致
3. definition version 是否兼容
4. 输入 legs 是否在 PAIR-B 可交易范围
5. 是否已存在同名/同语义指标
```

通过后只写一条引用：

```text
strategy_indicator_binding
  strategy_id = PAIR-B
  scope_id    = scope_pair_group_spread_au_ag_r082
```

不复制指标值，不复制定义。

#### 命名

```text
公共/组共享定义：
  PAIR_SPREAD(au2612, ag2612, ratio=0.82)

GROUP scope 显示：
  PAIR_SPREAD(au2612, ag2612, ratio=0.82) @ SIMNOW / PAIR_STRATEGIES

PRIVATE scope 显示：
  PAIR_SPREAD(...) @ PAIR-A
```

名称仍然全局唯一。  
`scope` 的显示后缀不同，但不产生新的定义名。

#### 版本与变更

- GROUP scope 固定 definition version
- 共享指标升级版本时，不能静默影响 PAIR-B
- 新版本创建新 scope，由消费策略显式切换
- PAIR-A 无权修改 PAIR-B 的绑定

#### 管理面板

创建 pair 指标时增加“可见性”：

```text
仅本策略
Pair 策略组
同柜台所有策略
```

选择“Pair 策略组”后：

```text
选择 group: PAIR_STRATEGIES
显示成员策略
指定 producer: producer-pair-group
```

策略选择器只显示：

```text
本策略私有
+ 所在 group 的共享指标
+ 本柜台公共指标
```

#### 结论

```text
“pair 策略独有”不等于“只能一个策略使用”
```

正确模型：

```text
PAIR 专有 + 单策略      -> PRIVATE
PAIR 专有 + 多策略      -> STRATEGY_GROUP
纯市场统计 + 全柜台     -> COUNTERPARTY
```

不要让共享需求破坏私有隔离；用显式的 `STRATEGY_GROUP` scope 实现“pair 策略之间共享，非 pair 策略不可见”。

### 3.16 简化模型评估（V1 推荐）

结论：**赞成作为 V1**。

```text
indicator = 运算函数 + 输入场景 + 柜台
同一柜台的所有指标共享
策略只按 key 读值
```

这比 `PRIVATE / STRATEGY_GROUP / COUNTERPARTY` 三层 scope 简单很多，适合当前单团队、单租户、指标以行情派生为主的场景。

#### 模型

```text
IndicatorOperator   代码里的运算函数：EMA / PAIR_SPREAD / ...
Indicator           一行配置：operator + inputs + counterparty + params + timeframe
IndicatorValue      内存 KV：key -> value/asOf/status
IndicatorHistory    历史/重启恢复/IV Rank
```

`Indicator` 同时承担“定义 + 使用场景”，不再拆 definition/scope：

```text
indicator
  id
  indicator_key
  counterparty_id
  inputs_json          # 一个或多个 leg
  operator_code
  operator_version
  params_json
  timeframe
  display_name
  producer_id
  enabled
```

示例：

```text
indicator_key =
  v1|SIMNOW|SHFE|au2612|EMA|1m|period=13|field=last

display_name =
  EMA(au2612, 13, 1m) @ SIMNOW
```

pair：

```text
indicator_key =
  v1|SIMNOW|SHFE|au2612,ag2612|PAIR_SPREAD|1m|ratio=0.82

display_name =
  PAIR_SPREAD(au2612, ag2612, ratio=0.82) @ SIMNOW
```

没有 `scope_type`，没有 `strategy_id`，没有私有指标。

#### 数据流

```text
SIMNOW 行情
  -> CounterpartyIndicatorEngine
       -> 按 (counterparty, exchange, instrument) 路由
       -> 更新对应 indicator 的状态
       -> 计算
       -> 写入内存 KV
            key -> {value, asOf, status, version, producerId}
  -> 策略 Runner 按 key 读取
```

策略不计算共享指标，只读取。

#### 必须补的四个约束

**1. 指标必须是纯行情函数**

```text
允许依赖：
  tick / bar
  本柜台其他指标
  固定参数

禁止依赖：
  策略持仓
  策略订单
  策略私有阈值
  其他策略状态
```

否则“所有策略共享”会变成错误共享。

**2. 不要每个 tick 全量重算所有指标**

“所有指标并行计算”应理解为：

```text
所有被启用、被引用的指标都有状态
但不是每个 tick 重新遍历全部指标
```

应使用：

```text
input key -> indicator state 的路由索引
增量计算（EMA 只更新当前值，不重算整段历史）
按 instrument/counterparty 分区并行
期权链按 batch 更新
```

否则指标一多，CPU 会随 tick 数量爆炸。

**3. 内存 KV 是读缓存，不是唯一数据源**

值对象至少包含：

```text
value
asOf
status: OK / WARMUP / STALE / NO_DATA / STOPPED
version
producerId
seq
```

必须有：

- 历史/环形缓冲
- 定期快照或 DB 持久化
- producer 重启后的 warmup
- 消费端 stale 检查

不能只放一个 `double`。

**4. V1 的 pair 指标限制在同一柜台**

```text
允许：SIMNOW au2612 + SIMNOW ag2612
暂不支持：SIMNOW au2612 + SIMSHENGLI ag2612
```

如果以后要跨柜台，必须把 `inputs` 扩展为每个 leg 各自带 counterparty，并引入明确的跨柜台 producer，不能退回全局行情。

#### “pair 策略独有”怎么处理

在简化模型里，它不再是私有指标，而是：

```text
SIMNOW 柜台上的共享指标
```

```text
PAIR-A 使用
PAIR-B 也可以使用
其他策略可见但可以不使用
```

这正好满足“其他 pair 策略仍能选择”。

如果 ratio 不同：

```text
PAIR_SPREAD(au2612, ag2612, ratio=0.82) @ SIMNOW
PAIR_SPREAD(au2612, ag2612, ratio=0.75) @ SIMNOW
```

两个独立 indicator，各自有 key。

#### 管理面板

简化后指标中心只有一层：

```text
柜台：SIMNOW
指标列表
```

列：

```text
指标名称
输入合约
算子/周期
value / asOf / status
producer
被哪些策略引用
```

创建：

```text
选择柜台
选择输入合约
选择算子/参数
后端生成 key 和 display_name
同 key 已存在 -> 返回已有指标
```

策略向导：

```text
只显示当前策略绑定柜台的指标
```

不再有：

```text
私有指标
策略组指标
发布为公共
```

#### 命名

简化后命名问题也小了：

```text
display_name = 算子(输入, 参数, timeframe) @ 柜台
indicator_key = canonical hash
```

同一个 key 只存在一条指标，不存在重复名称。  
名称由后端生成，客户端不传名称。

#### 删除/禁用

```text
无策略引用 -> 可删除
有策略引用 -> 只能 disable，不能删除
```

禁用后策略读取到 `STOPPED`，不能静默使用旧值。

#### 和旧 scope 方案的关系

```text
3.13-3.15 的 PRIVATE / GROUP 是未来的访问控制扩展
V1 不实现
```

如果未来出现多租户、策略机密、只允许部分策略可见的需求，再加 `visibility`，不要现在把模型做复杂。

#### V1 验收

- 同一柜台同 key 只创建一个指标
- 不同柜台同参数生成不同 key
- 策略只能读取自己柜台的指标
- 停止一个策略不影响共享指标
- producer 停止后指标变 STALE，不返回旧值冒充 OK
- pair 指标可被同柜台其他策略引用
- ratio 不同生成不同 key
- 无行情返回 NO_DATA，不返回 0

## 4. 测试矩阵

### 4.1 当前测试缺口

已确认：

- `IndicatorEnginePairScopeTest` 覆盖 PAIR 指标柜台隔离
- `IndicatorEngineDeltaTest` 覆盖部分 DELTA
- **没有 `IndicatorPublisherTest`**
- **没有 Agent 定义加载 owner 测试**
- **没有 IndicatorStreamConsumer 拒收错误生产者测试**
- `docs/testing/04-e2e-test-plan.md:44` 已明确：`IndicatorPublisher` 无测试

### 4.2 单元测试

#### `IndicatorDefMapperTest`

- 策略 A 查询只返回 A 的私有指标
- 不返回策略 B 的私有指标
- 不返回全局指标（如果全局指标由其他生产者负责）
- `enabled=false` 不返回
- OPT 类型包含在查询结果中

#### `IndicatorPublisherTest`

- 策略 A 只计算 A 的 EMA/SPREAD
- 策略 B 的私有定义不会进入 A 的 `definitions`
- `OPT_ATM_IV`：有 call/put 报价时输出 ATM IV
- `OPT_25D_RR`：有 25Δ call/put 时输出 RR，否则 `stale=true`
- `OPT_IV_RANK`：没有历史时为 `NO_DATA`，不能输出 0
- 无期权报价：不发布伪值
- 定义删除/禁用：停止发布

#### `IndicatorStreamConsumerTest`

- owner 匹配：写入
- owner 不匹配：丢弃并计数
- 全局指标 producer 不匹配：丢弃
- stale=true：写入 STALE，不覆盖旧值？需明确策略：可以写入 STALE 时间戳
- 未知 indicator_id：丢弃并告警

#### `IndicatorEngineTest`

- 所有类型有明确分支
- 未知/未实现类型不能静默显示旧值
- `VEGA`、全局 `DELTA` 有明确行为

### 4.3 集成/E2E

| ID | 场景 | 期望 |
|---|---|---|
| IND-001 | 策略 A 启动 | 只发布 A 的定义 |
| IND-002 | 策略 B 的私有指标存在 | A 不发布 B 的指标 |
| IND-003 | SimNow 期权 920 有 quote | `OPT_ATM_IV` 在 2s 内更新 |
| IND-004 | 期权无 quote | `OPT_ATM_IV` 为 `STALE/NO_DATA`，不是 0 |
| IND-005 | 25Δ call/put 都存在 | `OPT_25D_RR` 有值 |
| IND-006 | 只有 call 或只有 put | `OPT_25D_RR` 为 `STALE` |
| IND-007 | `OPT_IV_RANK` 有历史样本 | 输出 0–100 分位 |
| IND-008 | `OPT_IV_RANK` 无历史 | `NO_DATA`，不显示旧值 |
| IND-009 | 错误 Agent 发布 B 的指标 | 控制面拒收并告警 |
| IND-010 | 指标被禁用 | 5 秒内停止更新，UI 不显示旧值 |
| IND-011 | 策略删除/复制 | 指标 owner 随策略 ID 正确重建 |

### 4.4 验收标准

```text
1. Agent A 的日志不出现 B 的 indicator_id
2. indicator_values 中每个私有指标只由 owner 更新
3. OPT_ATM_IV / OPT_25D_RR 有报价时 2s 内更新
4. 无报价时 UI 显示 N/A/STALE，不显示历史 0
5. OPT_IV_RANK 未实现时不允许 enabled=true
6. 全局 DELTA/VEGA 有明确生产者或禁用
7. 控制面对 owner 不匹配的写入有计数和告警
```

## 5. 实施顺序

### P0-1 所有权隔离

- 修改 `IndicatorDefMapper` 查询，按 `strategyId` 过滤
- `IndicatorPublisher` 使用当前策略
- `IndicatorStreamConsumer` 增加 owner 校验
- 添加单元测试

### P0-2 OPT_ATM_IV / OPT_25D_RR

- 查询加入 OPT 类型
- 无报价时发布 stale
- 添加 SimNow/SimVenue E2E

### P1 `OPT_IV_RANK`

- 增加历史 IV 来源
- 实现日/时段历史分位
- 无历史时 `NO_DATA`
- 添加历史样本测试

### P1 清理孤儿指标

- 全局 `DELTA`、`VEGA`：删除、禁用或指定生产者
- 旧 `delta_pf` / `vega_pf` 定义必须处理

## 6. 不做的事

- 不让管理面重新用期货 tick 伪造期权 IV/RR
- 不让多个 Runner 同时发布全局指标
- 不在没有期权报价时发布 0
- 不把 `indicator_values` 的旧值当作当前值
