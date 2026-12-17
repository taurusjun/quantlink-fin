# 期权到期日数据：来源与定时任务

面板需要每个品种每个月份的**期权到期日**。各交易所规则完全不同，用日历推算会错：
实测 SHFE 规则把郑商所 2701 算晚 2 周、大商所算晚 9 天，还把已到期的 `lc2701` 当成有效月份。

本文给出两条数据路径和各自的定时任务配置。

---

## 1. 三条路径对比

| | **A. Wind 表经 MCP（推荐）** | B. Wind 表直连数据库 | C. tbinstrument_info（dbtrade） |
|---|---|---|---|
| 数据落点 | RDS `wind_option_description` | 同上 | 内网 `dbtrade.tbinstrument_info` |
| 访问方式 | **MCP `run_readonly_sql`** | 直连 PG | 内网 PG |
| 要新申请账号 | **不要**（复用 `~/.quantlink` 里的 MCP 凭据） | 要一个 RDS 只读账号 | 要（且只能从 5.7 连） |
| 已自动同步？ | **是，每工作日 19:03** | 是 | 否，手工导出 |
| 新增定时任务 | **1 个**（pc117 导出 CSV） | 1 个 | **2 个**（5.7 导出 + pc117 导入） |
| 依赖 5.7 | 否 | 否 | **是** |
| 要改别的仓库 | 否 | 否 | 是（两处脚本） |
| 覆盖品种 | 73 | 73 | 全市场 |

> **2026‑12‑17 更新：中枢需要期权最小变动价位 `price_tick`。** Wind 三张期权表
> （`wind_option_contract_spec / _description / _eod`）都没有 tick 字段（研究仓
> `backtest/data.py` 已核实），只有 C 路径 `tbinstrument_info` 有。A 路径只能给
> 到期日，用它时中枢全部是 UNSUPPORTED。

**结论（仅到期日）：走 A。** 不需要任何新账号：MCP 凭据已经在 `~/.quantlink/credentials.env` 里，
而且 MCP 服务端本身就把调用限制成只读 SQL + 表白名单。

---

## 2. 路径 A：Wind → CSV（推荐）

### 2.1 数据来源已存在

`wind_option_description` 由 `server243_sync_wind_amc.py` 在 **pc117** 上通过
AMC DataGate API 同步（不经 5.7、不经 dbtrade）。`wind_sync_log` 的实测记录：

| 表 | 行数 | 时间 | 状态 |
|---|---:|---|---|
| `ChinaOptionDescription` → `wind_option_description` | 217,100 | 2026-12-09 19:03:20 | ok |
| `CFuturesDescription_LTD` → `wind_futures_contract_ltd` | 9,375 | 2026-12-09 19:00:25 | ok |

即**每个工作日 19:00–19:03 自动更新**，无需新增同步任务。

### 2.2 只需要加一个导出步骤

脚本：`tools/market-data/dump_option_expiry.py`

它把 `wind_option_description` 的 `product + month → last_trade_date` 压成面板
直接读的两列 CSV（约 3,000 行、80KB）：

```csv
instrument_id,expire_date,product_id
AG2701,2026-12-25,AG
MA2701,2026-12-11,MA
lc2702,2027-01-08,lc
```

**为什么必须排除 `MS` 组合**：郑商所在同一个月下面，除了标准期权，还挂着
**组合/系列合约**（`CF701MSC13600`，`option_sccode` 是 `CFO701MS.CZC`），
它的到期日**比标准期权早整一个月**：

| 品种月份 | 组合（`MS`） | 标准期权 |
|---|---|---|
| CF 202701 | 2026-11-11 | **2026-12-11** |
| CF 202703 | 2027-01-13 | **2027-02-11** |
| OI / RM 202701 | 2026-11-11 | **2026-12-11** |
| SR 全部月份 | 都早一个月 | |

只有 **CF / OI / RM / SR 四个品种**有这种情况，共 652 个组合合约。其余交易所
（SHFE / INE / DCE / GFEX / CFFEX）的期权代码中间没有这个 `MS` 段。

面板的正则本来就匹配不到组合代码（`CF701MSC13600` 在月份和 C/P 之间有 `MS`），
所以面板展示的只会是标准期权——到期日也必须取标准期权的。

**不能用 min/max 来代替过滤**。取 `min` 会落到组合上；取 `max` 只是碰巧对，
因为组合总是较早的那个。这是巧合不是规则，所以脚本里是显式过滤：

```sql
AND option_code !~* '[0-9]+MS[CP][0-9]'
```

数据仓库里**没有**能区分它们的标记字段（组合行的 `product_class`、`options_type`
和标准期权完全相同），只有代码形状能分辨。

### 2.3 凭据：用已有的 MCP，不新开账号

脚本有两条取数通道，按环境变量自动选择：

| 通道 | 需要的变量 | 说明 |
|---|---|---|
| **A. MCP over HTTP**（首选） | `QUANTLINK_MCP_URL`、`QUANTLINK_MCP_BASIC` | **已在 `~/.quantlink/credentials.env` 里，无需新账号** |
| B. 直连数据库 | `QF_INSTRUMENT_DB_URL`、`_USER`、`_PASSWORD` | 需要时再申请只读账号 |

`QUANTLINK_MCP_BASIC` 是**已经 base64 编码**的 `user:pass`，直接放进
`Authorization: Basic` 头即可，不要二次编码。

MCP 通道的实测流程（脚本内部完成，这里供排查参考）：

```text
POST <QUANTLINK_MCP_URL>
  1. initialize                    → 响应头 mcp-session-id
  2. notifications/initialized      （无响应体）
  3. tools/call run_readonly_sql    → JSON，含 total 与 rows
```

**MCP 服务端会给每条查询自动加 `LIMIT 1000`。** 脚本因此把窗口限制在 180 天
（775 行），并在返回行数触顶时**报错而不是写出被截断的文件**。

```bash
# 凭据从 ~/.quantlink/credentials.env 载入后直接跑
set -a; source ~/.quantlink/credentials.env; set +a
python tools/market-data/dump_option_expiry.py --out /var/lib/quantlink-fin/instrument_master.csv
```

`quantlink-fin` 仓库里**没有任何凭据值**，只有变量名。**不要把值写进仓库。**

### 2.4 定时任务（pc117，Windows 任务计划程序）

排在 Wind 同步（19:03）之后，留足余量：

```bat
schtasks /create /tn "option_expiry_dump" /f ^
  /tr "\"D:\quantlink-fin\tools\market-data\run_expiry_dump.bat\"" ^
  /sc WEEKLY /d MON,TUE,WED,THU,FRI /st 19:15
```

包装脚本 `tools/market-data/run_expiry_dump.bat` 自己从
`~/.quantlink/credentials.env` 读凭据，所以计划任务里不出现任何密钥。

先手动验证一次：

```bat
set QF_PANEL_INSTRUMENT_MASTER=D:\quantlink-fin\var\instrument_master.csv
tools\market-data\run_expiry_dump.bat
rem 期望输出：wrote 775 expiry rows for 73 products to ...
```


### 2.5 面板配置

```bash
QF_PANEL_INSTRUMENT_MASTER=D:/quantlink-fin/var/instrument_master.csv
```

面板启动日志会打印：

```
[panel] instrument master D:/.../instrument_master.csv covers 73 products
```

---

## 3. 路径 B：tbinstrument_info（若要走这条）

### 3.1 为什么需要两处定时任务

`dbtrade` 在 `10.192.113.140:5435`，**只有 5.7（`hft@10.193.47.96`）能连**。
所以必须：5.7 出数据 → pc117 收数据并落 RDS。现有 dbtrade 交易数据就是这么跑的。

### 3.2 现有的两处调度（供参照）

**5.7 crontab（16:00）**

```cron
0 16 * * 1-5 /home/hft/anaconda3/bin/python /home/hft/code/tools/database/linux_export_dbtrade.py >> /home/hft/logs/export_dbtrade.log 2>&1
```

它导出 5 张表：`tborder / tbtrade / tbtrade_eod / tbposition / tbposition_sum_eod`，
**不含 `tbinstrument_info`**。

**pc117 计划任务（16:15）**

```bat
schtasks /create /tn "dbtrade_email_import" /f ^
  /tr "\"%PYTHON%\" -u \"%WORKDIR%\tools\database\pc117_email_receive_dbtrade.py\" --days 3" ^
  /sc WEEKLY /d MON,TUE,WED,THU,FRI /st 16:15 /ri 5 /du 02:00
```

另有 `dbtrade_auto_import`（企微兜底，同样 16:15）。

### 3.3 要在 5.7 上加导出，具体怎么做

**第一步：在 5.7 上放导出脚本**

```bash
# /home/hft/code/tools/database/export_option_expiry.py
# 连接 dbtrade，只导「产品+月份 → 到期日」这一张很小的表
import csv, sys, psycopg2
conn = psycopg2.connect(host="10.192.113.140", port=5435, dbname="dbtrade",
                        user="trader", password="<从凭据文件读>")
cur = conn.cursor()
cur.execute("""
    select instrument_id, expire_date, product_id, price_tick
    from tbinstrument_info
    where trading_day = (select max(trading_day) from tbinstrument_info)
      and expire_date is not null
      and (product_class = '2' or options_type in ('1','2'))
      -- 必须排除郑商所的 MS 组合合约：它比标准期权早整一个月到期，
      -- 且 product_class / options_type 与标准期权完全相同，只有代码形状能分辨
      and instrument_id !~* '[0-9]+MS[CP][0-9]'
""")
w = csv.writer(sys.stdout)
w.writerow(["instrument_id", "expire_date", "product_id", "price_tick"])
for row in cur.fetchall():
    w.writerow([row[0], row[1].isoformat(), row[2], row[3]])
```

**第二步：加 crontab 条目**

```cron
# 17:00，在 linux_export_dbtrade（16:00）之后
0 17 * * 1-5 /home/hft/anaconda3/bin/python /home/hft/code/tools/database/export_option_expiry.py > /home/hft/data/share/instrument_master.csv 2>> /home/hft/logs/export_option_expiry.log
```

注意用 `/home/hft/anaconda3/bin/python`（裸 `python3` 缺 psycopg2，这是 5.7 上踩过的坑）。

**第三步：pc117 定时拉取**

```bat
schtasks /create /tn "option_expiry_pull" /f ^
  /tr "scp hft@10.193.47.96:/home/hft/data/share/instrument_master.csv D:\quantlink-fin\var\instrument_master.csv" ^
  /sc WEEKLY /d MON,TUE,WED,THU,FRI /st 17:30
```

需要 pc117 → 5.7 的免密 ssh-key（已有，见 `download_dominant.sh`）。

### 3.4 这条路的代价

- 2 个定时任务、2 台机器
- 5.7 的 cron 历史上出过事（`docs/data_source_inventory.md` 记录 0811/0903 两次断链根因在 5.7 cron）
- `expire_date` 是**导出那一刻**的快照；新挂月份要等下次导出

---

## 4. 面板侧的兜底

`QF_PANEL_INSTRUMENT_MASTER` 未配置或文件读不到时，面板**仍能启动**，
到期日回退到 SHFE 日历规则（对上期所正确，对其他交易所偏晚）：

```
[panel] instrument master unreadable (...); expiry falls back to the calendar rule
```

这是有意的：宁可日期略偏也不要空白页面。但非 SHFE 品种的日期会不准，
所以这个配置**在生产上必须提供**。

另有一层兜底：链选择时会跳过「行情落后同产品最新月份超过 1 天」的月份，
所以即使到期日偏晚，也不会长期展示一个已经停摆的合约（`lc2701` 就是被这层挡住的）。

---

## 5. 验证

```bash
# 导出并核对关键合约
python tools/market-data/dump_option_expiry.py --out /tmp/m.csv
grep -E "^(AG2701|AU2701|LC2702|MA2701|CF2701)," /tmp/m.csv
# 期望：
#   AG2701,2026-12-25
#   AU2701,2026-12-25
#   LC2702,2027-01-08
#   MA2701,2026-12-11
#   CF2701,2026-12-11   ← 不是 2026-11-11（那是 MS 组合合约）
#   CF2703,2027-02-11   ← 不是 2027-01-13（同样是组合）
```

面板启动后核对日志里的到期日：

```bash
grep "chain " /var/log/quantlink-fin/option-panel.log | head -20
```

用 Wind 导出与 `tbinstrument_info` 两条路径跑同一批品种，到期日逐条一致
（2026-12-10 实测 20 品种全部相同）。
