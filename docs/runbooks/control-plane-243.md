# 在 server243 上调试期权面板

本文说明把**调试环境**从 190 挪到 server243 的可行形态、必须打开的网络、以及
两种部署拓扑。结论先说：

- **可以，而且推荐把「控制面 + 数据库」放到 243**——它从本机和 190 都能访问，
  RDP 也在，调试比 190 方便得多。
- **但面板进程不能跟着搬过去**：面板必须跑在**能看到实盘行情的那台机器**上
  （pc117 的行情服务、或 190 的 CTP）。243 上没有 CTP，也连不到
  `10.21.77.240` 的行情服务，搬过去只会看到空表。
- 所以调试拓扑是：**面板在行情机 → HTTP 发布到 243 的控制面 → 浏览器看 243 上的页面**。

---

## 1. 实测网络（2026-12-14，从 pc117 出口）

| 端口 | 结果 | 说明 |
|---|---|---|
| 3000 | **通**（18ms） | Gitea |
| 3389 | **通**（28ms） | RDP，调试入口 |
| 22 | 丢包 | 没有 SSH（Windows） |
| 5432 / 5433 / 5435 | 丢包 | PG 未对外放行（或只绑 127.0.0.1） |
| 8080 / 18081 / 8443 | 丢包 | 控制面/前端未放行 |

也就是说：**从本机直连 243 的 PG 目前不通**。要用 243 的库有两条路：

1. **推荐**：控制面跑在 243 上，只对外放行控制面的 HTTP 端口（如 18081）给
   pc117 和 190 的出口 IP。面板不直连 PG，只调 HTTP，数据库不需要暴露。
2. 若一定要本机直连库：在 243 上把 PG 的 `listen_addresses` 与防火墙改成只允许
   pc117/190 两个出口 IP，并**不要**对公网开放 5432。

> 190 与 243 之间的连通性由使用者确认（190 的 SSH 当前从本机不可达，无法代测）。

---

## 2. 两种拓扑

### 2.1 调试用（推荐现在做）

```text
pc117  面板（quote-center 行情）  ──HTTP──▶  243 控制面 :18081 ──▶ 243 PG
190    面板（CTP/Aeron 行情，日后）──HTTP──▶  243 控制面 :18082 ──▶ 243 PG（另一个库）
```

243 上仍需要 JDK（控制面是 Spring Boot jar）与一份 PostgreSQL。控制面**不做任何
行情计算**，只存快照、转发 WebSocket、提供日历与时段；没有行情也能启动。

### 2.2 纯回放调试（243 上不需要任何行情源）

如果只是要调试**界面与曲线显示**，243 上可以完全不连行情：

```text
243: replay-gateway（历史 U50 CSV → Aeron 流）
     面板 Aeron 模式（读同一条流）
     控制面 + PG
```

这正是 190 的代码路径（Aeron + 合约主数据建链），只是把 CTP 换成了回放。
注意两点：

- 回放的合约必须**未到期**：面板建链时会跳过到期日早于今天的月份，拿一份
  2026-03 的旧样本回放 `ad2604` 会得到「no chain in the instrument master」；
  需要先把 CSV 的合约代码与时间戳改到当前月份。
- `instruments` 表里必须有这些期权合约（带 `strike`），见 §4。

---

## 3. 243 上的控制面

### 3.1 数据库初始化

与 190 相同：`schema-shadow.sql` + `tools/db/migrate-*.sql` 全量 + 种子。
逐条应用、允许个别历史迁移失败（`t029-ors-lifecycle` 等与面板无关），
最后必须存在这两张表：

```sql
select tablename from pg_tables
where schemaname='public' and tablename in ('option_panel_state','instruments');
```

### 3.2 启动（Windows，不用 systemd）

```bat
set QF_PG_URL=jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow
set QF_PG_USER=quantlink
set QF_PG_PASSWORD=<从 243 的凭据文件读，不要写进脚本>
set QF_HTTP_PORT=18081
set QF_MARKET_AUTO=false
set QF_AERON_ENABLED=false
java -jar control-plane-0.1.0-SNAPSHOT.jar
```

常驻用 `schtasks`（与本仓库到期日导出任务同一套方式）：

```bat
schtasks /create /tn "quantlink_control_plane" /f ^
  /tr "\"C:\quantlink\bin\run-control-plane.bat\"" ^
  /sc ONLOGON /rl HIGHEST
```

> 启动脚本自己从 243 的凭据文件读 PG 密码，计划任务里不出现密码。

### 3.3 端口与防火墙

- 只放行 `18081`（调试实例）/ `18082`（生产实例）给 pc117、190 的出口 IP；
- **不要**放行 5432；
- 前端如果也放 243：nginx/IIS 反代 `/api` 与 `/ws`，并遵守 190 runbook §5.1 的
  约束——`/ws/market` 是全局总线，公网暴露前必须拆出只推 `option_panel` 的端点。

---

## 4. 调试实例与生产实例必须分开

`option_panel_state` 以 `chain_id` 为主键，每条链一行、每秒被覆盖。如果 pc117 的
调试面板和 190 的生产面板同时指向同一个控制面，**同名的 `ag2702` 会互相覆盖**：
页面上会看到两条行情交替闪烁，中枢记录也会被污染。

两种分法，选一种：

1. **两个库 + 两个控制面实例**（推荐）：同一个 jar，`QF_PG_URL` 指向
   `quantlink_fin_dev` / `quantlink_fin_shadow`，端口 18081 / 18082。
   面板各自配自己的 `QF_CONTROL_PLANE_URL`。
2. 一个控制面、`chain_id` 加环境前缀（需要改契约与前端路由，不推荐）。

---

## 5. 面板怎么连 243

面板侧只改一处：

```bash
QF_CONTROL_PLANE_URL=http://58.211.240.243:18081
QF_CONTROL_PLANE_USER=<账号>
QF_CONTROL_PLANE_PASSWORD=<密码>
```

其余（行情源、品种、拟合间隔）不变。本机当前就是这样在跑：
行情来自 `10.21.77.240`，发布到本地控制面——把 `QF_CONTROL_PLANE_URL` 换成 243
即可，面板本身不需要改代码。

190 上线时同理：`QF_CONTROL_PLANE_URL=http://58.211.240.243:18082`
（如果生产实例放 243），面板进程仍在 190、读本地 Aeron 流。

---

## 6. 中枢（EMA）放在哪个环境算

中枢是面板进程跨帧累积的状态，**跟着行情走，不跟着数据库走**：

- 只有**持续运行、持续收到实盘帧**的那个面板才能得到可信中枢；
- 243 上的回放实例只能用来调界面和曲线显示，它的中枢没有市场含义；
- 因此：**生产中枢由 190 上的常驻面板计算**，243 只负责把它存下来
  （慢频历史表，算法定稿后再建）。

---

## 7. 待确认

1. 243 的 PG 连接串（host:port/库名）与控制面端口：从本机实测 5432 不通，
   需要使用者给出实际端口，或在 243 上放行。
2. 243 是否已装 JDK（控制面与面板都是 Java）。
3. 243 与 190 之间是否互通（决定 190 能否把快照发到 243）。
4. 面板是否真的要跑在 243：若是，必须解决行情源（回放或能连到行情服务）。

---

## 8. 只跑实盘（不回放）的 243 形态

如果 243 不接回放、只吃实盘行情，那么**决定性问题不是数据库，而是行情怎么到 243**。

### 8.1 三条可能的数据路径

| 路径 | 可行性 | 说明 |
|---|---|---|
| 243 自己登录 CTP 行情 | **取决于适配器** | MD 前置是公网地址（实测从 pc117 到 `222.71.253.5:33213` 42ms、`112.64.226.101:33213` 7ms，均可建连），243 大概率也能连；但 `qf-ctp-aeron` 与 CTP SDK 是 **Linux** 产物（`third_party/ctp/linux`、`.so`），243 是 Windows Server 2025，需要 WSL2 / Docker / Linux 虚拟机才能跑 |
| 读 `10.21.77.240` 行情服务 | **不可行** | 私有网段，公网云主机路由不到（190 也是同一原因） |
| 190 把行情转发到 243 | 可行但要新建 | Aeron 跨机要改成 UDP 通道，或加一个 WS 转发；多一跳，且要在交易机上再加一个发布进程 |

### 8.2 与"本机调试"的对比

| 维度 | pc117 本机 | 243（自带 MD 实盘） | 190（现有 CTP） |
|---|---|---|---|
| 实盘行情 | 有（行情服务） | 需自建 Linux 运行环境 + MD 登录 | 已有 |
| 24/7 连续 | **否**（工作站会休眠/重启） | 是 | 是 |
| 中枢可累积 | **否**，重启即断 | 是 | 是 |
| 远程调试 | 本地，最方便 | **RDP 可达**，方便 | **SSH 被拦、18081 超时、nginx 502**（实测） |
| 对交易机的影响 | 无 | 无（与 ORS 隔离） | 面板与 ORS 同机，占内存/端口 |
| 新增连接器 | 无 | **有**（Windows 上的 Linux 适配器 + 第二路 MD 登录） | 无 |
| 行情与策略是否同源 | 否（行情服务 vs CTP） | 否（另一路 MD） | **是** |
| 网络暴露面 | 无 | 公网云主机，需要收敛端口 | 已有 |

### 8.3 结论

- **中枢要可信**：面板必须 24/7 连续，所以**不能在本机**跑中枢。这一点上 243 和 190 都成立，本机不成立。
- **中枢要与策略同源**：只有 190（与 ORS 同一路 CTP）满足。243 的 MD 是第二路登录，帧序与时序与策略看到的不同，中枢会有细微差异。
- **调试便利**：243 明显优于 190（实测 190 三个入口都不通）。

因此按目的选：

1. **要“能调试的实盘环境”，且不要求与策略逐帧同源** → 243，前置是 JDK + WSL2/Docker（跑 Linux 适配器）+ 一路专用 MD 账号。
2. **要“策略看到的那条中枢”** → 面板留在 190，243 只放控制面/数据库/前端；190 修好 SSH 后运维。
3. **本机**只做开发验证，不作为中枢来源。

### 8.4 在 243 上先跑三个探测（RDP 里执行，不需要 SSH）

```powershell
Test-NetConnection 222.71.253.5   -Port 33213   # 主 MD
Test-NetConnection 112.64.226.101 -Port 33213   # 备 MD
java -version                                   # 控制面/面板需要 JDK
wsl --status                                    # 或 docker version，跑 Linux 适配器用
```

三条都通过，243 才有“只实盘”的资格；否则 243 只能承担控制面/前端。

---

## 9. 为什么不在 RDS 上开一张表代替 PG

RDS 是 Wind 数据仓库（`wind_option_description` 等），面板的快照**不能**存那里：

1. **只读**。仓库的访问是 MCP `run_readonly_sql`（表白名单 + 自动 `LIMIT 1000`），
   连 DDL 都不允许；直连账号也只有只读权限。既建不了表，也写不进去。
2. **不是“一张表”的事**。控制面除了 `option_panel_state`，还需要 `users`（登录）、
   `instruments`（Aeron 模式建链）、`instruments`/`trading_sessions`（时段）、
   `trading_days` 日历、策略/部署等约 30 张表。单开一张表无法让控制面跑起来。
3. **写入量不属于报表库**。20 个品种每秒覆盖整条快照约 2MB/s（单链 55–106KB），
   这是 OLTP 特性的持续改写；放进共享数据仓库会带来锁/膨胀/autovacuum 竞争，
   还会让仓库的备份和审计混入面板数据。
4. **权限面**。为了面板给仓库开写权限，等于把只读的报表库变成可写目标，
   风险与收益不成比例。

如果确实不想在 243 上单独维护一个 PG，正确做法是**给控制面一个专用库**
（同一个 RDS 实例上建独立 database + 专用可写账号，`QF_PG_URL` 指过去），
而不是“一张表”。前提是先确认：243 能连到 RDS、并且能拿到可写账号——
这两点目前都不成立（RDS 的既有访问方式只有只读 MCP）。

### 9.1 顺带澄清：面板并不直连 PG

面板只通过 HTTP 调控制面（`QF_CONTROL_PLANE_URL`），从不连数据库。
所以“5432 从本机不通”**不阻塞部署**，它只影响“我在这台机器上用 psql/JDBC 管理库”。
控制面放在 243 上时，PG 只需要 243 本机能连；对外只需要控制面的 HTTP 端口。

---

## 10. 在 243 上用 CTP 行情（WSL2 形态）

### 10.1 先明确两件事

1. **Windows 原生跑不了。** 仓库里只有 Linux 的 CTP SDK（`third_party/ctp/linux`，
   含 `libthostmduserapi_se.so` / `libthosttraderapi_se.so`），适配器
   `qf-ctp-aeron` 也是 Linux 二进制（源码不在本仓库，190 上有现成的）。
   所以 243 上要有 **WSL2 / Docker / Linux 虚拟机**之一。
2. **现有适配器不是“纯行情”组件，它就是一个 ORS**：命令行里带
   `--order-stream/--cancel-stream/--trade-stream`，配置里同时有交易前置和行情
   前置。也就是说在 243 上启动它 = 用某个账号登录**交易**。
   除非确认它有只登行情的开关（在 190 上跑 `qf-ctp-aeron --help` 看），否则
   不要把它当成“只读行情”。

### 10.2 账号冲突（最重要）

- 如果 190 的 ORS 已经改成 `31600011`，那 243 再用同一个账号起适配器，两边
  交易登录会**互踢**，190 的 ORS 会被踢下线。
- 因此二选一：243 用**另一个专用账号**；或者 190 保留原账号、243 用 31600011。
- 一个账号 = 一个 ORS 的约束在 AGENTS.md 里是 P0，不要靠“只是看看行情”绕过。

### 10.3 WSL2 形态的步骤

```powershell
# 243 上，管理员 PowerShell
wsl --install -d Ubuntu          # 需要重启；装完确认 wsl --status 显示 version 2
```

WSL 内：

```bash
sudo apt update && sudo apt install -y openjdk-21-jdk git
# 1) 代码与二进制
git clone <gitea 上的 quantlink-fin> /opt/quantlink-fin
# 适配器二进制从 190 拷贝（243 能连 190）：
#   scp root@<190>:/opt/quantlink-fin/ctp-adapter/qf-ctp-aeron /opt/quantlink-fin/ctp-adapter/
#   CTP SDK 已在本仓库 third_party/ctp/linux，用 deploy/install-ctp-sdk.sh 安装
# 2) 账号与前置：写进本地加密库（不要在命令行或文件里留明文）
python3 tools/security/ctp_secrets.py --key ... --file ... set   --account TEST-GUOSHENG --investor-id <ID> --broker-id <ID>   --front-market 'tcp://222.71.253.5:33213;tcp://112.64.226.101:33213'
# 3) 启动适配器（与 190 相同的参数形态）
#    --aeron-dir /var/lib/quantlink-fin/aeron --venue-id SIMGUOSHENG --md-stream 1110
# 4) 启动面板（Aeron 模式）
QF_PANEL_AERON_DIR=/var/lib/quantlink-fin/aeron
QF_PANEL_AERON_STREAM=1110
QF_PANEL_AERON_VENUE=SIMGUOSHENG
QF_PANEL_CONTROL_PLANE=http://<243 的 Windows IP>:18081
```

若干细节：

- WSL2 里的面板要访问 Windows 上的控制面，用 `ip route show default` 里的
  网关地址（通常是 `172.x.x.1`），不要写 `localhost`。
- 合约清单：Aeron 模式从控制面 `instruments` 表建链，必须预先导入该月的期权。
- 适配器 `--instrument` 只订阅列出的合约，换月要改。
- 常驻：Windows 计划任务在开机时执行
  `wsl -d Ubuntu -u root -- bash -lc "/opt/quantlink-fin/bin/panel-start.sh"`；
  WSL 里不要依赖 systemd。

### 10.4 更省事的一条路

如果目标只是“调试方便”，243 不必自己接行情：

- 面板继续留在 190（已有 CTP、与策略同源）；**控制面 + PG + 前端放 243**；
- 190 把快照 POST 到 `http://<243>:18081`（需要 190 → 243 放行这个端口）；
- 用 243 当 **SSH 跳板**去操作 190（243 能连 190，RDP 进 243 再 ssh 过去）。

这条路的改动最小：190 只多一个 HTTP 发布目标，行情链路完全不动，中枢仍与策略同源。
