# 期权行情面板：环境配置与部署

本文记录期权行情面板（T-063）在三处环境里的实际配置：本机开发机、当前测试库、
190 服务器。最后一节回答「能否只把前端放到 190 上、公网按域名访问」。

面板的代码与数据契约见 `docs/architecture/29-实时期权行情面板与异步曲面设计.md`，
本文只讲环境怎么配、部署在哪里、缺什么。

> 升级到带报价中枢的版本（迁移 t064/t065、期权 tick、中枢状态目录）的逐步操作见
> `docs/runbooks/option-panel-pc117-deployment.md`。

---

## 1. 组件与依赖关系

```text
本机 pc117 (10.21.79.117)
├── 报价缓存 Redis        10.21.77.240:9379        首屏快照（只读）
├── 行情服务 WebSocket    ws://10.21.77.240:11201   逐笔推送
├── OptionPanelMain      运行侧进程：算价格与 IV，发布快照
└── 控制面 :8080          存快照、转发 /ws/market、提供首屏查询
        └── PostgreSQL   127.0.0.1:55432/quantlink_fin_shadow（测试库）
```

面板需要三个外部依赖，缺一个都跑不起来：

| 依赖 | 用途 | 缺失时 |
|---|---|---|
| 报价缓存 | 启动首屏（全链快照） | 进程拒绝启动 |
| 行情服务 | 持续更新 | 进程拒绝启动 |
| 控制面 | 交易日历、交易时段、发布快照 | 起不来 |

行情源与数据库无关：**报价缓存和行情服务都在 `10.21.77.240`，不在 190，也不在数据库里**。

---

## 2. 本机 pc117 的行情配置

行情源只通过环境变量配置，仓库里不存主机名与凭据。

| 变量 | 本机取值 | 说明 |
|---|---|---|
| `QF_REDIS_HOST` | `10.21.77.240` | 报价缓存 |
| `QF_REDIS_PORT` | `9379` | |
| `QF_REDIS_TIMEOUT_MS` | `5000` | |
| `QF_MD_URL` | `ws://10.21.77.240:11201` | 行情服务 |
| `QF_MD_USER` | （凭据，不写文档） | |
| `QF_MD_PWD` | （凭据，不写文档） | |
| `QF_PANEL_PRODUCTS` | `ag,au,al` | 品种；取各自最近未到期月份 |
| `QF_PANEL_RATE` | `0` | IV 反解的无风险利率；期货期权按远期定价，与报价引擎一致取 0 |
| `QF_PANEL_FEED_LOSS_MS` | `5000` | 期货断流告警阈值 |
| `QF_PANEL_PUBLISH_MS` | `1000` | 每链发布间隔 |
| `QF_PANEL_FIT_MS` | `3000` | 单条链的最小拟合间隔；行情没变的链不重算 |

凭据放在 `/etc/quantlink-fin/panel.env`（`root:quantlink 0640`），模板见 `deploy/shadow/env/panel.env.example`。

实测连通性（2026-12-08）：本机到 `10.21.77.240` 两个端口都直连可用，
`SCAN ag*` 约 205ms、`MGET` 239 个合约约 3ms。

---

## 3. 当前测试数据库

本机验证用的是**便携 PostgreSQL，不是 190**。它和 190 的库**没有任何同步关系**：
两边是独立环境，面板只是把快照发布到 `QF_CONTROL_PLANE_URL` 指向的那一个控制面。
快照每秒被覆盖、没有历史价值，所以也没有“同步”的必要——本机库随时可以丢弃重建。

| 项 | 值 |
|---|---|
| 二进制 | `%LOCALAPPDATA%/Temp/qf-pg`（PostgreSQL 16） |
| 端口 | `55432`，仅 `127.0.0.1` |
| 数据库 | `quantlink_fin_shadow`（全量迁移；`qf_panel_e2e` 仍在，但缺 `indicator_lease` 等表，控制面后台任务会持续报错，不要用） |
| 用户 | `postgres`，本地 trust，无密码 |
| JDBC | `jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow` |

建库与迁移：

```bash
J=$(find ~/.gradle/caches -name 'postgresql-42.7.4.jar' | head -1)
URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow
java tools/db/RunSql.java "$J" jdbc:postgresql://127.0.0.1:55432/postgres postgres - \
java tools/db/RunSql.java "$J" "$URL" postgres - tools/db/schema-shadow.sql
java tools/db/RunSql.java "$J" "$URL" postgres - \
  tests/seed/shadow-seed.sql \
  tools/db/migrate-t046-strategy-center-v2-safe.sql \
  tools/db/migrate-t050-trade-dlq.sql \
  tools/db/migrate-t051-book-id-unify.sql \
  tools/db/migrate-t053-position-ledger.sql \
  tools/db/migrate-t063-option-panel.sql
```

> 2026-12-14 重建了便携集群：旧数据目录在 12-11 关机时损坏（`global/6100` 缺失），
> 目录保留为 `%LOCALAPPDATA%\Temp\qf-pg\data.broken-20261214`。新的
> `quantlink_fin_shadow` 是全新库，`schema-shadow.sql` 可以整份重放。
> `qf_panel_e2e` 是重建前建的，迁移不全，已弃用。

> 完整 `shadow-seed.sql` 在 `migrate-t051-book-id-unify` 之后会因
> `orders.book_id` 非空约束失败；本机只需要登录账号，所以只单独插了 `users`
> 三行（`test_admin/test_trader/test_risk`），其余种子数据不需要。

控制面启动（连测试库）：

```bash
QF_PG_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow \
QF_PG_USER=postgres QF_PG_PASSWORD="" QF_HTTP_PORT=8080 QF_MARKET_AUTO=false \
  java -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar
```

面板表只有一张：`option_panel_state`（`chain_id` 主键，`snapshot JSONB` 原样存运行侧 JSON）。

---

## 4. 190 服务器现状（阻塞）

190（`101.43.54.190`）本应是生产环境，**当前不可用于面板**，三处阻塞：

| 项 | 实测（2026-12-08） | 结论 |
|---|---|---|
| 控制面后端 `:18081` | TCP 超时丢弃 | 进程未运行；nginx `8443` 反代过去是 502 |
| PostgreSQL `:5432` | TCP 超时丢弃 | 与「无监听端口」表现一致 → 安全组未放行，包到不了数据库 |
| SSH `:22` | TCP 能建连，10s 内不发 banner | fail2ban/IPS 拦截了本机出口 IP |
| 前端 `:8080` / `:8443` | 200 / 200 | nginx 正常，但 API 502 |

判定依据：如果是数据库没监听，主机会立刻回 RST（拒绝）；实测是**静默丢弃**，
和访问一个根本不存在的端口（如 `12345`）表现完全相同。所以：

- **改 `postgresql.conf` 无效**，得先在云安全组放行；
- **不要在公网放行 5432**，应当走 SSH 隧道；
- SSH 被拦截是 `fail2ban` 的行为，需要在 **190 服务器上**解封（不是数据库操作）。

190 侧待办（需要运维或有 190 登录权限的人执行）：

1. 在 190 上解封本机 IP：`fail2ban-client set <jail> unbanip 10.21.79.117`（jail 名按 190 实际配置）
2. 启动控制面，恢复 `127.0.0.1:18081`
3. 在 190 的 Postgres 建库并应用迁移（含 `migrate-t063-option-panel.sql`）
4. 不要对公网开放 5432；本机通过 `ssh -L 55432:127.0.0.1:5432 root@101.43.54.190` 访问

---

## 5. 前端能否只放到 190、公网按域名访问？

> **190 的完整部署配置见 `docs/runbooks/option-panel-190-deployment.md`。**
> 190 连不到本机行情源，必须改用 190 自己的 CTP adapter 经 Aeron 供数；
> 那一份文档列出了每一项要替换的配置。本节只讨论前端上公网的结构性约束。

**可以，而且这正是现有架构的设计。** 但必须满足两个前提，且有一个必须解决的点。

### 5.1 为什么可行

面板的前端是纯展示层：它只做三件事——读首屏快照、订阅 `/ws/market`、渲染。
**所有价格和 IV 都由运行侧算好**，前端拿到的 JSON 里直接就是 `bidVol`/`askVol`，
页面不做任何金融计算（这一点在 `docs/architecture/29-...md` §7 有明确约束，
也符合 P0「管理面不计算」）。

所以把 `web/dist` 静态文件放到 190 的 nginx 下，完全符合架构。

### 5.2 前提一：190 上的控制面必须活着

前端要调 `GET /api/v1/option-panel[/{chainId}]` 和 `/ws/market`，都反代到
`127.0.0.1:18081`。现在 18081 是停的，所以 `8443/api/...` 全部 502。
**只搬前端、不恢复控制面，页面打开就是白屏加报错。**

### 5.3 前提二：控制面本身要有数据

控制面只是存储和转发，数据得有人 POST 进去：

```text
OptionPanelMain（运行侧）--POST--> 控制面 --> 存表 --> /ws/market --> 浏览器
```

这意味着：**运行侧进程必须能拿到行情**。本机用的是内网 `10.21.77.240`，
190 连不到它；**190 已改为读本地 `ctp-adapter` 的 Aeron 流**（见
`option-panel-190-deployment.md` §2），所以 190 不需要访问 `10.21.77.240`，
也不必让 pc117 远程 POST 快照。

这条链路可行，但要确认两件事：

| 检查项 | 怎么查 |
|---|---|
| 190 能否访问 `10.21.77.240:9379` 和 `:11201` | 在 190 上 `telnet 10.21.77.240 9379` |
| 本机能否 POST 到 190 的控制面 | 需要 190 控制面先起来，且 API 端口对 10.21.79.117 可达 |

如果两样都不成立（190 连不到行情源、本机也连不到 190 的 API），
那这套「前端在 190」的方案跑不通，只能把前端和运行侧都放在能访问行情源的内网机器上。

### 5.4 一个必须解决的点：公网暴露行情数据

把面板放到公网域名下，等于**把实时期权报价和 IV 暴露到互联网**。上线前需要确认：

- 是否允许行情数据出公网（这通常是数据合规问题，不只是技术问题）
- 如果允许，`/api/v1/option-panel` 必须有认证，且认证强度要够
  （现有实现走 Basic Auth，公网建议加 HTTPS + 更强认证或 IP 白名单）
- `/ws/market` 是**全局行情总线**，不只面板在用。把它暴露到公网会把其他
  行情事件（订单、持仓相关的 tick）一起暴露出去。**不能直接把 `/ws/market` 开给公网**

最后这条是最关键的技术风险：面板前端订阅的是全局 socket，不是面板专用的。
如果只为面板开公网，需要给面板单独一个只带 `option_panel` 事件的 WS 端点，
而不是复用 `/ws/market`。目前代码还没有这个端点。

### 5.5 建议的落地顺序

1. 190 上解封 SSH、起控制面、建库（本文 §4）
2. 确认 190 到行情源的连通性（§5.3）
3. 给面板做一个只推 `option_panel` 的 WS 端点（§5.4 的必需项）
4. `npm run build` 后把 `web/dist` 同步到 190 的 `/opt/quantlink-fin/web`
5. 用现有 nginx 配置反代 `/api` 与新的面板 WS 路径
6. 域名 + 证书 + 认证策略上线

第 3 步是新增开发工作，不在当前实现范围内。

---

## 6. 本机完整启动顺序

```bash
# 1. 便携 Postgres
"$LOCALAPPDATA/Temp/qf-pg/bin/pg_ctl.exe" -D "$LOCALAPPDATA/Temp/qf-pg/data" \
  -o "-p 55432 -c listen_addresses=127.0.0.1" -l "$LOCALAPPDATA/Temp/qf-pg/pg.log" start -w

# 2. 控制面（连测试库）
QF_PG_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow QF_PG_USER=postgres \
QF_PG_PASSWORD="" QF_HTTP_PORT=8080 QF_MARKET_AUTO=false \
  java -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar

# 3. 运行侧面板进程
deploy/shared/run-option-panel.sh /etc/quantlink-fin/panel.env

# 4. 前端（开发）
cd web && npx vite --host 127.0.0.1 --port 5173

# 5. 自查
QF_PANEL_USER=... QF_PANEL_PASSWORD=... \
  python tools/market-data/option_panel_check.py
```

构建：

```bash
./gradlew :backend:runtime-runner:installDist :backend:control-plane:bootJar --offline
cd web && npx vite build
```
