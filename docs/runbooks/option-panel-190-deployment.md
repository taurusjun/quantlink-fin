# 期权行情面板：190 服务器部署配置

本文说明在 **190（`101.43.54.190`）** 上部署期权行情面板需要替换哪些内容。

**核心前提**：190 **连不到**本机用的行情源（`10.21.77.240` 的 Redis `9379` 和
quote-center WS `11201`，都是内网地址）。因此 190 必须改用**自己已有的 CTP 行情**
——由 190 上的 `ctp-adapter` 采集，通过 Aeron 流分发给面板。

面板支持两种行情源，按配置自动选择：

| 行情源 | 适用 | 需要的配置 |
|---|---|---|
| **Aeron**（190 用这个） | 本机有 `ctp-adapter` | `QF_PANEL_AERON_DIR` |
| quote-center WS + Redis（pc117 用这个） | 能访问远程行情服务 | `QF_MD_*` + `QF_REDIS_*` |

代码位置：`AeronPanelFeed`（Aeron 源）与 `QuoteCenterFeed`（远程源），
由 `OptionPanelMain.build()` 按 `QF_PANEL_AERON_DIR` 是否为空选择。

---

## 1. 190 上要替换什么（逐项）

| 项 | pc117（现在） | **190 必须换成** |
|---|---|---|
| 行情源 | `QF_REDIS_HOST=10.21.77.240` + `QF_MD_URL=ws://10.21.77.240:11201` | **全删**，改用 `QF_PANEL_AERON_DIR` |
| 行情账号 | `QF_MD_USER` / `QF_MD_PWD` | **不需要**（Aeron 是本地 IPC） |
| 首屏快照 | Redis `MGET` 全链 | **不需要**，Aeron 推送逐步填充 |
| 合约发现 | Redis `SCAN` 按品种前缀 | **改读控制面 `/api/v1/instruments`** |
| Aeron 目录 | — | `QF_PANEL_AERON_DIR=/var/lib/quantlink-fin/aeron` |
| Aeron 通道 | — | `QF_PANEL_AERON_CHANNEL=aeron:ipc`（同机才用 ipc） |
| Aeron 流 | — | **与 agent 的 `--md-stream` 一致**：SIMGUOSHENG `1110`、SIMNOW `1100`（`1001` 是 SimVenue 的流，不是 CTP 的） |
| 控制面地址 | `http://127.0.0.1:8080` | `http://127.0.0.1:18081`（190 上的端口） |
| 数据库 | 便携 PG `127.0.0.1:55432/qf_panel_e2e` | 190 本机 PG，库名按 190 实际 |
| 到期日来源 | 日历推算（非 SHFE 不准） | **`QF_PANEL_INSTRUMENT_MASTER`** 指向 `tbinstrument_info` 导出 |

**一句话**：把「远程 Redis + WebSocket」整组配置换成「本地 Aeron 目录 + 流号」，
其余（品种清单、利率、发布间隔、控制面地址）保持同名字段、换值即可。

---

## 2. 190 的 panel.env

```bash
# /etc/quantlink-fin/panel.env      root:quantlink 0640

# --- 行情源：本地 CTP adapter 的 Aeron 流 ---
# 有这一项，面板就完全不读 Redis 也不连 quote-center
QF_PANEL_AERON_DIR=/var/lib/quantlink-fin/aeron
QF_PANEL_AERON_CHANNEL=aeron:ipc
# 流号必须等于 agent 启动参数里的 --md-stream（见 runtime-agent-*.properties）
#   SIMGUOSHENG：1110    SIMNOW：1100
QF_PANEL_AERON_STREAM=1110
# venue 必须等于 agent 的 --venue-id；留空收全部
QF_PANEL_AERON_VENUE=SIMGUOSHENG

# --- 控制面：190 自己的 18081 ---
QF_CONTROL_PLANE_URL=http://127.0.0.1:18081
QF_CONTROL_PLANE_USER=
QF_CONTROL_PLANE_PASSWORD=

# --- 到期日：交易所合约主数据导出 ---
# dbtrade.tbinstrument_info 的导出（CSV 或竖线分隔）。面板从里面读 expire_date，
# 因为各交易所到期规则不同，单一日历规则只对上期所成立。
# 期权最小变动价位不从这里读：取 190 本地 instruments 表期权行的 tick_size，
# 缺了该链中枢为 UNSUPPORTED。
QF_PANEL_INSTRUMENT_MASTER=/var/lib/quantlink-fin/instrument_master.csv
# 该文件的生成方式见 docs/runbooks/option-panel-expiry-data.md

# --- 展示范围 ---
# 只能列 adapter 实际订阅过的品种：Aeron 流里没有的品种会是一条空链
QF_PANEL_PRODUCTS=ag,au
# 留空 = 每个品种自动取最近未到期的月份
QF_PANEL_MONTHS=
QF_PANEL_RATE=0
QF_PANEL_FEED_LOSS_MS=5000
QF_PANEL_PUBLISH_MS=1000
# 单链最小拟合间隔
QF_PANEL_FIT_MS=3000

# --- 中枢服务（33 §4）---
# 中枢状态目录，只有中枢服务用，必须持久
QF_PANEL_CENTER_DIR=/var/lib/quantlink-fin/panel-center
# 中枢帧（Aeron 流 1101）用本机已有的驱动；面板和 vol_reversion 策略读同一目录
QF_CENTRE_AERON_DIR=/var/lib/quantlink-fin/aeron
QF_CENTRE_EMBEDDED_DRIVER=false
```

这个文件由**中枢服务**（`deploy/shared/run-centre-service.sh`）和**面板**（`deploy/shared/run-option-panel.sh`）共用。

**注意**：`QF_REDIS_HOST`、`QF_MD_URL`、`QF_MD_USER`、`QF_MD_PWD` 在 190 上**不要设置**。
设置 `QF_PANEL_AERON_DIR` 后它们会被忽略，但留着容易误导运维。

---

## 3. 190 上的前置条件

### 3.1 CTP adapter 必须已在跑，并且发 `MARKET_DATA`

面板只订阅，不驱动 CTP。190 上需要有：

```text
ctp-adapter（SIMGUOSHENG 或 SIMNOW）
  └─ 发布 SBE MarketDataV2 到自己的 --md-stream（SIMGUOSHENG 1110 / SIMNOW 1100）
```

启动参数里的行情流号必须与 `QF_PANEL_AERON_STREAM` 一致。检查：

```bash
ls /var/lib/quantlink-fin/aeron/*.cnc
```

**adapter 只订阅启动参数 `--instrument` 里列出的合约。** 只列了期货时，面板
能建出链但没有任何期权行，页面就是一张空表。面板要看的月份，期货和全部期权
都必须出现在这个列表里：

```text
--instrument ag2702 --instrument ag2702C10400 --instrument ag2702P10400 ...
```

几百个期权合约不要手写，按合约清单生成（与面板建链用的是同一份清单）。
`ag2612` 这种旧的近月合约在换月后要去掉，否则 adapter 会继续订阅已经到期的代码。

SimGuosheng 的 CTP 配置见 `AGENTS.md`：`PRODUCTION_MODE=0`、日盘时段、
gateway 配置 `/etc/quantlink-fin/ctp/ors_server_guosheng.cfg`。

### 3.2 控制面要能返回合约清单

Aeron 模式下链从 `GET /api/v1/instruments` 来。190 的
`instruments` 表**必须包含**面板要显示的品种。

**这是 190 部署最容易踩的坑**：本机验证时 `instruments` 表只有
`ag2612` / `au2612` 等几条种子数据，导致按合约主数据建链时会漏品种。
190 上线前必须确认：

```sql
-- 190 的 PG：每个品种的期权行数与 tick_size（中枢带宽的 tick 地板）
select product, tick_size, count(*) from instruments
where instrument_type = 'OPTION' group by product, tick_size order by 1;
```

`tick_size` 必须是交易所公布的期权最小变动价位（以各交易所期权合约规则为准）。
迁移 t065 之前新建的行若没给 tick，会是旧默认值 0.01，必须改正：

```sql
update instruments set tick_size = <交易所期权 tick>
where instrument_type = 'OPTION' and product = '<品种>';
```

每个要显示的品种都应有期权行。若没有，需要先同步合约主数据
（`dbtrade.tbinstrument_info` 或 CTP `ReqQryInstrument` 的落库任务）。

### 3.3 CTP 账号与行情前置变更

账号与前置只存 190 的加密凭据库（`/etc/quantlink-fin/secrets`），仓库与本文件
都不写具体值。改值用 `tools/security/ctp_secrets.py` 的 `set`，不需要临时明文 cfg：

```bash
S=/opt/quantlink-fin/tools/security/ctp_secrets.py
K="--key /etc/quantlink-fin/secrets/ctp.key --file /etc/quantlink-fin/secrets/ctp.enc"

# 改行情前置（CTP 多个行情前置用分号分隔）
$S $K set --account TEST-GUOSHENG --investor-id <InvestorID>     --front-market 'tcp://222.71.253.5:33213;tcp://112.64.226.101:33213'

# 改密码：从 stdin 读，不进 argv，也不进 shell 历史
read -rsp 'password: ' P; printf '%s
' "$P" | $S $K set --account TEST-GUOSHENG --password-stdin

# 核对（只显示 investor/broker/有无密码/前置地址，不打印密码）
$S $K list
```

注意两点：

1. **同一个账号不要在 190 上起第二个 `qf-ctp-aeron`。** CTP 交易登录同一
   InvestorID 会互踢，现有 ORS 会被踢下线。面板现在的设计是**直接读 agent
   已经发布的行情流**，不新增任何 CTP 登录——这也是 `1 account = 1 agent =
   1 ORS` 的要求。
2. 如果新账号要作为**交易账号**（不只是行情），`BrokerID` 和交易前置必须
   一起核对，这次只改了行情前置和密码。

### 3.4 发布频率与数据库写入量

面板每秒把整条链的快照（含 161 点曲线）POST 给控制面，控制面原样 upsert 到
`option_panel_state.snapshot`。2026-12-14 实测单条快照大小：

| 链 | 合约数 | JSON |
|---|---:|---:|
| ag2702 | 314 | 106KB |
| au2702 | 162 | 62KB |
| al2702 | 140 | 55KB |

20 个品种、每秒一次 ≈ **2MB/s**，一天约 **170GB** 的行重写（含 WAL 与
autovacuum 压力）。三五个品种没问题，20 个品种常驻前要先压下来，三个可选做法：

1. `QF_PANEL_PUBLISH_MS=2000`：最省事，页面刷新变慢一半；
2. 控制面**照旧每秒转发 WebSocket，但每 5 秒才落库一次**（管理面仍然只做
   “存/转发”，不计算），首屏最多旧 5 秒；
3. 曲线按 41 点发布（页面宽度只有 ~1400px，161 点已经过采样）：fit 块从
   12KB 降到约 3KB。

建议先做 2 或 3；只跑三个品种时现状即可。

### 3.5 交易日历

`/api/v1/calendar/month` 和 `/api/v1/calendar/session-clock` 决定期权到期日与
交易时段。190 的 `trading_days.txt` 需覆盖到 2027 年（面板会算 `2701`/`2702` 的到期日）。

---

## 4. 启动顺序

```bash
# 1. 控制面（18081）
# 190 禁用 systemd，按 190 现有方式确认进程与端口
curl -s http://127.0.0.1:18081/api/v1/health

# 2. ctp-adapter（已有，确认在跑且有 1001 流）

# 3. 中枢服务（先于面板；面板和策略的中枢都从它来）
deploy/shared/run-centre-service.sh /etc/quantlink-fin/panel.env

# 4. 面板进程
deploy/shared/run-option-panel.sh /etc/quantlink-fin/panel.env

# 5. 自查
QF_PANEL_URL=http://127.0.0.1:18081 QF_PANEL_USER=... QF_PANEL_PASSWORD=... \
  python tools/market-data/option_panel_check.py
```

中枢服务和面板都必须常驻：它们不是一次性的报表任务。中枢只在中枢服务里计算，每分钟为每条链
在 Aeron 流 1101 上发一帧，面板和策略只读不算（架构文档 33 §4）。中枢（EMA）、带宽样本窗口与暖启动
参数每 5 分钟和中枢服务退出时写入 `QF_PANEL_CENTER_DIR`（默认 `var/panel-center`，
生产请设为持久目录），同时备份到实盘库 `option_panel_center_state`（先执行
`tools/db/migrate-t064-option-panel-center.sql`，`apply-v2-migrations.sh` 已包含）。
重启时取文件与数据库中较新的一份续算；停机期间的整分不补（进程运行中线程卡顿
的分钟会补，见架构文档 31 §1）。

**首次上线先预热**：中枢要 4 个交易日才 READY。上线前用最近 5 个交易日的历史
行情跑 `CenterWarmupMain`，把结果写进 `QF_PANEL_CENTER_DIR`，第一天就是 READY。
命令见 `docs/architecture/31-报价中枢与带宽.md` §4.1。

**绑核（可选）**：`QF_PANEL_CPUS=6` 或 `6,7`，启动脚本用 `taskset -c` 把整个面板
进程（行情、发布线程）限制在这些核上，不与策略进程抢核；中枢服务用 `QF_CENTRE_CPUS`。
按项目约定不用 systemd。中枢服务和面板跟交易时段启停，与 190 的行情模块同步：开盘前起
（先中枢服务）、收盘后停（先面板）（脚本 `deploy/shared/option-panel-session.sh`，cron 每 2 分钟对一次账）。cron 装在
`/etc/cron.d/quantlink-fin`（文件 `deploy/cron/quantlink-fin.cron`），**不要写进 root 的
crontab**；安装步骤与全部任务见 `deployment-config.md` §3。

| 时段（Asia/Shanghai） | 窗口 | 星期 |
|---|---|---|
| 日盘 | 08:45 起，15:10 停 | 周一至周五 |
| 夜盘 | 20:45 起，次日 02:40 停 | 周一至周五晚 |

- 窗口内哪个不在就启动哪个（覆盖开盘前启动和盘中崩溃）；窗口外在跑就 `kill -TERM`，
  中枢服务的关闭钩子保存每条链的中枢并交给控制面备份，30 秒还没退才强杀并记日志。
  日志：`/var/log/quantlink-fin/centre-service.log`、`option-panel.log`。
- 四个时刻照抄 190 行情接入 ORS 的定时任务（`/etc/cron.d/quantlink-ors`：08:45 / 20:45
  启动，15:10 / 次日 02:40 停止），面板与它读的行情同起同停。cron 每 2 分钟一次，
  所以实际在 08:46 / 20:46 起；那时行情若还没就绪，面板启动失败退出，下一轮再拉起。
  时刻可用 `QF_PANEL_DAY_START/DAY_STOP/NIGHT_START/NIGHT_STOP`
  （`hhmm`）覆盖，写在 `quantlink-fin.cron` 那一行的命令前。
- 节假日不看日历：休市日窗口内面板照常起，只是没有行情、中枢不更新，到点停。
- 升级或在时段外调试前建 `/opt/quantlink-fin/var/panel-keepalive.paused`，
  脚本就不再启停；做完删掉。
- 跨时段重启不丢中枢：停时写盘，下次启动按交易进度从文件或库备份恢复。

面板启动日志（Aeron 模式）：

```text
[panel] chain ag2701 options 238 expiry 2026-12-25 phases 7 (instrument master)
[panel] chain au2701 options 124 expiry 2026-12-25 phases 7 (instrument master)
```

`(instrument master)` 后缀表示链来自控制面合约表，而不是 Redis。

---

## 5. 前端放到 190

前端是纯展示层，所有价格和 IV 都由运行侧算好，页面不做金融计算。
把 `web/dist` 同步到 `/opt/quantlink-fin/web` 即可，nginx 配置已有
（`deploy/nginx-quantlink-fin.conf`，`8443` 反代 `/api/` 与 `/ws/` 到 `18081`）。

### 5.1 必须先解决：`/ws/market` 是全局总线

面板前端订阅的是 `/ws/market`，**这条流不只承载 `option_panel` 事件**，
还有订单、持仓相关行情。直接暴露到公网会连带泄露这些数据。

**上线前必须**为面板单独开一个只推 `option_panel` 的 WS 端点。
这一步目前**尚未实现**，是公网部署的阻塞项。

### 5.2 行情数据出公网的合规确认

把面板放到公网域名下等于把实时期权报价和 IV 暴露到互联网。
需要确认是否允许，以及认证强度（现有实现是 Basic Auth）。

---

## 6. 与本机（pc117）的差异速查

| 能力 | pc117 | 190 |
|---|---|---|
| 首屏速度 | Redis `MGET`，~600ms 全链 | **无首屏**，Aeron 推送逐条填，开盘后几秒内陆续出现 |
| 断线恢复 | 重连后重新 `MGET` | 重连 Aeron 后从最新帧继续，历史盘口靠后续推送补齐 |
| 跨日补快照 | `topUp()` 读 Redis | **无操作**（`topUp` 在无 Redis 时直接返回），靠当日推送重建 |
| 盘口龄 | 真实（Redis 带交易所时间） | 真实（Aeron 帧带 `eventTimeNanos`） |
| 到期日来源 | 交易日历推算 | 同左（**见下方已知问题**） |

---

## 7. 部署前的已知问题

1. **到期日：已改为读主数据，但 190 上必须提供导出文件。**
   各交易所的期权到期规则完全不同，按单一规则推算会错：实测 SHFE 规则
   把郑商所 2701 算晚 2 周、大商所算晚 9 天，并把已到期的 `lc2701` 当作有效月份。
   权威值是 `tbinstrument_info.expire_date`。

   面板通过 `QF_PANEL_INSTRUMENT_MASTER` 读这个导出（CSV/竖线分隔均可），
   需要的列：`instrument_id`、`expire_date`，以及 `product_id`。
   **未配置或读不到时回退到日历规则**，此时非 SHFE 品种的到期日仍然不准。
   190 上要专门放一份并定期更新。**具体的数据来源与定时任务配置见
   `docs/runbooks/option-panel-expiry-data.md`**，两条路径（Wind 表 / dbtrade）
   的取舍和 cron 写法都在那里。

   实测接入后（20 品种）：`au2701` 由错误的 `2027-01-25` 修正为 `2026-12-25`；
   郑商所全部为 `2026-12-11`；大商所为 `2026-12-16`；`sc2701` 为 `2026-12-15`；
   `lc` 正确选到 `lc2702`（`2027-01-08`）。

2. **190 的 `instruments` 表可能不全**（见 §3.2），会导致 Aeron 模式建链漏品种。

3. **`/ws/market` 未拆分**（见 §5.1），公网部署阻塞。

4. **Aeron 模式没有首屏比对计数**。`bootstrap.redisKept` 等字段在 Aeron 模式下
   恒为 0，属预期，不是故障。

---

## 8. 回滚

面板是只读监控，回滚只需停进程：

```bash
# 先暂停按时段启停，再停面板（SIGTERM，关闭钩子会保存中枢）
touch /opt/quantlink-fin/var/panel-keepalive.paused
pkill -TERM -f OptionPanelMain
```

不影响 CTP 交易链路，也不改动控制面数据（`option_panel_state` 表可留可删）。

---

## 8. 单机全栈：190 跑面板 + 控制面 + PG + 前端，243 只做跳板

这是改动最小、链路最短的形态：190 上自有 CTP 行情、控制面、数据库和 nginx；
243 不承载任何组件，只作为**运维入口**（RDP 进 243，再 ssh 到 190）。

```text
190
├── ctp-adapter ──Aeron(ipc, 1110)──▶ OptionPanelMain ──HTTP──▶ control-plane :18081
│                                                              └──▶ PostgreSQL
└── nginx :8443（/opt/quantlink-fin/web + /api、/ws 反代 18081）
243  ── ssh / 浏览器 ──▶ 190:8443
```

### 8.1 要成立的前提

| 项 | 检查 |
|---|---|
| 243 → 190 的 SSH | 243 上有 190 的 key（或密码），能 `ssh root@190` |
| 190 的 PG | 库里有 `option_panel_state`、`users`、`instruments` 等表 |
| 190 的 JDK | 控制面与面板都要 Java 21+ |
| 190 的 nginx | 已有 `deploy/nginx-quantlink-fin.conf`（8443 ssl，root `/opt/quantlink-fin/web`） |
| adapter 订阅 | `--instrument` 含目标月份期货 + 全部期权 |

### 8.2 部署顺序

```bash
# 在 pc117 上构建，然后只把产物送过去（190 不需要源码/构建环境）
cd web && npx vite build
scp -r web/dist/* root@190:/opt/quantlink-fin/web/     # 经 243 跳板时加 -J
# 控制面 jar 与面板分发包同理
scp backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar root@190:/opt/quantlink-fin/lib/
rsync -a backend/runtime-runner/build/install/runtime-runner/ root@190:/opt/quantlink-fin/runtime-runner/

# 190 上（ssh 进去）
# 1) 控制面：/etc/quantlink-fin/control.env 指向本机库，cron 每 2 分钟存活拉起
# 2) 面板：/etc/quantlink-fin/panel.env 用 Aeron 源，QF_CONTROL_PLANE_URL=http://127.0.0.1:18081
# 3) nginx -t && nginx -s reload
```

面板按交易时段启停、控制面常驻，都用 cron（项目禁用 systemd），装在
`/etc/cron.d/quantlink-fin`，见 `deployment-config.md` §3。

控制面可以用同样的方式包一个 `run-control-plane` 守卫脚本。

### 8.3 访问与调试

- 243 的浏览器直接开 `https://190:8443`（自签证书需接受一次），或
  `ssh -L 8443:127.0.0.1:8443 root@190` 后开 `https://127.0.0.1:8443`；
- 日志：`ssh root@190 tail -f /var/log/quantlink-fin/option-panel.log`；
- 调试前端代码时不需要每次传 dist：本机 `vite` 的代理目标可配，
  `QF_WEB_API_TARGET=https://190:8443 pnpm dev` 即可把热更新直接打到 190 的接口
  （`/ws` 默认由它推导，需要单独指定时用 `QF_WEB_WS_TARGET`）。

### 8.4 注意

- `8443` 目前很可能是公网可达的，而 `/ws/market` 是**全局总线**（含订单/持仓事件）。
  在“只从 243/pc117 访问”的阶段，应把安全组收敛到这两个 IP；公网开放前必须先拆
  出一个只推 `option_panel` 的 WS 端点（§5.1 的阻塞项）。
- 面板与控制面同机，面板约占 0.9GB 内存；190 同时跑 ORS，注意余量。

---

## 9. JVM 模块的可移植性（Windows 开发 → Linux 生产）

面板、拟合引擎、控制面都是纯 Java，**代码里没有任何平台相关调用**（2026-12-14 审计：
无 `os.name`、无 `C:\`/`D:/` 硬编码、无 `schtasks`、无注册表/服务 API；线程用
`Thread.ofPlatform()`，是 Java 21 的标准 API）。所以从 Windows 迁到 190 是
**换配置、换路径，不换代码**。

| 项 | Windows（现在） | 190（Linux） |
|---|---|---|
| 产物 | `runtime-runner/build/install/runtime-runner/`、`control-plane-*.jar` | 同一份产物，直接拷 |
| 行情源 | `QF_REDIS_HOST` + `QF_MD_URL` | `QF_PANEL_AERON_DIR/STREAM/VENUE`（删掉 Redis/MD 变量） |
| 控制面地址 | `http://127.0.0.1:8080` | `http://127.0.0.1:18081` |
| 库 | 便携 PG `127.0.0.1:55432` | 190 本机 PG |
| 到期日文件 | `D:/quantlink-fin/var/instrument_master.csv` | `/var/lib/quantlink-fin/instrument_master.csv` |
| 按时段启停 | 计划任务 + `deploy/option-panel-session.ps1`（停：停止文件） | cron + `deploy/shared/option-panel-session.sh`（停：SIGTERM） |
| 前端 | `vite dev` | `web/dist` → nginx `/opt/quantlink-fin/web` |

唯一平台绑定的是 C++ 适配器 `qf-ctp-aeron`（CTP Linux SDK），它本来就在 190 上跑，
不需要迁移。

### 9.1 迁移前要确认的一件事：JDK 版本

构建目标的 toolchain 是 **Java 25**（根 `build.gradle.kts`）。190 上如果只有
JDK 21，需要装 25，或者把 toolchain 降到 21。代码里用到的最高特性是 Java 21
（record、模式匹配 switch、`Thread.ofPlatform`），**没有发现 22–25 的新 API**，
所以降级理论上可行，但需要实际编译验证一次，我没有在 190 上跑过。

### 9.2 迁移后的验证顺序

1. `./gradlew :backend:runtime:test :backend:runtime-runner:test --offline`（与平台无关，先在有 JDK 的机器上跑一遍）；
2. 190 上先用 **Redis 之外的**最小配置启动：`QF_PANEL_AERON_DIR` 指向 adapter 的目录，
   确认日志出现 `[panel] chain … (instrument master)`；
3. 看 `option_panel_state` 是否有行、`fit.atMs` 是否推进；
4. `tools/market-data/option_panel_check.py` 跑一次自查；
5. 浏览器经 243 打开 `https://190:8443`，确认曲线与「即时C」状态 chip。
