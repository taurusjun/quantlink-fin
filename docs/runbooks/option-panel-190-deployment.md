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
| Aeron 流 | — | `QF_PANEL_AERON_STREAM=1001`（`AeronStreams.MARKET_DATA`） |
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
QF_PANEL_AERON_STREAM=1001
# 只收这个 venue 的行情；留空收全部。190 的 CTP 是 SIMSHENGLI 或 SIMNOW
QF_PANEL_AERON_VENUE=SIMSHENGLI

# --- 控制面：190 自己的 18081 ---
QF_CONTROL_PLANE_URL=http://127.0.0.1:18081
QF_CONTROL_PLANE_USER=
QF_CONTROL_PLANE_PASSWORD=

# --- 到期日：交易所合约主数据导出 ---
# dbtrade.tbinstrument_info 的导出（CSV 或竖线分隔）。面板从里面读 expire_date，
# 因为各交易所到期规则不同，单一日历规则只对上期所成立。
QF_PANEL_INSTRUMENT_MASTER=/var/lib/quantlink-fin/instrument_master.csv
# 该文件的生成方式见 docs/runbooks/option-panel-expiry-data.md

# --- 展示范围 ---
QF_PANEL_PRODUCTS=ag,au,al,cu,sn,ru,sc,ma,ta,sa,fg,cf,sr,i,jm,m,p,y,eg,lc
# 留空 = 每个品种自动取最近未到期的月份
QF_PANEL_MONTHS=
QF_PANEL_RATE=0.02
QF_PANEL_FEED_LOSS_MS=5000
QF_PANEL_PUBLISH_MS=1000
```

**注意**：`QF_REDIS_HOST`、`QF_MD_URL`、`QF_MD_USER`、`QF_MD_PWD` 在 190 上**不要设置**。
设置 `QF_PANEL_AERON_DIR` 后它们会被忽略，但留着容易误导运维。

---

## 3. 190 上的前置条件

### 3.1 CTP adapter 必须已在跑，并且发 `MARKET_DATA`

面板只订阅，不驱动 CTP。190 上需要有：

```text
ctp-adapter（SIMSHENGLI 或 SIMNOW）
  └─ 发布 SBE MarketDataV2 到 Aeron stream 1001（AeronStreams.MARKET_DATA）
```

启动参数里的行情流号必须与 `QF_PANEL_AERON_STREAM` 一致（默认 1001）。
检查：

```bash
# Aeron 目录里有 driver 在跑，且 1001 流有数据
ls /var/lib/quantlink-fin/aeron/*.cnc
```

SimShengli 的 CTP 配置见 `AGENTS.md`：`PRODUCTION_MODE=0`、日盘时段、
gateway 配置 `/etc/quantlink-fin/ctp/ors_server_shengli.cfg`。

### 3.2 控制面要能返回合约清单

Aeron 模式下链从 `GET /api/v1/instruments` 来。190 的
`instruments` 表**必须包含**面板要显示的品种。

**这是 190 部署最容易踩的坑**：本机验证时 `instruments` 表只有
`ag2612` / `au2612` 等几条种子数据，导致按合约主数据建链时会漏品种。
190 上线前必须确认：

```sql
-- 190 的 PG
select product, count(*) from instruments
where instrument_type = 'OPTION' group by product order by 1;
```

每个要显示的品种都应有期权行。若没有，需要先同步合约主数据
（`dbtrade.tbinstrument_info` 或 CTP `ReqQryInstrument` 的落库任务）。

### 3.3 交易日历

`/api/v1/calendar/month` 和 `/api/v1/calendar/session-clock` 决定期权到期日与
交易时段。190 的 `trading_days.txt` 需覆盖到 2027 年（面板会算 `2701`/`2702` 的到期日）。

---

## 4. 启动顺序

```bash
# 1. 控制面（18081）
systemctl is-active 18081  # 不适用（190 禁用 systemd），按 190 现有方式确认
curl -s http://127.0.0.1:18081/api/v1/health

# 2. ctp-adapter（已有，确认在跑且有 1001 流）

# 3. 面板进程
deploy/run-option-panel.sh /etc/quantlink-fin/panel.env

# 4. 自查
QF_PANEL_URL=http://127.0.0.1:18081 QF_PANEL_USER=... QF_PANEL_PASSWORD=... \
  python tools/market-data/option_panel_check.py
```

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
# 停面板（按 190 的进程管理方式）
pkill -f OptionPanelMain
```

不影响 CTP 交易链路，也不改动控制面数据（`option_panel_state` 表可留可删）。
