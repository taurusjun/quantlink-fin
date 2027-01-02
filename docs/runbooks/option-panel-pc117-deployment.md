# 期权面板：pc117 实盘部署（报价中枢 m17）

本文是在 **pc117（`10.21.79.117`，Windows，Git Bash）** 上把期权面板升级到
带报价中枢的版本、并接实盘行情测试的操作步骤。按顺序执行即可。

pc117 现有环境（行情源、便携 PG、控制面端口）见
`docs/runbooks/option-panel-environments.md`；中枢算法见
`docs/architecture/31-报价中枢与带宽.md`。

```text
pc117
├── 行情：Redis 10.21.77.240:9379（首屏） + 行情服务 ws://10.21.77.240:11201（逐笔）
├── CentreServiceMain 中枢服务：算中枢、写中枢文件和库备份、每分钟发中枢帧（内嵌 Aeron 驱动）
├── OptionPanelMain   面板：算 IV、即时曲线；中枢从中枢帧读，不自己算
├── 控制面 :8080      存快照、转发 /ws/market；保存中枢备份
└── 便携 PG 127.0.0.1:55432/quantlink_fin_shadow
```

面板不读 ClickHouse：首屏从 Redis 取，之后从行情服务收逐笔。

在此基础上让 vol_reversion 策略用实盘行情做模拟交易（SimVenue 撮合），见
`docs/runbooks/volrev-paper-pc117.md`。那时媒体驱动改为独立常驻，中枢服务不再内嵌驱动。

---

## 0. 这次升级改了什么（与 12-14 那版相比）

| 项 | 影响 |
|---|---|
| 报价中枢 + 带宽 θc（研究仓 m17） | 页面多一条中枢线和 ±θc 虚线；面板多一个 `qf-panel-center` 线程 |
| 中枢状态持久化 | 本地文件 `QF_PANEL_CENTER_DIR/center-<链>.json` + 控制面库表 `option_panel_center_state`（迁移 t064） |
| 期权最小价位 | 改读控制面 `/api/v1/instruments` 中该链期权行的 `tick_size`；**没有就该链中枢 UNSUPPORTED** |
| `instruments.tick_size` 不再有默认值 | 迁移 t065；新建合约必须填 tick |
| `trades` 去掉 trade_id 全局唯一索引 | 迁移 t066；CTP TradeID 每日重置，旧索引会让次日同号成交写库失败 |
| Windows 上的两处文件写入 | SimVenue 状态日志每行都读不回来、指标引擎 apply-cut 写盘报 AccessDenied，均已修 |
| 中枢服务独立成进程（33 §4） | 多一个进程 `CentreServiceMain`，与面板共用 `panel.env`；中枢只在它里面算和保存，面板只读中枢帧。pc117 没有 Aeron 媒体驱动，由中枢服务内嵌一个，所以**中枢服务要先于面板启动**；两者各连一路行情（两条 quote-center 会话） |

---

## 1. 停掉正在运行的面板（和中枢服务）

手工在终端里启动的：在那个终端里按 **Ctrl+C**。正常退出会触发关闭钩子把
中枢写盘；不要用任务管理器强杀（强杀会丢最近最多 5 分钟的中枢）。旧版只有面板一个进程，
中枢在面板里，同样按 Ctrl+C。

已经按 §6.1 配了按时段启停的：先建暂停文件（否则 2 分钟内会被重新拉起），再建
停止文件，进程会自己正常退出并保存中枢（旧版没有 `centre.stop`，建了也无妨）：

```powershell
New-Item -ItemType File <仓库目录>\var\panel-keepalive.paused
New-Item -ItemType File <仓库目录>\var\panel.stop
New-Item -ItemType File <仓库目录>\var\centre.stop
```

升级做完、要恢复按时段启停时删掉暂停文件（§6.1 末尾）。

控制面也要停：新 jar 才有中枢备份接口和 tick 校验。

---

## 2. 拉代码并构建

```bash
cd <pc117 上的仓库目录>
git fetch gitee
git checkout main
git pull --ff-only gitee main
git log --oneline -1          # 应不早于本文档所在的提交

./gradlew :backend:runtime-runner:installDist :backend:control-plane:bootJar --offline
cd web && npx vite build && cd ..
```

`--offline` 失败（缺依赖）就去掉它重跑一次。

---

## 3. 数据库迁移（t064–t071、option-fill-iv）

便携 PG 先起来（见 environments 文档 §6 第 1 步），然后：

```bash
PSQL="$LOCALAPPDATA/Temp/qf-pg/bin/psql.exe"
DB="-h 127.0.0.1 -p 55432 -U postgres -d quantlink_fin_shadow"

# t065 会给 tick_size 加 > 0 约束；先确认没有违规行（应为 0）
$PSQL $DB -c "select count(*) from instruments where tick_size is null or tick_size <= 0"

$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t064-option-panel-center.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t065-instrument-tick-required.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t066-trade-id-per-day.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t067-strategy-leg-controls.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t068-option-centre-adjustments.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t069-audit-hash-escapes.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t070-strategy-chain-pnl.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-option-fill-iv.sql
$PSQL $DB -v ON_ERROR_STOP=1 -f tools/db/migrate-t071-broker-test.sql

# 验收
$PSQL $DB -c "\d option_panel_center_state"
$PSQL $DB -c "select conname from pg_constraint where conname = 'instruments_tick_size_positive'"
$PSQL $DB -c "select indexname from pg_indexes where indexname = 'uq_trades_trade_id'"   # 应为 0 行
$PSQL $DB -c "\dt strategy_leg_control*"   # 应为 3 张表
$PSQL $DB -c "\dt option_centre_adjustment*"   # 应为 3 张表
$PSQL $DB -c "\d option_fill_iv"
$PSQL $DB -c "\dt broker_test_*"   # 应为 3 张表
```

四个迁移都可以重复执行。第一条查询不是 0 时，先把那些行的 `tick_size` 改成
正确值再执行 t065。

> 便携 PG 的数据目录在 `%LOCALAPPDATA%\Temp` 下，12-11 关机时损坏过一次。
> 中枢的数据库备份就存在这里，所以它**不是**可靠的第二份。真正的跨机/丢盘保护
> 要等控制面迁到 243 或 190 的正式库。

---

## 4. 给每条链补期权的 tick_size

面板按链取 `instruments` 里**该链期权行** `tick_size` 的最小值。每条链有一行
带正确 tick 的期权就够，不需要逐个行权价都录。

### 4.1 先看面板要显示哪些链

`QF_PANEL_PRODUCTS=ag,au,al` 时，面板取每个品种最近未到期的月份。启动后日志里
会打印链名；装了 `redis-cli` 的话也可以先查 Redis：

```bash
redis-cli -h 10.21.77.240 -p 9379 --scan --pattern 'ag2*' | head
```

### 4.2 查库里已有的期权 tick

```bash
$PSQL $DB -c "select underlying_id, min(tick_size), count(*) from instruments
              where instrument_type = 'OPTION' group by 1 order by 1"
```

### 4.3 缺的链补一行：`tools/db/seed-option-tick.sql`

tick 值已经写在脚本里，不用自己查：来自交易所合约细则，并在研究仓
（`option_market_making_bt` 的 `backtest/data.py`）用 Wind 期权收盘价的最小正变动
逐品种核对过。脚本覆盖 ag 0.5、au 0.02、al 0.5、cu 2、zn 1、ni 0.5、ru 0.5、
rb 0.5、sc 0.05；不在表里的品种脚本直接报错，不会猜。

每条链只需要一个**真实挂牌的行权价**（行是真实合约，不是占位）。最简单的取法：
先按第 6 节启动一次，面板页上这条链虽然中枢显示 UNSUPPORTED，T 型报价表照常
列出行权价，随便取一个。然后：

```bash
$PSQL $DB -v chain=ag2702 -v strike=<页面上的一个行权价> -f tools/db/seed-option-tick.sql
$PSQL $DB -v chain=au2702 -v strike=<...> -f tools/db/seed-option-tick.sql
$PSQL $DB -v chain=al2702 -v strike=<...> -f tools/db/seed-option-tick.sql
```

每次输出一行 `ag2702C<行权价> | ag2702 | 0.500000` 即成功；可重复执行。
补完重启面板，日志里不再出现 `no option tick_size for ...`。换月后新链再跑一次。

也可以在前端“品种配置”页手工新建一行期权合约，效果一样（“最小变动”现在必填）。

---

## 5. panel.env 改动

在 pc117 现用的 `panel.env` 里加 / 核对：

```bash
# 中枢状态目录（只有中枢服务用）：必须是持久目录，不要放在 Temp 或仓库 build/ 下
QF_PANEL_CENTER_DIR=D:/quantlink-fin/var/panel-center

# 中枢帧：pc117 没有 Aeron 媒体驱动，中枢服务内嵌一个，面板通过它读中枢帧
QF_CENTRE_AERON_DIR=D:/quantlink-fin/var/aeron-centre
QF_CENTRE_EMBEDDED_DRIVER=true

# 控制面：本机 8080
QF_CONTROL_PLANE_URL=http://127.0.0.1:8080

# Windows 没有 taskset，留空
QF_PANEL_CPUS=
QF_CENTRE_CPUS=
```

`QF_CENTRE_AERON_DIR` 每次中枢服务启动时会清空重建（内嵌驱动），不要指向别的程序在用的目录。

不设 `QF_PANEL_CENTER_DIR` 时默认是相对启动目录的 `var/panel-center`，换个目录
启动就找不到旧状态，所以要写绝对路径。目录不存在会自动创建。

其余行情变量（`QF_REDIS_*`、`QF_MD_*`、`QF_PANEL_PRODUCTS` 等）不变。

---

## 6. 启动

```bash
# 1. 控制面（新 jar）
QF_PG_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow QF_PG_USER=postgres \
QF_PG_PASSWORD="" QF_HTTP_PORT=8080 QF_MARKET_AUTO=false \
  java -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar

# 2. 中枢服务（另开一个终端；必须先于面板，面板通过它内嵌的驱动读中枢帧）
deploy/shared/run-centre-service.sh <pc117 的 panel.env 路径>

# 3. 面板（再开一个终端，等中枢服务日志出现 "[aeron-driver] embedded" 之后）
deploy/shared/run-option-panel.sh <pc117 的 panel.env 路径>

# 4. 前端：运行 §2 构建好的版本；开发模式（npx vite）慢 4 倍以上，不要用来盯盘
cd web && npx vite preview --host 127.0.0.1 --port 5173
```

### 6.1 按交易时段启停（计划任务）

中枢服务和面板跟行情模块同步：开盘前启动、收盘后停止，与 190 用的是同一套时段（照抄 190
行情接入 ORS 的定时任务 `/etc/cron.d/quantlink-ors`；pc117 的全部计划任务与配置见
`deployment-config.md` §5）
（`deploy/shared/option-panel-session.sh` 的 Windows 版 `deploy/option-panel-session.ps1`）。
计划任务每 2 分钟跑一次，对一次账：

| 时段（北京时间） | 窗口 | 星期 |
|---|---|---|
| 日盘 | 08:45 起，15:10 停 | 周一至周五 |
| 夜盘 | 20:45 起，次日 02:40 停 | 周一至周五晚 |

- 窗口内哪个不在就启动哪个（先中枢服务，等 5 秒再面板；盘中崩溃后也会拉起），各开在一个
  最小化的控制台窗口，输出写 `%LOCALAPPDATA%\quantlink-fin\centre-service.log` 和 `option-panel.log`；
- 窗口外在跑就停，先面板、后中枢服务：脚本建 `<仓库目录>\var\panel.stop` / `centre.stop`，
  进程看到后正常退出，中枢服务的关闭钩子保存中枢并交给控制面备份（Windows 上脚本无法给别的
  控制台发 Ctrl+C，所以用停止文件；进程启动时会先删掉残留的停止文件）。30 秒还没退才强制结束并记日志；
- `<仓库目录>\var\panel-keepalive.paused` 存在时什么都不做（升级、时段外调试）；
- 脚本自己的记录写 `%LOCALAPPDATA%\quantlink-fin\option-panel-session.log`；
- 节假日不看日历：休市日窗口内面板照常起，只是没有行情、中枢不更新，到点停；
- 时刻可用环境变量 `QF_PANEL_DAY_START/DAY_STOP/NIGHT_START/NIGHT_STOP`（`hhmm`）覆盖。

先确认时段判断和能否拉起：

```powershell
powershell -NoProfile -File <仓库目录>\deploy\option-panel-session.ps1 -InSession -Now '3 1000'   # yes
powershell -NoProfile -File <仓库目录>\deploy\option-panel-session.ps1 -InSession -Now '3 1600'   # no
# 在交易时段内、面板没在跑时：
powershell -NoProfile -ExecutionPolicy Bypass -File <仓库目录>\deploy\option-panel-session.ps1 -EnvFile <panel.env 路径>
Get-Content $env:LOCALAPPDATA\quantlink-fin\option-panel-session.log -Tail 3
```

Git Bash 不在 `C:\Program Files\Git\bin\bash.exe` 时，加 `-Bash <bash.exe 路径>`。

再注册计划任务（用运行面板的那个 Windows 账户，登录后运行）：

```powershell
schtasks /create /tn quantlink_option_panel /f /sc minute /mo 2 /it /tr "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File <仓库目录>\deploy\option-panel-session.ps1 -EnvFile <panel.env 路径>"
schtasks /query /tn quantlink_option_panel
```

收盘后看 `option-panel-session.log` 应有 `panel stopped` 和 `centre service stopped, centres saved`；
下一个时段开盘前应有 `session open, centre service not running: starting it`，紧接着
`session open, panel not running: starting it`；中枢服务日志里中枢是从文件恢复的，不是 reseeding。

中枢服务和面板都依赖控制面（启动时读合约和期权 tick，中枢服务运行中备份中枢）。控制面目前仍按上面
第 1 步手工启动，常驻不停。控制面不在时它们启动会失败退出（日志里是连不上
`QF_CONTROL_PLANE_URL` 的错误），2 分钟后再试，控制面起来后自然就起来了。

恢复按时段启停 / 撤销：

```powershell
Remove-Item <仓库目录>\var\panel-keepalive.paused
schtasks /delete /tn quantlink_option_panel /f
```

---

## 7. 验收

### 7.1 启动日志

以下中枢相关的几行在 **`centre-service.log`**（中枢服务）里，面板日志里没有。

| 日志 | 含义 | 处理 |
|---|---|---|
| `[panel] role CENTRE, centre frames on Aeron stream 1101 in ...` | 中枢服务起来了 | 目录应是 `QF_CENTRE_AERON_DIR` |
| `[aeron-driver] embedded dir=...` | 内嵌驱动起来了 | 面板要在这之后启动 |
| `[centre] N centre frames not delivered (no reader connected?)` | 面板没在读 | 面板没起或没连上驱动；面板起来后消失 |
| `[centre] centre reader: no media driver in ...`（面板日志） | 面板找不到驱动 | 中枢服务没起或 `QF_CENTRE_AERON_DIR` 两边不一致；每 5 秒重试 |
| `no option tick_size for <链> in the instruments table; its centre stays off` | 该链没有期权 tick | 回到 §4 补行 |
| `centre of <链> restored from the database backup` | 文件缺失，从库里恢复 | 正常；确认 `QF_PANEL_CENTER_DIR` 没写错 |
| `centre of <链> not restored: its last update is outside the trading calendar; reseeding` | 旧状态太久远 | 正常，重新累计 |
| `centre backup of <链> not stored; the file is current` | 控制面没收下备份 | 查控制面是否是新 jar、t064 是否执行 |
| `[centre] centre frame failed: ...` | 某分钟中枢计算异常 | 记下全文反馈 |
| `[centre] service id centre-...: adjustments pushed by the control plane, ...` | 中枢微调链路已启用 | 页面上显示的服务名就是这个 |
| `[centre] control plane link not connected: ...; ... dialling again every few seconds` | 连不上控制面的 `/ws/centre-runtime` | 控制面没起、不是新 jar，或 `QF_CONTROL_PLANE_URL`/账号不对；连上后打印 `link up again` |
| `[centre] N adjustment receipts wait for the control plane` | 回执积压，等控制面 | 控制面恢复后自动补发，打印 `receipts delivered` |
| `[centre] adjustment of <链> revision N in force (...)` | 收到并用上了一版微调 | 页面该版本状态应在几秒内变为“已发布”/“已生效” |

### 7.2 页面

期权面板每条链的中枢状态：

| 状态 | 含义 |
|---|---|
| `SEEDING` | 还没有第一帧有效的中枢 |
| `WARMING` | 中枢在累计、带宽在标定，曲线已画出，**不可用于报价** |
| `READY` | 连续满 4 个交易日后进入，可用 |
| `UNSUPPORTED` | 缺期权 tick 或品种不在研究先验里，悬停看原因 |
| `OFFLINE` | 面板还没收到中枢服务的帧（中枢服务没起或驱动不通） |

中枢帧超过 3 分钟没更新时面板标记为过期（`stale`），保留最后一帧。

### 7.3 文件与数据库

```bash
ls -l D:/quantlink-fin/var/panel-center/          # 每 5 分钟更新一次
$PSQL $DB -c "select chain_id, algorithm, saved_at, received_at
              from option_panel_center_state order by chain_id"
curl -s -u <控制面用户>:<密码> http://127.0.0.1:8080/api/v1/option-panel/center-state/ag2702 | head -c 300
```

`saved_at` 应与文件修改时间一致，相差不超过几秒。

### 7.4 跨日重启

收盘后 Ctrl+C 停面板和中枢服务，下一个交易日开盘前再启动（或交给 §6.1 的计划任务）：

- 日志里**不**应出现 `reseeding`；
- 页面状态保持 `WARMING`（或 `READY`），不回到 `SEEDING`。

---

## 8. 什么时候能 READY

研究仓历史行情只到 2026-11-24，ag/au/al 的 2702 也没有完整数据，所以**不能用
`centerWarmup` 预热**。中枢只能实盘积累：

```text
第 1 个交易日   SEEDING → WARMING
第 2–4 个交易日 WARMING（带宽标定需要前两日 + 当日）
第 5 个交易日起 READY
```

夜盘属于下一个交易日。中间停机不清零，只要每次重启都读到同一个
`QF_PANEL_CENTER_DIR`。

有了足够新的 L1 历史数据后可以改用预热，命令见
`docs/architecture/31-报价中枢与带宽.md` §4.1。

---

## 9. 回滚

```bash
git checkout 34c532a          # 中枢之前的提交
./gradlew :backend:runtime-runner:installDist :backend:control-plane:bootJar --offline
```

t064 只新增一张表，留着不影响旧版本。t065 只去掉 `tick_size` 的默认值并要求 > 0；
旧版控制面新建合约不传 tick 时会自己填 0.01，回滚期间新建合约要手动填正确的 tick。
t066 删掉的 trade_id 全局唯一索引是错的，回滚时不要加回来。

---

## 10. 已知限制

1. 中枢线程卡住时用当前盘口补算漏掉的分钟（最多 120 分钟、同一交易日内）；
   进程停机期间的分钟不补。
2. 稀薄品种的波浪形即时曲线照常参与中枢更新（与研究仓 m17 一致），是否加
   门控待研究侧定。
3. 面板的价格空间无套利检查还没实现。
4. 控制面接收每秒约 45 个 POST 的压力只在本地模拟过，pc117 只跑 3 个品种，
   负载远低于此。
