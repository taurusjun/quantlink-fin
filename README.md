# quantlink-fin

期权/期货交易平台。独立于 `quantlink-trading` 的 C++ 实现，采用 **Java + React + Electron**。

## 状态

**P0 已完成（PASS），M1 Runtime / 管理面进行中**

- 方案文档：`docs/architecture/00-方案总览.md`
- 里程碑：`docs/01-里程碑与验收.md`
- 测试策略：`docs/testing/02-测试策略.md`
- 任务分解：`docs/tasks/README.md`
- UI 截图规范：`docs/ui/03-视觉验收规范.md`

## 技术基线

| 层 | 技术 |
|---|---|
| 后端 | Java 25 LTS + Spring Boot 3.x |
| 运行时 | Java 25（无 Spring，Agrona/Aeron/SBE） |
| 交易所接入 | CTP SDK（连接国盛 CTP 柜台），C++ 薄 Adapter |
| ORS | New ORS Core（Java） |
| 热路径 IPC | **Aeron IPC + SBE**（不降级） |
| 事件日志 | Chronicle Queue |
| 配置/元数据 | PostgreSQL |
| 时序数据 | ClickHouse |
| Web | React + TypeScript + MUI |
| Desktop | Electron 45 + React + MUI |
| 图表 | ECharts + lightweight-charts |
| 部署 | 非 systemd 长驻进程 + cron 定时；控制面 Docker Compose |

## 仓库结构

```
quantlink-fin/
├── backend/            # Java 后端（Gradle 多模块）
│   ├── control-plane/  # Spring Boot 管理面
│   ├── runtime/        # 交易运行时
│   ├── ors-core/       # New ORS Core
│   ├── sim-exchange/   # 模拟交易所
│   ├── replay-gateway/ # 历史回放
│   └── shared/         # SBE/domain/aeron 公共模块
├── ctp-adapter/        # C++ CTP Adapter
├── web/                # React + MUI Web
├── desktop/            # Electron + React + MUI
├── packages/           # 前端共享包
├── abi/                # 协议/ABI 文档
├── deploy/             # 部署约束/cron/docker/update-server
├── docs/               # 方案/任务/测试/UI
├── tests/              # 测试夹具、种子数据、视觉基线
└── tools/              # 开发/运维脚本
```

## 核心原则

1. 不做旧系统兼容；新协议、新 API、新前端。
2. 热路径统一 Aeron IPC + SBE，不降级。
3. MVP 不依赖远程 CTP：期货真实回放 + 模拟期权链 + 模拟交易所。
4. 每个任务一个文档，每个任务必须有测试用例。
5. 每个里程碑必须可验证、可视化验证。
6. 允许测试造数，测试使用独立影子库。
7. 所有配置/部署/手工交易可审计。
8. 禁止使用 systemd；定时任务用 cron，说明见 `deploy/cron/README.md`。

## 文档索引

| 文档 | 内容 |
|---|---|
| `docs/architecture/00-方案总览.md` | 完整技术方案 |
| `docs/01-里程碑与验收.md` | M0–M6 里程碑、验收、演示 |
| `docs/validation/P0-技术验证.md` | P0 技术验证门禁（PASS） |
| `docs/validation/P0-报告.md` | P0 技术验证报告（GO） |
| `docs/STATUS.md` | 当前状态/剩余任务/阻塞 |
| `docs/testing/02-测试策略.md` | 测试分层、影子库、造数、截图比对 |
| `docs/ui/03-视觉验收规范.md` | 前端截图基线规范 |
| `docs/architecture/28-波动率交易台设计.md` | 波动率交易台（carry_vol）数据契约与边界 |
| `docs/architecture/29-实时期权行情面板与异步曲面设计.md` | 实时期权行情面板：原始报价 + 买卖 IV，Redis 首屏 + 逐笔推送（拟合另立模块） |
| `docs/workflow/04-Git工作流.md` | 任务完成 commit & push 规则 |
| `docs/workflow/05-国内镜像与网络.md` | pnpm/Playwright/Electron 国内镜像 |
| `docs/tasks/README.md` | 任务索引与状态 |
| `docs/tasks/T-*.md` | 单任务文档（含测试用例） |

## 当前不做

- 旧 ORS / 旧 SHM / 旧 Dashboard 兼容
- ETF 期权 / 证券账户
- 期权行权/履约（后续）
- 双人复核（阈值 10000，后续可加）
- SSO/Keycloak（先本地账号 + RBAC）
- Apple 公证/Windows 代码签名（测试阶段手动放行）

## 构建依赖与自包含边界

仓库内已提交：Java 多模块源码、C++ `ctp-adapter` 源码、`abi/sbe` schema、生成的 Java/C++ SBE 代码、Gradle wrapper、CTP SDK v6.7.11 Linux x86-64（`third_party/ctp/linux`）。

不随仓库提交，必须由构建机提供：

- **其他平台 CTP SDK**：macOS/Windows 版本需从 SimNow 或上期技术官网下载；Linux x86-64 已随仓库提供。
- **Aeron C++ 1.54.0**：运行 `bash tools/build_aeron_cpp.sh`，产物在 `.tools/aeron-src/build`。`.tools/` 被 gitignore。
- **Java 依赖**：从 Maven Central 解析；首次构建需要网络或本地 Gradle 缓存。
- **运行配置/密钥**：`ors_server.cfg` 等放在仓库外。

C++ 模拟构建（不需要 CTP SDK，但需要先构建 Aeron）：

```bash
bash tools/build_aeron_cpp.sh
bash tools/run_ctp_sim.sh
```

C++ 实盘 CTP + Aeron（Linux）：

```bash
bash tools/build_aeron_cpp.sh
bash tools/build_ctp_aeron.sh
```

CTP live 兼容构建（实际依赖 Aeron，产物 `qf-ctp-live`）：

```bash
bash tools/build_ctp_live.sh
```

需要覆盖 SDK 路径时显式设置 `CTP_HOME`。

说明：C++ 部分只是 CTP Adapter；ORS Core 在 `backend/ors-core`，是 Java 实现。`tools/gen_sbe.sh` 需要 `.tools/sbe-all-1.35.6.jar`，只在重新生成 SBE 代码时需要；正常构建使用仓库里已提交的生成代码。

## 开发约定

- 文档先于代码。
- **每个任务完成必须 commit 并 push 到 origin**，否则不算 DONE。
- 提交信息格式：`<type>(<task-id>): <summary>`，例如 `feat(T-002): SBE schema v0`。
- 每个任务完成必须更新任务文档状态与验证记录。
- 前端任务必须提交截图基线并在 CI 比对。
- 数据库测试必须使用影子库，不得污染开发库/生产库。
- 交易相关代码禁止在热路径使用阻塞 IO、日志格式化、动态分配。

## 日志

Java 服务与 C++ `ctp-adapter` 统一输出 JSONL 日志（统一信封、UTC 时间、事件分类、脱敏与滚动文件）。详见 [docs/observability/logging.md](docs/observability/logging.md)。

```bash
python3 tools/quality/logging_scan.py
```
