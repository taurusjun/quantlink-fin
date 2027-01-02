# 交接：在 243 上接手，部署到 190 继续开发

本文给 **server243 上的 agent**。你通过 243 的 shell（或 RDP）操作 190，
把期权行情面板部署到 190 并继续开发。写作日期 2026-12-14。

---

## 0. 先读这一节：代码在哪、怎么拿

- 仓库：`https://gitee.com/yu0921ying_admin/quantlink-fin`，分支 **`feat/option-quote-panel`**。
- 243 上有一份 Gitea 镜像（`http://58.211.240.243:3000/admin/quantlink-trade-system.git`
  是另一个仓库；本仓库直接从 Gitee 拉，或用你在 243 上已有的 clone）。
- 拉代码后**不要改分支名**；提交前先 `git status` 确认没有把 190 上的本地配置带进来。

构建需要 **JDK 25**（根 `build.gradle.kts` 的 toolchain）。前端需要 Node 20+。
如果 243 上没有这些工具链，见 §3.2 的替代方案（用 pc117 打包好的 release 包）。

---

## 1. 现在做到哪了（pc117 已验证）

| 能力 | 状态 |
|---|---|
| 期权链快照（Redis 首屏 + 行情服务逐笔） | 完成，实盘 ag/au/al 2702 验证 |
| IV 反解、按需重算（期货动整链、期权动单张） | 完成 |
| 即时C 曲线：SVI 骨架 + C² 样条残差 + Durrleman 收缩 | 完成，黄金样本 12 帧逐点 <0.005 vol |
| `frame_normal` 闸门（流动性点/左右翼/平值/价差中位，按 √τ 缩放） | 完成 |
| 面板发布 `fit` 块（曲线 + 闸门计数 + α） | 完成 |
| 前端叠加即时C、状态 chip、被拦只画骨架 | 完成，Playwright 36 项通过 |
| Aeron 行情模式（190 用这个） | 代码完成，本机用 media driver + 回放冒烟通过 |
| **中枢（EMA）曲线 + 带宽 θ_c** | 已按研究仓 m17 实现，见 `docs/architecture/31-报价中枢与带宽.md` |
| 按品种标定闸门常数 | **未做**，需研究侧确认口径 |
| 190 实机部署 | **未做**（pc117 到 190 的 SSH 被 fail2ban 拦） |

---

## 2. 不可违反的约束（P0，来自 AGENTS.md）

1. **不留兼容代码**：契约变了就同时改生产端/消费端/schema/测试，删掉旧路径。
2. **管理面不计算**：控制面只存、转发、查历史；所有 PnL/IV/曲线来自运行侧或定时任务。
3. **禁用 systemd**：常驻用 cron + 脚本。
4. **1 账号 = 1 agent = 1 ORS**：不要在 190 上用同一个 CTP 账号起第二个 `qf-ctp-aeron`，
   交易登录会互踢。
5. **仓库不放密钥**：凭据只进 `/etc/quantlink-fin/secrets`（加密库）或主机本地 env。
6. **不要改 `frame_normal` 的常数**（50bp/35bp、≥10 点等）：它们与研究仓的报告逐帧对齐，
   改动会让口径失配。需要改先拿到研究侧结论。

---

## 3. 243 上的准备

### 3.1 工具链（首选）

```bash
# 在 243 的 shell（Git Bash / WSL）里
java -version        # 需要 25；只有 21 时见 §9.1
node -v              # 需要 20+
git clone https://gitee.com/yu0921ying_admin/quantlink-fin.git
cd quantlink-fin && git checkout feat/option-quote-panel
```

### 3.2 没有工具链时

pc117 上已经有打包好的 release：

```
D:\quantlink-fin\var\release\quantlink-panel-<version>.tar.gz   （约 41MB）
```

包里是控制面 jar、runner 分发包、`web/dist`、启动/保活脚本、env 模板、nginx 配置、
部署文档。传到 243 再传到 190 即可，190 上不需要 JDK 之外的构建工具。

### 3.3 243 → 190 的连通性（先验证再动手）

```bash
ssh -o ConnectTimeout=8 root@101.43.54.190 'hostname; uptime'
curl -sk -o /dev/null -w '%{http_code}\n' https://101.43.54.190:8443/health
```

第一条不通就停，先解决 243 → 190 的登录（key/密码/防火墙）。

---

## 4. 在 190 上部署（按顺序，每步都有验收）

> 下面命令都在 **190** 上执行。`ADAPTER_STREAM` 按 190 实际：SIMGUOSHENG `1110`，
> SIMNOW `1100`；`ADAPTER_VENUE` 对应 `SIMGUOSHENG` / `SIMNOW`。

### 4.1 清点现状（不要跳过）

```bash
java -version
pg_isready || true
ls /var/lib/quantlink-fin/aeron/*.cnc 2>/dev/null
pgrep -af qf-ctp-aeron | head -3
nginx -t
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:18081/api/v1/health
```

期望：JDK 21/25 存在；Aeron 目录有 `.cnc`；adapter 在跑；nginx 正常；
控制面若已在跑会返回 200（没有也没关系，下面会起）。

### 4.2 数据库

```bash
# 190 的库名按现状；这里假设 quantlink_fin_shadow
psql "$QF_PG_URL" -c "select chain_id from option_panel_state limit 3;"
```

如果表不存在，按顺序应用：

```bash
for f in tools/db/schema-shadow.sql tools/db/migrate-*.sql tools/db/schema-indicator-v2.sql; do
  psql "$QF_PG_URL" -v ON_ERROR_STOP=0 -f "$f" || true
done
```

> 个别历史迁移（`t029-ors-lifecycle`、`t041`、`t044`、`t059`）在空库上会失败，
> 与面板无关，允许失败。最后必须存在 `option_panel_state` 与 `instruments`。
>
> 登录账号：完整 `tests/seed/shadow-seed.sql` 在 `migrate-t051` 之后会因
> `orders.book_id` 非空失败，只需要 `users` 三行（`test_admin/test_trader/test_risk`）。

### 4.3 控制面

```bash
# /etc/quantlink-fin/control.env（0640）
QF_PG_URL=jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow
QF_PG_USER=...
QF_PG_PASSWORD=...
QF_HTTP_PORT=18081
QF_MARKET_AUTO=false
QF_AERON_ENABLED=false

nohup java -jar /opt/quantlink-fin/lib/control-plane-*.jar > /var/log/quantlink-fin/control-plane.log 2>&1 &
curl -s http://127.0.0.1:18081/api/v1/health
```

常驻：cron 每 2 分钟检查端口/进程，不存活则拉起（脚本自己 source env）。

### 4.4 面板（Aeron 模式）

```bash
# /etc/quantlink-fin/panel.env（0640）——不要写 QF_REDIS_HOST / QF_MD_*
QF_PANEL_AERON_DIR=/var/lib/quantlink-fin/aeron
QF_PANEL_AERON_CHANNEL=aeron:ipc
QF_PANEL_AERON_STREAM=1110            # 必须等于 adapter 的 --md-stream
QF_PANEL_AERON_VENUE=SIMGUOSHENG       # 必须等于 adapter 的 --venue-id
QF_CONTROL_PLANE_URL=http://127.0.0.1:18081
QF_CONTROL_PLANE_USER=...
QF_CONTROL_PLANE_PASSWORD=...
QF_PANEL_PRODUCTS=ag,au               # 只能列 adapter 真正订阅过的品种
QF_PANEL_INSTRUMENT_MASTER=/var/lib/quantlink-fin/instrument_master.csv
QF_PANEL_RATE=0
QF_PANEL_PUBLISH_MS=1000
QF_PANEL_FIT_MS=3000

QF_PANEL_LIBS=/opt/quantlink-fin/runtime-runner/lib/* \
  /opt/quantlink-fin/deploy/run-option-panel.sh /etc/quantlink-fin/panel.env
```

验收日志：

```
[panel] instrument master ... covers N products
[panel] chain ag2702 options 314 expiry ... phases 7 (instrument master)
```

出现 `no chain in the instrument master` 表示 §4.5/§4.6 没做完。

### 4.5 合约主数据（Aeron 模式的关键前置）

`chainsFromMaster` 从控制面 `GET /api/v1/instruments` 建链，必须包含目标月份的
**期货 + 全部期权**，期权要有 `strike`。检查：

```bash
psql "$QF_PG_URL" -c "select product, count(*) from instruments
  where instrument_type='OPTION' group by 1 order by 1;"
```

没有就先导入（这是目前**唯一需要人工/脚本补**的一步，见 §8 待办）。

### 4.6 adapter 订阅（另一个关键前置）

`qf-ctp-aeron` 只订阅 `--instrument` 里列出的合约。当前 agent 只订了
`au2612 ag2612` 期货。要显示某个品种月份，必须把期货和该月全部期权加进去，
例如：

```
--instrument ag2702 --instrument ag2702C10400 --instrument ag2702P10400 ...
```

换月时把旧月去掉。**修改前先备份 agent 启动脚本**；adapter 重启会短暂断行情。

### 4.7 前端

```bash
mkdir -p /opt/quantlink-fin/web
# release 包里的 web/ 或本机构建的 web/dist 内容
rsync -a web/ /opt/quantlink-fin/web/
cp deploy/nginx-quantlink-fin.conf /etc/nginx/conf.d/quantlink-fin.conf
nginx -t && nginx -s reload
```

验收：`curl -sk https://127.0.0.1:8443/ | head -3` 返回 index.html。

### 4.8 定时任务（含面板按交易时段启停）

装 `deploy/cron/quantlink-fin.cron` 到 `/etc/cron.d/quantlink-fin`，**不要写进 root 的
crontab**（归 quantlink-trading，整份替换安装）。步骤与验收见 `deployment-config.md` §3.3。

---

## 5. 成功判据（全部满足才算部署完成）

1. `option_panel_state` 每个品种一行，`received_at` 每秒刷新；
2. 面板日志的 `options` 数与该月合约数一致（不是 0）；
3. `GET /api/v1/option-panel/<chain>` 的 `fit.atMs` 在推进；
4. 浏览器打开 `https://190:8443/option-panel/<chain>`：
   有散点、有曲线、chip 显示「即时C · 全额残差」或「流动性不足 · 仅骨架」；
5. `QF_PANEL_URL=... python tools/market-data/option_panel_check.py` 无告警级问题。

---

## 6. 已知坑（按踩到的概率排序）

1. **流号/venue 不一致** → 面板收不到任何行情，日志无报错。必须与 adapter 参数一致。
2. **instruments 表没有期权** → `no chain in the instrument master`。
3. **adapter 没订期权** → 链建出来但 0 张报价。
4. **JDK 版本**：190 若只有 21，装 25；或把 toolchain 降到 21（代码只用到 21 的特性）。
5. **同名 chain 互相覆盖**：如果 243/pc117 也起面板并指向同一个控制面，同名 `chain_id`
   每秒互相覆盖。一次只运行一个面板。
6. **`/ws/market` 是全局总线**（含订单/持仓事件），公网开放前必须先拆出只推
   `option_panel` 的端点；当前只允许 243/pc117 访问 8443。
7. **账号互踢**：不要用某个账号在 190 之外再起一个 `qf-ctp-aeron`。

---

## 7. 回滚

- 面板/控制面：停进程即可，它们不写业务表（只写 `option_panel_state` 快照）；
- 前端：保留上一版 `web/` 目录，`rsync` 回去后 reload nginx；
- 数据库：迁移是增量的，回滚只需不回退代码；`option_panel_state` 可随时清空。

---

## 8. 接下来要开发什么（在 190 部署跑通之后）

1. **中枢（EMA）与带宽**：已按 m17 实现（`docs/architecture/31-报价中枢与带宽.md`），
   状态落在 `QF_PANEL_CENTER_DIR` 下的 `center-<chain>.json`，重启续算。剩下的是
   部署：190 上给该目录持久路径，常驻运行满 4 个交易日后状态变为 READY。
2. **按品种标定闸门**：实盘已证明 AG 的价差中位 65–73bp，按 al 母版（29bp）永远被拦。
   研究侧确认口径后再改常数，改完要同步黄金样本与文档。
3. **期权合约导入工具**：从 `var/instrument_master.csv` 生成
   `POST /api/v1/instruments` 的负载（见 §4.5）。
4. **`/ws` 面板专用端点**：公网部署前的硬阻塞。

---

## 9. 附：迁移细节

### 9.1 JDK 21 回退

根 `build.gradle.kts` 的 `languageVersion = 25`。代码里最高只用 Java 21 特性
（record、模式匹配 switch、`Thread.ofPlatform`），把 toolchain 改成 21 后
应可编译，但**需要在 243/190 上实际编译验证一次**，我没有跑过。

### 9.2 产物打包（pc117 侧）

```bash
tools/packaging/package-option-panel.sh          # 输出 var/release/quantlink-panel-<version>.tar.gz
tools/packaging/package-option-panel.sh --skip-build   # 只重新打包
```

### 9.3 关键文件索引

| 内容 | 路径 |
|---|---|
| 拟合引擎 | `backend/runtime/src/main/java/com/quantlink/fin/runtime/panel/fit/` |
| 面板进程 | `backend/runtime-runner/src/main/java/com/quantlink/fin/runner/panel/` |
| 控制面 | `backend/control-plane/.../api/OptionPanelController.java` |
| 前端 | `web/src/option-panel/` |
| 算法口径 | `docs/architecture/30-即时C曲线拟合.md` |
| 190 部署 | `docs/runbooks/option-panel-190-deployment.md` |
| 回放/黄金样本 | `tools/market-data/{export_panel_replay,gen_instant_c_golden}.py` |
