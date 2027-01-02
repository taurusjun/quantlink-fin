# 部署配置总表（所有机器）

quantlink-fin 在各台机器上的**部署配置**都集中在这里：目录、配置文件、定时任务、
端口、数据库迁移。各个 runbook 只写操作步骤，配置以本文为准；改了任何一项（尤其
定时任务的时刻），本文和对应的配置文件必须在同一个提交里一起改。

密码、token、密钥不写进本文，只写它们存放的位置。项目禁用 systemd
（`deploy/README.md`），Linux 上的定时任务一律用 cron，Windows 上用任务计划程序。

最后核对：2026-12-19，190 上的现状是登录只读查看的；pc117 的现状按 runbook，未登录核对。

---

## 1. 机器与角色

| 机器 | 地址 | 角色 | 本文章节 |
|---|---|---|---|
| 190 | `101.43.54.190`（Linux，el9） | 生产：CTP adapter + Aeron、控制面、中枢服务、面板 | §2–§4 |
| pc117 | `10.21.79.117`（Windows） | 开发机：内网行情（Redis + 行情服务），中枢服务 + 面板实盘测试 | §5 |
| 243 | Windows Server 2025 | 跳板，调试用控制面 + PG | §6 |
| 5.7 | `hft@10.193.47.96`（Linux） | 唯一能连 `dbtrade` 的机器，导出交易数据 | §7 |

---

## 2. 190：目录与配置文件

运行用户 `quantlink`（uid 981）。安装根目录 `/opt/quantlink-fin`。

| 路径 | 属主 / 权限 | 内容 | 模板 |
|---|---|---|---|
| `/opt/quantlink-fin/app/control-plane.jar` | quantlink | 控制面 | 构建产物 |
| `/opt/quantlink-fin/deploy/` | root | cron 调用的脚本（见 §3.3） | `deploy/*.sh` |
| `/opt/quantlink-fin/bin/` | root | `market_watch.py`、`qf-fee-refresh`、`run-ors-secure` | — |
| `/opt/quantlink-fin/tools/` | root | 日历、备份、归档等工具 | `tools/` |
| `/etc/quantlink-fin/control.env` | root:quantlink 0640 | 控制面环境变量 | `deploy/shadow/env/control.env.example` |
| `/etc/quantlink-fin/panel.env` | root:quantlink 0640 | 中枢服务与面板共用的环境变量 | `deploy/shadow/env/panel.env.example` |
| `/etc/quantlink-fin/runtime-agent-{simnow,simnow7x24,guosheng,simvenue}.properties` | quantlink 0600 | RuntimeAgent | `deploy/runtime-agent-*.properties.example` |
| `/etc/quantlink-fin/sim-venue.env` | root:quantlink 0640 | SimVenue | `deploy/sim-venue.env.example` |
| `/etc/quantlink-fin/db-backup.env` | root 0600 | 数据库备份 | — |
| `/etc/quantlink-fin/trading_days.txt` | quantlink 0644 | 交易日历 | `tools/trading_calendar/` |
| `/etc/quantlink-fin/secrets/` | root:quantlink 0750 | CTP 加密凭据 `ctp.key` / `ctp.enc` | `tools/security/ctp_secrets.py` |
| `/etc/quantlink-fin/ctp/` | quantlink 0700 | CTP 配置模板 `*.cfg.tpl` | — |
| `/etc/cron.d/quantlink-fin` | root 0644 | 定时任务（§3） | `deploy/cron/quantlink-fin.cron` |
| `/var/lib/quantlink-fin/` | quantlink | Aeron 目录、费率快照、运行时缓存 | — |
| `/var/lib/quantlink-fin/panel-center/` | quantlink | 中枢服务的中枢状态（必须持久） | — |
| `/var/log/quantlink-fin/` | quantlink | 所有日志 | — |

### 2.1 panel.env（190，Aeron 模式）

完整说明见 `deploy/shadow/env/panel.env.example`。中枢服务（`deploy/shared/run-centre-service.sh`）和面板
（`deploy/shared/run-option-panel.sh`）读同一个文件。190 用本机 CTP adapter 的 Aeron 流，不配
`QF_REDIS_*` / `QF_MD_*`。

| 变量 | 190 取值 | 说明 |
|---|---|---|
| `QF_CONTROL_PLANE_URL` | `http://127.0.0.1:18081` | 本机控制面 |
| `QF_PANEL_AERON_DIR` | `/var/lib/quantlink-fin/aeron` | 有这项就走 Aeron |
| `QF_PANEL_AERON_STREAM` | SIMGUOSHENG `1110` / SIMNOW `1100` | 等于 agent 的 `--md-stream` |
| `QF_PANEL_AERON_VENUE` | agent 的 `--venue-id` | 留空收全部 |
| `QF_PANEL_INSTRUMENT_MASTER` | 合约主数据导出路径 | 到期日来源，见 `option-panel-expiry-data.md` |
| `QF_PANEL_PRODUCTS` | `ag,au,al` | 只能列 adapter 订阅过的品种 |
| `QF_PANEL_CENTER_DIR` | `/var/lib/quantlink-fin/panel-center` | 只有中枢服务用。**190 现有文件里缺这一项，部署时补上** |
| `QF_CENTRE_AERON_DIR` | `/var/lib/quantlink-fin/aeron` | 中枢帧（流 1101）的目录；面板、策略设同一个值 |
| `QF_CENTRE_SERVICE_ID` | 不设（默认 `centre-<主机名>`） | 中枢服务的名字，出现在页面“中枢服务在线 · …”和回执来源里。中枢服务经 `QF_CONTROL_PLANE_URL` 连控制面的 `/ws/centre-runtime`（本机直连，不经 nginx） |
| `QF_CENTRE_EMBEDDED_DRIVER` | `false` | 190 有媒体驱动，不内嵌 |
| `QF_STOP_FILE` | 留空 | Linux 用 SIGTERM 停 |
| `QF_PANEL_CPUS` / `QF_CENTRE_CPUS` | 可选，如 `6` / `7` | 面板 / 中枢服务各自 `taskset` 绑核 |

策略（`vol_reversion`）读中枢帧的目录是 `QF_CENTRE_AERON_DIR`，不设时用策略自己的 Aeron 目录，
190 上两者相同。

面板启停时刻不写在 `panel.env`，默认值在脚本里（§3.2）；要改就写在 cron 行前
（`QF_PANEL_DAY_START=0845` 这类 `hhmm`）。
控制面用同名变量 `QF_PANEL_DAY_START` / `QF_PANEL_NIGHT_START` 划分“本 session 成交”，改了时刻要在 `control.env` 里同步设。

### 2.2 control.env（190）

模板 `deploy/shadow/env/control.env.example`。关键项：`QF_PG_URL`（本机库
`quantlink_fin_shadow`）、`QF_HTTP_PORT=18081`、`QF_AERON_DIR=/var/lib/quantlink-fin/aeron`、
`QF_ENVIRONMENT=SHADOW`、`QF_MARKET_AUTO=false`。
`QF_BROKER_TEST_ACCOUNT` 平时不设，只在 broker 接入测试期间设，见 [broker-test.md](broker-test.md)。

---

## 3. 190：定时任务

### 3.1 三套任务，各管各的

190 上有三个系统的定时任务，**只有第一套归本仓库管**：

| 位置 | 归属 | 本仓库能不能改 |
|---|---|---|
| `/etc/cron.d/quantlink-fin` | quantlink-fin（本仓库 `deploy/cron/quantlink-fin.cron`） | 能，只改这里 |
| `/etc/cron.d/quantlink-ors`、`/etc/cron.d/quantlink-tradebot` | `/opt/quantlink` 的 ORS / TradeBot | 不能，只作对齐参照 |
| root 的 crontab | quantlink-trading（其仓库 `ops/crontab.txt`） | **不能**，且不要往里加行 |

root 的 crontab 由 quantlink-trading **整份替换**安装（`crontab ops/crontab.txt`），手工
加进去的行会在它下一次重装时被静默清掉。quantlink-fin 的任务以前就写在那里：
`/var/log/quantlink-fin/fee_refresh.log` 最后一次是 2026-11-25 15:05，
`trading_calendar_check.log` 最后一次是 2026-11-26 06:15，之后再没跑过。所以现在改为
独立文件 `/etc/cron.d/quantlink-fin`，和 `quantlink-ors` 的做法一致。

### 3.2 quantlink-fin 的任务（`/etc/cron.d/quantlink-fin`）

时区 Asia/Shanghai。文件内容以 `deploy/cron/quantlink-fin.cron` 为准，下表是它的说明：

| 时刻 | 星期 | 用户 | 任务 | 脚本 | 日志 |
|---|---|---|---|---|---|
| 06:15 | 每天 | quantlink | 交易日历检查 | `tools/trading_calendar/update_trading_days.py --check` | `trading_calendar_check.log` |
| 02:15 | 每天 | root | 数据库备份 | `tools/db/backup.sh` | `db_backup.log` |
| 15:05 | 一至五 | quantlink | 费率 / 保证金导入（日盘） | `deploy/shared/quantlink-fin-fee-refresh.sh` | `fee_refresh.log` |
| 02:35 | 二至六 | quantlink | 费率 / 保证金导入（夜盘） | 同上 | 同上 |
| 08:00 | 一至五 | quantlink | 开盘观察 2 小时 | `bin/market_watch.py 7200 60` | `market_watch.log` |
| 每 2 分钟 | 每天 | quantlink | 中枢服务与期权面板按时段启停 | `deploy/shared/option-panel-session.sh` | `option-panel-session.log`（进程日志 `centre-service.log`、`option-panel.log`） |
| 每 5 分钟 | 每天 | quantlink | 归档监控 | `tools/archive/archive_monitor.sh` | `archive_monitor.log` |
| 08:45 / 20:45 | 一至五 | quantlink | 交易日启动 CTP agent | `deploy/shared/quantlink-fin-trading-start.sh` | syslog |

最后一行在文件里是**注释掉的**：它需要启动器 `/opt/quantlink-fin/bin/start-runtime-agent`，
190 上还没有（§4.1）。

**中枢服务与期权面板的时段**（脚本默认值，与 `/etc/cron.d/quantlink-ors` 的行情接入 ORS 同起同停）：

| 时段 | 窗口 | 星期 |
|---|---|---|
| 日盘 | 08:45 起，15:10 停 | 周一至周五 |
| 夜盘 | 20:45 起，次日 02:40 停 | 周一至周五晚 |

- 时段内哪个不在就启动哪个（先中枢服务、后面板），时段外在跑就 SIGTERM（先面板、后中枢服务），
  中枢服务的关闭钩子保存中枢；30 秒不退才强杀。
- 只要面板、不要中枢服务的主机：cron 行前加 `QF_CENTRE_LAUNCHER=none`（面板会显示中枢 OFFLINE）。
- cron 每 2 分钟一次，所以实际 08:46 / 20:46 起。
- 节假日不看日历：休市日照常起，没有行情、中枢不更新，到点停。
- 暂停：建 `/opt/quantlink-fin/var/panel-keepalive.paused`，脚本什么都不做；删掉恢复。

### 3.3 安装 / 更新

```bash
# 在 190 上，仓库检出或发布包目录里
install -o root -g root -m 0755 deploy/shared/option-panel-session.sh \
  deploy/shared/quantlink-fin-fee-refresh.sh deploy/shared/quantlink-fin-trading-start.sh \
  /opt/quantlink-fin/deploy/
install -o root -g root -m 0644 deploy/cron/quantlink-fin.cron /etc/cron.d/quantlink-fin
```

cronie 会自动读取 `/etc/cron.d` 的改动，不需要重启。验收：

```bash
grep -c . /etc/cron.d/quantlink-fin
# 2 分钟后
tail -3 /var/log/quantlink-fin/option-panel-session.log
# 次日
ls -l --time-style=+%F\ %T /var/log/quantlink-fin/{trading_calendar_check,fee_refresh}.log
```

撤销：`rm /etc/cron.d/quantlink-fin`。

### 3.4 参照：190 上其他系统的时刻（2026-12-19 读到，不归本仓库管）

| 文件 | 启动 | 停止 |
|---|---|---|
| `/etc/cron.d/quantlink-ors`（行情接入 ORS） | 08:45、20:45（一至五） | 15:10（一至五）、02:40（二至六） |
| `/etc/cron.d/quantlink-tradebot` | 08:50、20:50（一至五） | 14:57（一至五）、02:27（二至六） |
| root crontab（quantlink-trading） | 夜盘会话自 2026-11-04 起注释停用 | 日盘会话 15:05 停 |

面板时段跟的是第一行。它变了，就改 `deploy/shared/option-panel-session.sh` 与
`deploy/option-panel-session.ps1` 的默认值、`tools/testing/option-panel-session-test.sh`
的边界用例和本文。

---

## 4. 190：现状与部署时要补的

2026-12-19 只读核对结果：

| 项 | 现状 | 要做的 |
|---|---|---|
| 控制面 | 在跑（`java -jar /opt/quantlink-fin/app/control-plane.jar`），手工启动 | — |
| quantlink-fin 定时任务 | **一条都没有**（`/etc/cron.d` 里没有 quantlink-fin，quantlink 用户也没有 crontab） | 按 §3.3 安装 |
| `/opt/quantlink-fin/deploy/` | 只有 `run-option-panel.sh` | 按 §3.3 拷入脚本（含 `run-centre-service.sh`） |
| `panel.env` | 没有 `QF_PANEL_CENTER_DIR`、`QF_CENTRE_AERON_DIR` | 加 `QF_PANEL_CENTER_DIR=/var/lib/quantlink-fin/panel-center`、`QF_CENTRE_AERON_DIR=/var/lib/quantlink-fin/aeron` |
| 数据库迁移 | 未核对 | 按 §8 执行 t064–t071 和 option-fill-iv |

### 4.1 CTP agent 启动器

`deploy/shared/quantlink-fin-trading-start.sh` 通过 `QF_AGENT_START_CMD` 调一个非 systemd 的
启动器，参数是 `simnow` 或 `guosheng`。190 上没有这个启动器，所以 agent 的定时启动保持
注释。提供启动器后，去掉 `deploy/cron/quantlink-fin.cron` 末尾两行的注释并重新安装。

---

## 5. pc117（Windows）

### 5.1 目录与配置

| 项 | 取值 |
|---|---|
| 仓库目录 | `D:\quantlink-fin`（下文 `<仓库目录>`） |
| 配置 | `panel.env`，中枢服务与面板共用（位置由部署者定，计划任务用 `-EnvFile` 传入） |
| 中枢状态 | `QF_PANEL_CENTER_DIR=D:/quantlink-fin/var/panel-center`（绝对路径，只有中枢服务用） |
| 中枢帧 | `QF_CENTRE_AERON_DIR=D:/quantlink-fin/var/aeron-centre`、`QF_CENTRE_EMBEDDED_DRIVER=true`（pc117 没有媒体驱动，驱动跑在中枢服务进程里，所以中枢服务先于面板启动） |
| 控制面 | 本机 `http://127.0.0.1:8080`，手工启动，常驻 |
| 数据库 | 便携 PG，数据目录在 `%LOCALAPPDATA%\Temp`（12-11 损坏过一次，不可当可靠备份） |
| 行情首屏 | Redis `10.21.77.240:9379`（`QF_REDIS_*`） |
| 行情逐笔 | 行情服务 `ws://10.21.77.240:11201`（`QF_MD_*`，账号在本机凭据文件） |
| 合约主数据 | `QF_PANEL_INSTRUMENT_MASTER=D:/quantlink-fin/var/instrument_master.csv` |
| Git Bash | 默认 `C:\Program Files\Git\bin\bash.exe`，不在时用 `-Bash` / `QF_BASH` |
| 日志 | `%LOCALAPPDATA%\quantlink-fin\centre-service.log`、`option-panel.log`、`option-panel-session.log` |
| 停止 / 暂停文件 | `<仓库目录>\var\centre.stop`、`<仓库目录>\var\panel.stop`、`<仓库目录>\var\panel-keepalive.paused` |
| 行情会话 | 中枢服务与面板各连一路 quote-center（两条会话）；模拟交易时 SimVenue 与策略再各连一路（四条） |

#### 模拟交易（`-Paper`，`volrev-paper-pc117.md`）

| 项 | 取值 |
|---|---|
| 媒体驱动 | `deploy/shared/run-aeron-driver.sh`，手工常驻，先于控制面启动；`QF_AERON_DIR=D:/quantlink-fin/var/aeron` |
| 中枢帧 | 改用独立驱动：`QF_CENTRE_AERON_DIR=$QF_AERON_DIR`、`QF_CENTRE_EMBEDDED_DRIVER=false` |
| 控制面 | 另加 `QF_AERON_ENABLED=true`、`QF_AERON_DIR`、`QF_RECON_SIMVENUE_SNAPSHOT`、`QF_RECON_SIMVENUE_HEALTH` 和两个 `--add-opens`（命令见该 runbook §4） |
| 策略 | `QF_DB_URL/USER/PASSWORD`、`QF_VOLREV_DEPLOYMENT_ID`、`QF_RUN_DIR`、`QF_RUNNER_DIR`、`QF_VOLREV_STATE_DIR` |
| SimVenue | `QF_SIM_VENUE_UNDERLYINGS`、`QF_SIM_VENUE_STATE_DIR`；撮合规则 CROSS（交叉即按订单价全部成交） |
| 库 | `seed-option-tick.sql`、`seed-chain-options.sql`、`seed-pc117-volrev-paper.sql`，每次换月重做 |
| 日志 | `%LOCALAPPDATA%\quantlink-fin\sim-venue-paper.log`、`volrev-paper.log` |
| 停止文件 | `<仓库目录>\var\sim-venue.stop`、`<仓库目录>\var\volrev.stop` |

### 5.2 计划任务

| 任务名 | 时刻 | 内容 | 来源 |
|---|---|---|---|
| `quantlink_option_panel` | 每 2 分钟 | 中枢服务与面板按时段启停，时段同 §3.2；加 `-Paper` 时还启停 SimVenue 与策略 | `deploy/option-panel-session.ps1` |
| `option_expiry_dump` | 一至五 19:15 | 导出期权到期日到 `var\instrument_master.csv` | `tools/market-data/run_expiry_dump.bat` |
| `dbtrade_email_import` | 一至五 16:15，每 5 分钟重试 2 小时 | 收 5.7 导出的交易数据 | 已有，不归本仓库 |
| `dbtrade_auto_import` | 一至五 16:15 | 同上（企微兜底） | 已有，不归本仓库 |
| `option_expiry_pull` | 一至五 17:30 | 从 5.7 拉 `instrument_master.csv` | 仅走到期日路径 B 时才建 |

注册命令：

```powershell
schtasks /create /tn quantlink_option_panel /f /sc minute /mo 2 /it /tr "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File <仓库目录>\deploy\option-panel-session.ps1 -EnvFile <panel.env 路径>"
```

```powershell
schtasks /create /tn "option_expiry_dump" /f /tr "\"D:\quantlink-fin\tools\market-data\run_expiry_dump.bat\"" /sc WEEKLY /d MON,TUE,WED,THU,FRI /st 19:15
```

`option_expiry_pull` 与两个 `dbtrade_*` 的命令见 `option-panel-expiry-data.md` §3。

---

## 6. 243（Windows）

| 项 | 取值 |
|---|---|
| 控制面 | `deploy/run-control-plane.bat`，凭据在 `%USERPROFILE%\.quantlink\control-plane.env` |
| 端口 | 调试 `18081`，生产 `18082`，两个实例必须用不同的库 |
| 计划任务 | `quantlink_control_plane`，登录时启动（`/sc ONLOGON /rl HIGHEST`） |

```powershell
schtasks /create /tn "quantlink_control_plane" /f /tr "\"<仓库目录>\deploy\run-control-plane.bat\"" /sc ONLOGON /rl HIGHEST
```

---

## 7. 5.7（不归本仓库，参照）

| 时刻 | 内容 |
|---|---|
| 一至五 16:00 | `linux_export_dbtrade.py` 导出 5 张交易表 |
| 一至五 17:00 | `export_option_expiry.py` 导出期权到期日（仅走到期日路径 B 时才加） |

用 `/home/hft/anaconda3/bin/python`，裸 `python3` 缺 psycopg2。

---

## 8. 数据库迁移（每个控制面库都要执行）

面板相关的迁移，190 本机库、pc117 便携 PG、243 的库都要执行：

| 迁移 | 内容 | 前置检查 |
|---|---|---|
| `tools/db/migrate-t064-option-panel-center.sql` | 中枢备份表 `option_panel_center_state` | — |
| `tools/db/migrate-t065-instrument-tick-required.sql` | `instruments.tick_size` 必须 > 0 | 先确认没有 tick ≤ 0 的行 |
| `tools/db/migrate-t066-trade-id-per-day.sql` | 删除全局唯一索引 `uq_trades_trade_id` | — |
| `tools/db/migrate-t067-strategy-leg-controls.sql` | 子策略控制三张表（当前值、回执状态、历史） | — |
| `tools/db/migrate-t068-option-centre-adjustments.sql` | 中枢微调三张表：指令 `option_centre_adjustments`、回执 `option_centre_adjustment_events`、实际数值 `option_centre_adjustment_values` | — |
| `tools/db/migrate-t069-audit-hash-escapes.sql` | 审计表哈希触发器：内容含引号、换行时不再报错 | 库的 `server_encoding` 应为 UTF8 |
| `tools/db/migrate-t070-strategy-chain-pnl.sql` | `strategy_leg_control_state.pnl`：策略回报的每条链当期 PnL（即时 C 与中间价两种口径） | t067 |
| `tools/db/migrate-option-fill-iv.sql` | 成交时 IV 表 `option_fill_iv`；缺这张表时成交列表和成交提醒报错 | — |
| `tools/db/migrate-t071-broker-test.sql` | broker 接入测试监控三张表 `broker_test_*`；删除旧版的 `risk_thresholds`、`risk_metric_events` | — |
| `tools/db/migrate-t072-simnow7x24.sql` | 可选 SimNow7x24 测试源：venue/account/agent/ORS/streams 及账户风险配置 | — |
| `tools/db/seed-option-tick.sql` | 每条链补一行期权的 `tick_size` | 换月后新链再跑一次 |

完整的迁移列表由 `tools/db/apply-v2-migrations.sh` 维护。

---

## 9. 端口速查

| 机器 | 端口 | 服务 |
|---|---|---|
| 190 | 18081 | 控制面 |
| 190 | 8443 | nginx 前端 |
| 190 | 8123 | ClickHouse（只监听本机） |
| pc117 | 8080 | 控制面 |
| 243 | 18081 / 18082 | 控制面（调试 / 生产） |
| 10.21.77.240 | 9379 / 11201 | Redis / 行情服务（内网） |

## 环境隔离（shadow / prod）

- `QF_DEPLOY_ENV` 必须显式为 `shadow` 或 `prod`（测试隔离运行使用 `test`，仅临时根目录与 `quantlink_fin_test_*` 数据库）；缺失或跨环境配置时所有服务与脚本 fail-closed。
- 目录根：
  - 配置/密钥/模板：`/etc/quantlink-fin/<env>/`
  - 运行数据/Aeron/健康/archive：`/var/lib/quantlink-fin/<env>/`
  - 日志：`/var/log/quantlink-fin/<env>/`
  - 程序/脚本/前端/更新包：`/opt/quantlink-fin/<env>/`
  - 备份/旧版归档：`/var/backups/quantlink-fin/<env>/`
- 数据库：PostgreSQL `quantlink_fin_<env>` + 角色 `quantlink_<env>`；ClickHouse `quantlink_fin_<env>` + 用户 `quantlink_<env>`；应用启动校验库名/账号与环境一致。
- systemd：`quantlink-fin-<env>-*.service`；cron：`/etc/cron.d/quantlink-fin-<env>`；nginx：`/etc/nginx/conf.d/quantlink-fin-<env>*.conf`。
- 190 shadow 迁移（2027-01-02）：全部旧平铺文件已移入 `shadow` 根，旧单位/nginx 配置归档到 `/var/backups/quantlink-fin/shadow/legacy-*`；旧预算/回滚备份位于 `/root/backups/env-isolation-20270102-123500/`。
- 外部 Redis 行情缓存仍为只读共享依赖，fin 不写入 Redis。
- 删除 shadow 使用 `tools/ops/delete-deployment-env.sh --env shadow --dry-run`（默认仅 shadow；prod 需要 `--force-prod` 与交互确认）；真实删除会停止 shadow 单位、删除 shadow 配置/日志/数据/程序、清理匹配的 `quantlink_fin_shadow*` 数据库与 ClickHouse 库。
- E2E：`python3 tools/testing/environment_isolation_e2e.py --env shadow`。
