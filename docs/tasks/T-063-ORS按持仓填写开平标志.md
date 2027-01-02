# T-063 ORS 按持仓填写开平标志

- 状态：TODO（ORS 开发时做）
- 日期：2026-12-19
- 来源：用户 2026-12-19 决定，“实际报单的开平标记在 ORS 中填写，策略报单只负责买卖方向、价格、手数”
- 参照：原版 C++ `quantlink-trade-system/ors/China/src/ORSServer.cpp` 的 `SetCombOffsetFlag`

## 1. 现状

本仓库的 ORS（`ctp-adapter/src/ctp_trader_session.h` 的 `placeOrder`）把策略给的开平标志原样映射成 CTP 的
`CombOffsetFlag`：

```text
OPEN -> Open    CLOSE -> Close    CLOSE_TODAY -> CloseToday    CLOSE_YESTERDAY -> CloseYesterday
```

上期所/能源中心平今仓必须报 `CloseToday`，报 `Close` 等于平昨；所以现在只有策略自己记今仓/昨仓才能报对，
这不是策略该管的事。

## 2. 目标分工

| 层 | 负责 |
|---|---|
| 策略 | 买卖方向、价格、手数；按**策略自己的仓位**判断开/平：与现有仓位反向为平仓，同向或空仓为开仓（`OPEN` / `CLOSE`） |
| ORS | 按**账户在该合约上的今仓/昨仓**把 `CLOSE` 落成具体标志，并在报单时预扣、成交/撤单时回补 |

策略不再出现 `CLOSE_TODAY` / `CLOSE_YESTERDAY`，也不记今昨仓。`vol_reversion` 已按此实现
（`VolRevEngine.offset`）。

## 3. ORS 要做的

照原版 `SetCombOffsetFlag`（单笔，不拆单）：

```text
BUY  qty <= 今空  -> 上期所/能源中心 CloseToday，其余交易所 Close；今空 -= qty
     qty <= 昨空  -> Close（平昨）；昨空 -= qty
     否则          -> Open
SELL 对称，看今多/昨多
```

- 持仓表启动时从 CTP 查询初始化（原版 `mapContractPos`，本仓库已有 `todayLong/todayShort/yesterdayLong/yesterdayShort` 快照）。
- 报单时预扣，撤单/拒单回补，成交后与 CTP 持仓回报对齐；日切时今仓并入昨仓。
- 不拆单：一笔平仓量超过今仓且超过昨仓时按原版落成开仓。策略侧保证平仓量不超过自己的仓位。
- 策略传 `OPEN` 时，原版仍按持仓判断（可能落成平仓）。是否沿用这一点在实现时确认：
  多个策略共用一个账户时，账户反向持仓可能属于别的策略。

## 4. 同步修改

- SimVenue（`backend/sim-venue`）按同一规则处理，保证模拟与实盘一致。
- `AeronOrderGateway` 去掉对 `CLOSE_TODAY` / `CLOSE_YESTERDAY` 的透传依赖；SBE `Offset` 枚举保留给 ORS 内部与回报使用。
- 控制面手工下单（`StrategyOrderService` 里拆平今/平昨的逻辑）改为只给 `CLOSE`，由 ORS 落标志。
- 按 P0“不写兼容代码”：同一提交里改生产者、消费者和测试，删掉旧路径。

## 5. 验收

- SimVenue：今仓 1 手 + 昨仓 1 手，各平一手，分别落成 CloseToday / Close。
- 上期所合约策略只报 `CLOSE`，在 SimGuosheng 日盘平今成功。
- 撤单后预扣回补，再次报单标志正确。
