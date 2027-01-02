# vol_reversion：pc117 模拟交易（实盘行情 + SimVenue 交叉成交）

pc117 没有 CTP 下单权限。本文让 vol_reversion 策略在 pc117 上用**实盘行情**运行，下单发给
**SimVenue** 模拟撮合，不发任何真实单。

| 项 | 内容 |
|---|---|
| 链 | 面板上 ag / au / al 的最近月（写本文时为 `ag2702`、`au2702`、`al2702`） |
| 账户 | SimVenue：`SIMVENUE` / `SIMVENUE-001` / `agent-simvenue-01` / `ors-simvenue-001`（AGENTS.md） |
| 撮合规则 | 订单价碰到对手价（买价 ≥ 卖一，卖价 ≤ 买一）即**按订单价全部成交**，不看盘口数量；与回放撮合同一规则 |
| 中枢 | 中枢服务照常计算；本机的模拟配置允许 WARMING 状态就开仓（`requireWarmCenter:false`），实盘配置不放宽 |
| 报价池 | 期货昨结算价 ±10%（`poolPct 0.10`） |
| 开盘延迟 | 每个连续交易段开始后 60 秒才开仓（`phaseStartDelaySec 60`） |
| 前提 | 中枢服务与面板已按 `option-panel-pc117-deployment.md` 部署 |

## 1. 进程与连接

```text
                        行情服务 ws://10.21.77.240:11201 + Redis 首屏
                 ┌──────────────┬──────────────┬──────────────┐
                 ▼              ▼              ▼              ▼
             中枢服务          面板          SimVenue      vol_reversion
                 │ 中枢帧 1101    ▲              ▲ 成交回报      │ 订单 3140
                 └──────────────┴──────────────┼──────────────┤
                         Aeron 媒体驱动（常驻，QF_AERON_DIR）   │
                                                │              │
控制面 :8080 ◄── 订单/成交 3140/3142/3143 ──────┘   风控快照、子策略控制、PnL
```

- 四个进程**各自登录行情服务**，互不转发。pc117 上因此同时有四路行情会话。
- 媒体驱动独立常驻（`deploy/shared/run-aeron-driver.sh`）。中枢服务不再内嵌驱动：
  `QF_CENTRE_EMBEDDED_DRIVER=false`，`QF_CENTRE_AERON_DIR` 与 `QF_AERON_DIR` 相同。
- 控制面在 Aeron 上记录订单和成交，所以**驱动必须先于控制面启动**；驱动重启后控制面也要重启。
- 控制面判断 SimVenue 是否可用，读的是 SimVenue 的快照和健康文件，路径用
  `QF_RECON_SIMVENUE_SNAPSHOT` / `QF_RECON_SIMVENUE_HEALTH` 指定。默认值是 Linux 路径，
  pc117 上不指定的话，开仓一律被拒（`venue is unavailable or stale`）。

## 2. 数据库（每次换月重做）

便携 PG 的连接方式同 `option-panel-pc117-deployment.md` §3。下文：

```bash
PSQL="$LOCALAPPDATA/Temp/qf-pg/bin/psql.exe"
DB="-h 127.0.0.1 -p 55432 -U postgres -d quantlink_fin_shadow"
LIB="backend/runtime-runner/build/install/runtime-runner/lib/*"
CHAINS="ag2702 au2702 al2702"            # 面板上的最近月
```

### 2.1 列出每条链的期权

`ChainContractsMain` 从行情缓存（Redis）列出每条链当前挂牌的期权，输出 CSV，只读，不写任何地方：

```bash
set -a; source <panel.env 路径>; set +a
java -cp "$LIB" com.quantlink.fin.runner.volrev.ChainContractsMain $CHAINS > var/chain-options.csv
head -3 var/chain-options.csv
```

### 2.2 期权 tick 和期货行

每条链执行一次 `seed-option-tick.sql`，行权价从上一步的 CSV 里取一个真实挂牌的：

```bash
$PSQL $DB -v chain=ag2702 -v strike=<CSV 里 ag2702 的任一行权价> -f tools/db/seed-option-tick.sql
```

它写入这条链的一行期权（带 tick）和期货行（交易所、品种、乘数、期货 tick）。

### 2.3 登记全部期权

策略的本地风控只允许 `instruments` 表里有的合约下单。把 2.1 的 CSV 全部登记进去：

```bash
$PSQL $DB -f tools/db/seed-chain-options.sql < var/chain-options.csv
```

最后打印每条链“缓存里挂牌数 / 表里登记数”，两者应相等（表里可能多一行 2.2 写入的）。

### 2.4 策略、部署和账户

```bash
$PSQL $DB -v chains=ag2702,au2702,al2702 -f tools/db/seed-pc117-volrev-paper.sql
```

它写入（已有的行保留）：

- SimVenue 的柜台、agent、账户和 ORS 行，ORS 行置为 `RUNNING`；
- 账户限额 `account_risk_limits`：没有这一行，所有开仓都会被拒；
- 策略 `VOLREV-PC117` 的版本 `paper-v1`、它的 book、绑定和部署（ACTIVE）。

最后一行打印部署号，填进 `panel.env` 的 `QF_VOLREV_DEPLOYMENT_ID`。脚本可以重复执行。

## 3. panel.env 新增项

```bash
# Aeron：独立常驻的媒体驱动，所有进程共用
QF_AERON_DIR=D:/quantlink-fin/var/aeron
QF_CENTRE_AERON_DIR=D:/quantlink-fin/var/aeron
QF_CENTRE_EMBEDDED_DRIVER=false

# 策略读部署行
QF_DB_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow
QF_DB_USER=postgres
QF_DB_PASSWORD=
QF_VOLREV_DEPLOYMENT_ID=<2.4 打印的部署号>

# 持久目录（不要放在 Temp 或 build/ 下）
QF_RUN_DIR=D:/quantlink-fin/var/run
QF_RUNNER_DIR=D:/quantlink-fin/var/runner
QF_VOLREV_STATE_DIR=D:/quantlink-fin/var/volrev
QF_SIM_VENUE_STATE_DIR=D:/quantlink-fin/var/sim-venue

# SimVenue 撮合哪些链（与 2.4 的 chains 相同）
QF_SIM_VENUE_UNDERLYINGS=ag2702,au2702,al2702
```

`QF_CONTROL_PLANE_*`、`QF_REDIS_*`、`QF_MD_*` 沿用面板的配置。`QF_STOP_FILE` 不要写进
`panel.env`：计划任务给每个进程单独设置。

## 4. 启动顺序

| 顺序 | 进程 | 命令 | 谁来启停 |
|---|---|---|---|
| 1 | 媒体驱动 | `deploy/shared/run-aeron-driver.sh <panel.env>` | 手工，常驻（与控制面一样开一个终端） |
| 2 | 控制面 | 见下 | 手工，常驻 |
| 3 | 中枢服务 | `deploy/shared/run-centre-service.sh <panel.env>` | 计划任务按时段 |
| 4 | 面板 | `deploy/shared/run-option-panel.sh <panel.env>` | 计划任务按时段 |
| 5 | SimVenue | `deploy/run-sim-venue-paper.sh <panel.env>` | 计划任务按时段（`-Paper`） |
| 6 | vol_reversion | `deploy/run-volrev-paper.sh <panel.env>` | 计划任务按时段（`-Paper`） |

控制面要打开 Aeron，并带上 Aeron 需要的 JVM 参数：

```bash
QF_PG_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow QF_PG_USER=postgres QF_PG_PASSWORD="" \
QF_HTTP_PORT=8080 QF_MARKET_AUTO=false \
QF_AERON_ENABLED=true QF_AERON_DIR=D:/quantlink-fin/var/aeron \
QF_RECON_SIMVENUE_SNAPSHOT=D:/quantlink-fin/var/sim-venue/sim-venue-snapshot.json \
QF_RECON_SIMVENUE_HEALTH=D:/quantlink-fin/var/sim-venue/sim-venue-health.json \
  java --add-opens java.base/jdk.internal.misc=ALL-UNNAMED --add-opens java.base/sun.nio.ch=ALL-UNNAMED \
       -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar
```

控制面日志里必须有 `[order-update] connected to the media driver at D:/quantlink-fin/var/aeron`。
没有这一行，订单和成交不会入库。

计划任务（覆盖已有的同名任务，只是多了 `-Paper`）：

```powershell
schtasks /create /tn quantlink_option_panel /f /sc minute /mo 2 /it /tr "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File <仓库目录>\deploy\option-panel-session.ps1 -EnvFile <panel.env 路径> -Paper"
```

`-Paper` 让会话脚本在中枢服务和面板之后启动 SimVenue 和策略，收盘时先停策略、再停 SimVenue。
驱动不在时，会话脚本只记一条日志，不启动这两个进程。

## 5. 停止

与面板相同，用停止文件让进程正常退出（Windows 上脚本发不了 Ctrl+C）：

```powershell
New-Item -ItemType File <仓库目录>\var\panel-keepalive.paused    # 先暂停计划任务
New-Item -ItemType File <仓库目录>\var\volrev.stop
New-Item -ItemType File <仓库目录>\var\sim-venue.stop
```

- 策略退出时写状态文件（`QF_VOLREV_STATE_DIR\VOLREV-PC117.json`）：持仓、批次、当期 PnL、
  每个合约的穿越状态。下次启动从这里恢复，并在 15 秒后与 SimVenue 的持仓对账；
  不一致时停止开仓并告警 `VOLREV_RECONCILE`。
- SimVenue 每笔成交都写日志文件，强杀也不丢；策略强杀会丢最近几秒的状态，重启对账时会报出来。
- 要清空模拟账户重新开始：停掉两个进程，删除 `QF_SIM_VENUE_STATE_DIR` 和
  `QF_VOLREV_STATE_DIR` 下的文件，再启动。

## 6. 日常检查

```bash
# 订单与成交（控制面记录的）
$PSQL $DB -c "select client_order_id, instrument_id, side, offset_flag, price, qty, filled_qty, status, created_at
              from orders where account_id = 'SIMVENUE-001' order by created_at desc limit 20"
$PSQL $DB -c "select instrument_id, side, price, qty, created_at
              from trades where account_id = 'SIMVENUE-001' order by created_at desc limit 20"

# 每个合约为什么没交易（block 为空才会开仓）
$PSQL $DB -c "select l->>'underlying', coalesce(nullif(l->>'block',''), '可交易'), count(*)
              from strategy_leg_control_state s, jsonb_array_elements(s.legs) l group by 1, 2 order by 1, 2"

# SimVenue 自己的计数
type D:\quantlink-fin\var\sim-venue\sim-venue-health.json
```

`block` 的取值：`OUT_OF_POOL`（不在报价池）、`NO_CENTRE`（没有可用中枢）、`HALT`、`CLOSE_ONLY` 等。

## 7. 换月

最近月到期前两个交易日起不再开新仓（`noOpenDays 2`）。换到下一个月份时：

1. 停策略和 SimVenue（§5）。
2. 新月份按 §2.1–2.4 重做，`chains` 换成新月份。
3. `panel.env` 里 `QF_SIM_VENUE_UNDERLYINGS` 换成新月份。
4. 删除暂停文件，计划任务在时段内拉起两个进程。

旧月份的持仓会在 SimVenue 里留着，直到被平掉或到期；策略只管配置里的链。

## 8. 出问题时

| 现象（策略日志 `volrev-paper.log`） | 原因与处理 |
|---|---|
| 所有合约 `block` 为 `NO_CENTRE` | 没收到中枢帧：中枢服务是否在跑、`QF_CENTRE_AERON_DIR` 是否与 `QF_AERON_DIR` 相同、驱动是否在跑 |
| `VOLREV_ORDER_REJECTED ... inactive or unknown instrument` | 合约没登记：重做 §2.3 |
| `... venue is unavailable or stale` | 控制面没设 `QF_RECON_SIMVENUE_*`，或 SimVenue 没在跑 |
| `... account risk limits are not configured` | 没执行 §2.4（或执行的是旧版脚本） |
| `... not a trading day or trading calendar unavailable` | 控制面的交易日历：看控制面日志 |
| 订单有、`orders` 表里没有 | 控制面日志里的 `[order-request]`：`no RUNNING ORS`（重做 §2.4）、`book_id` 为空（重做 §2.4） |
| 一张单一直是 `NEW` | 发单时 SimVenue 不在或刚断开，单没送到。该合约之后不再开仓，需重启策略 |
| `the Aeron client is closed ... exiting` | 进程卡顿超过 10 秒，被驱动判定超时。进程已退出，计划任务 2 分钟内重启它 |

被本地风控拒绝的单：该合约的信号不会作废，60 秒后再试一次，所以修好配置后不必重启策略。
