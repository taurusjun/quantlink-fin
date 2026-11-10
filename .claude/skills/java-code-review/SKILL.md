---
name: java-code-review
description: Java 代码审查规则：检查 N+1 查询、禁止全限定类名、要求请求唯一键与下单全生命周期日志关联、禁止生产 Mock/Fake 静默回退、禁止裸 JDBC（统一 MyBatis）、禁止手拼 JSON 字符串（统一对象序列化）。
---

# Java 代码审查

用于审查 Java / Spring / MyBatis 代码，重点抓六类问题：

1. N+1 查询
2. 代码里直接写全限定类名
3. 请求没有唯一键，日志无法按“请求 → 下单 → 提交 → 成交”串联
4. 生产代码存在 Mock / Fake 数据或 API 失败后的静默回退
5. 裸 JDBC（DriverManager / Connection / PreparedStatement），绕过 MyBatis
6. 手拼 JSON 字符串（`"{\"type\":..."`）而不是对象序列化

## 审查流程

1. 先看 diff，不先看全文件。
2. 按下面规则逐条扫描。
3. 每条问题给出：
   - 严重级别：`P0 / P1 / P2`
   - 文件:行号
   - 问题
   - 修复建议
4. 最后给结论：
   - `BLOCK`：有 P0
   - `REQUEST_CHANGES`：有 P1
   - `COMMENT`：只有 P2
   - `APPROVE`：无问题

---

## 规则 1：N+1 查询

### 必须检查

- `for` / `stream().map()` 循环里调用：
  - MyBatis Mapper
  - JdbcTemplate / Repository
  - HTTP / RPC
  - Redis
- 列表接口里逐条查详情、逐条查账户、逐条查持仓、逐条查指标。
- MyBatis `<foreach>` 外层仍有单条查询。
- 事务方法里循环写库，且每次写都单独查一次。

### 典型问题

```java
for (Order order : orders) {
    Account account = accountMapper.findById(order.getAccountId()); // N+1
}
```

### 修复

优先一次查完：

```java
List<String> accountIds = orders.stream()
    .map(Order::getAccountId)
    .distinct()
    .toList();
Map<String, Account> accountMap = accountMapper.findByIds(accountIds).stream()
    .collect(Collectors.toMap(Account::getId, Function.identity()));
```

或 SQL 直接 join：

```sql
SELECT o.*, a.name
FROM orders o
LEFT JOIN accounts a ON a.id = o.account_id
WHERE ...
```

如果确实无法避免，必须有：
- 批量上限
- 缓存
- 或明确的 N 很小（例如固定 2 条腿）的注释说明

### 严重级别

- 列表页、定时任务、行情驱动路径出现 N+1：`P0`
- 单条详情、明确 N ≤ 3：`P2`

---

## 规则 2：禁止全限定类名

### 规则

代码正文里不要写：

```java
java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
org.springframework.http.HttpStatus.BAD_REQUEST
com.quantlink.fin.control.mapper.OrderMapper
```

必须：

```java
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import com.quantlink.fin.control.mapper.OrderMapper;
```

然后使用简单类名：

```java
Map<String, Object> result = new LinkedHashMap<>();
```

### 例外

这些位置可以出现全限定名：

- `package` / `import`
- MyBatis XML 的 `namespace`
- `Class.forName("...")`
- 注解里的字符串配置
- 生成的代码
- Javadoc 链接

### 检查命令

```bash
rg -n "java\.(util|time|net|io)\.[A-Z]|org\.springframework\.[a-z].*\.[A-Z]|com\.quantlink\..*\.[A-Z]" \
  --glob '*.java'
```

### 严重级别

- 业务代码：`P1`
- 测试代码、单次脚本：`P2`

---

## 规则 3：请求唯一键与全生命周期关联

### 目标

每一条业务请求都要能回答：

```text
谁发起的？
什么时候发起的？
落到哪个策略 / 账户 / ORS / 合约？
生成了哪个订单？
订单什么时候提交？
什么时候成交 / 撤单 / 拒绝？
对应哪条 CTP 回报？
```

### 最低要求

每个入口请求生成或接收：

```text
requestId  业务请求唯一键，推荐 ULID/UUID
traceId    跨服务链路键；没有链路系统时可直接等于 requestId
clientOrderId  订单生命周期唯一键
```

### HTTP 入口

支持：

```text
X-Request-ID: <客户端提供>
```

没有就生成：

```java
String requestId = Optional.ofNullable(request.getHeader("X-Request-ID"))
    .filter(s -> !s.isBlank())
    .orElseGet(() -> UUID.randomUUID().toString());
MDC.put("requestId", requestId);
```

响应返回：

```json
{
  "requestId": "...",
  "clientOrderId": 900001234
}
```

### 日志

所有关键日志必须带：

```text
requestId
traceId
strategyId
accountId
orsId
instrumentId
clientOrderId
```

推荐格式：

```text
requestId=... traceId=... strategyId=... accountId=... orsId=... instrumentId=... clientOrderId=... event=ORDER_SUBMITTED
```

禁止只打印：

```java
log.info("order submitted");
```

### 数据库

订单相关表至少增加：

```sql
request_id TEXT
```

建议：

```text
orders.request_id
trades.request_id
strategy_alerts.request_id
audit_log.request_id
```

订单生命周期查询：

```sql
SELECT *
FROM orders o
LEFT JOIN trades t ON t.client_order_id = o.client_order_id
WHERE o.request_id = ?
   OR o.client_order_id = ?
ORDER BY o.created_at, t.created_at;
```

### 跨进程链路

控制面 → Aeron → CTP Adapter → ORS → 交易所：

```text
HTTP requestId
  → 控制面 requestId + clientOrderId
  → Aeron 消息带 requestId / clientOrderId
  → CTP Adapter 日志带 requestId / clientOrderId
  → ORS order ref 带 clientOrderId
  → 成交/撤单回报按 clientOrderId 回写
```

如果短时间不能改 Aeron 协议，退而求其次：

- `clientOrderId` 必须贯穿全链路
- `requestId` 至少贯穿控制面 + 审计 + 日志
- CTP 回报通过 `clientOrderId` 反查 `requestId`

### 幂等

下单、撤单、配置修改必须支持幂等键：

```text
requestId + operation
```

重复请求返回第一次结果，不重复下单。

### 严重级别

- 下单/撤单/账户/风控请求没有唯一键：`P0`
- 普通查询接口没有 requestId：`P2`
- 有 requestId 但日志不打印：`P1`
- 订单表没有 requestId 或 clientOrderId 关联：`P1`

---

## 规则 4：交易热路径禁止阻塞

交易热路径（tick → 策略 → 风控 → 下单）禁止：

```text
HTTP / RPC
JDBC / MyBatis
同步写数据库
同步文件 IO
大对象 JSON 序列化
控制面同步调用
```

必须：

```text
Aeron IPC
内存队列 / RingBuffer
本地配置缓存
本地风控缓存
异步 telemetry / 审计
```

任何把控制面 HTTP、数据库查询或同步写库放进 tick/order 循环的 PR，直接按 P0 拒绝。

参考：

```text
docs/architecture/01-架构硬约束.md
```

## 规则 5：禁止生产 Mock / Fake / 静默回退

### 规则

生产源码中禁止出现用于“让页面/接口看起来正常”的 Mock、Fake、Dummy 或静默回退数据，包括：

```java
catch (Exception ex) {
    return List.of();          // 静默空数据
}

catch (Exception ex) {
    return mockPositions();    // 假持仓
}

if (result == null) {
    result = fakeAccount();    // 假账户/假资金
}
```

也禁止：

```text
生产代码返回 mockOrders / mockTrades / mockIndicators
接口失败后自动返回上一次假数据并当作实时数据
生产 profile 下用样例数据替代 DB / HTTP / CTP 查询
把“服务不可用”伪装成 0 / 空列表 / OK
```

### 唯一允许的位置

```text
src/test/**
测试专用 profile（显式 @Profile("test")）
显式的 Simulator / Replay / Fixture，且只能在测试环境启用
```

Simulator、Replay、NoopTelemetrySink 等测试基础设施必须：

```text
显式配置启用
启动日志明确标记
UI/接口明确展示 SIM / TEST / REPLAY
不得覆盖真实行情或真实账户数据
```

### 正确做法

- 查询失败：返回明确错误码/异常，由 API 层渲染 fail-closed 状态。
- 缓存失败：返回 `STALE` + `asOf`，不得与实时数据同色。
- 空数据：返回空列表 + 明确 `empty` 语义，不伪造业务行。
- 测试数据：只在测试代码或显式 test profile 中存在。
- 生产启动时若依赖不可用：fail-fast 或禁止交易，不得 fallback。

### 检查命令

```bash
rg -n -i "mock|fake|dummy|sample|fallback|stub" \
  --glob 'backend/**/src/main/**/*.java' \
  --glob '!**/build/**'
```

重点看：

```text
backend/*/src/main/java
web/src（前端同等规则）
```

### 严重级别

- 生产交易/风控/账户/持仓/订单/审计使用 Mock/Fake：`P0`
- UI 用 Mock 代替实时数据并允许交易：`P0`
- 非关键展示静默回退且无标识：`P1`
- 仅测试代码使用 Mock：允许，不算问题


---

## 规则 6：禁止裸 JDBC，统一走 MyBatis

### 规则

业务代码禁止直接使用 JDBC API：

```java
DriverManager.getConnection(...)
connection.prepareStatement("SELECT ...")
statement.executeQuery()
jdbcTemplate.queryForList("SELECT ...")
```

必须通过 MyBatis：

```java
@Mapper
public interface OrderMapper {
    @Select("SELECT * FROM orders WHERE client_order_id = #{id}")
    Map<String, Object> find(@Param("id") long id);
}
```

或 XML Mapper（`resources/mapper/*.xml`），由 Spring 注入。

### 理由

```text
SQL 散落在 Java 字符串里，无法统一审查/复用/参数校验
连接与事务生命周期容易泄漏（忘记 close、自动提交）
结果集到领域对象的映射重复实现
N+1、批量、分页无法统一治理
```

### 运行时模块（无 Spring）

`runtime-runner`、`runtime-agent` 等非 Spring 进程允许用 MyBatis 手工构建：

```java
SqlSessionFactory factory = new SqlSessionFactoryBuilder()
    .build(configuration);   // configuration 里注册 Mapper
try (SqlSession session = factory.openSession()) {
    DeploymentMapper mapper = session.getMapper(DeploymentMapper.class);
    return mapper.load(deploymentId);
}
```

只允许在**启动期**加载配置时使用；tick / 订单循环里禁止任何数据库访问（见规则 4）。

### 例外

```text
数据库迁移脚本、psql 命令、运维工具
连接池/数据源装配代码本身
MyBatis 无法表达且经过架构评审的一次性脚本
```

### 检查命令

```bash
rg -n "DriverManager|prepareStatement|createStatement|jdbcTemplate" \
  backend --glob '!**/build/**' --glob '!**/src/test/**'
```

### 严重级别

- 控制面 / 管理面业务代码裸 JDBC：`P0`
- 运行时进程启动期配置加载裸 JDBC：`P1`（必须收敛到 MyBatis）
- 测试 / 迁移脚本：允许

---

## 规则 7：禁止手拼 JSON 字符串

### 规则

禁止用字符串拼接构造 JSON：

```java
broadcaster.broadcast("{\"type\":\"strategy_pnl\",\"strategyId\":\"" + id + "\"}");
```

必须用对象序列化：

```java
private static final ObjectMapper JSON = new ObjectMapper();

broadcaster.broadcast(JSON.writeValueAsString(Map.of(
    "type", "strategy_pnl",
    "strategyId", id,
    "pnl", pnl,
    "asOf", asOf)));
```

推荐统一事件信封（record + Jackson）：

```java
public record WsEvent(String type, String source, String asOf, long sequence, Object payload) {}

broadcaster.broadcast(JSON.writeValueAsString(
    new WsEvent("strategy_pnl", agentId, asOf, sequence, payload)));
```

### 理由

```text
手拼字符串无法转义引号/换行，用户输入可直接破坏 JSON 或注入字段
字段名靠字符串字面量维护，前后端契约漂移无法编译期发现
无法统一 asOf/source/sequence/stale 信封
日志与抓包里出现非法 JSON，排查工具解析失败
```

### 例外

```text
纯静态常量字符串（不含任何变量）
测试断言里的期望 JSON
```

### 检查命令

```bash
rg -n 'broadcast\("\{|broadcast\(\"\\\{' backend --glob '!**/build/**'
rg -n '"\\{\\\"type\\\"' backend --glob '!**/build/**'
```

### 严重级别

- 拼接了用户输入 / 合约 / 策略名等外部值：`P0`
- 纯内部字段拼接、但已是用户可见事件：`P1`
- 静态常量：允许

## 附加检查

### MyBatis / SQL

- 动态 SQL 必须用 `<if>/<where>/<choose>`，不要字符串拼接。
- 返回 `Map` 时注意 `null` 字段会消失，接口字段可能缺 key。
- `INSERT ... RETURNING` 用 `<select>`。
- 批量操作用 `<foreach>`，不要在 Java 循环里单条写。

### 事务

- 多表写操作必须 `@Transactional`。
- 事务里不要做 HTTP / 文件 / 长时间计算。
- 捕获异常后不要吞掉事务标记。

### 并发与幂等

- 订单号生成、去重、状态流转必须有唯一约束或行锁。
- `MAX(client_order_id)+1` 在多实例下不安全，需数据库序列或原子分配。

### 安全

- 日志不得打印密码、AuthCode、完整密钥。
- 密钥使用本地加密文件或 KMS，不写死代码。
- 外部输入必须校验长度、枚举、数值范围。

---

## 输出模板

```text
结论：REQUEST_CHANGES

P0
- path/File.java:123 N+1：循环内调用 mapper，列表 500 条会放大 500 次查询
  修复：批量 findByIds + Map
- path/Service.java:88 生产代码 API 失败后返回 mock 持仓，且 UI 仍可下单
  修复：删除 mock fallback，返回明确错误并 fail-closed

P1
- path/File.java:45 使用 java.util.Map 全限定名
  修复：import java.util.Map
- path/OrderService.java:88 下单日志没有 requestId/clientOrderId
  修复：入口生成 requestId，MDC + 订单表 + 审计表落库

P2
- path/File.java:200 单条详情逐条查询，N 固定为 2，可接受
```
