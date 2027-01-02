#!/usr/bin/env python3
"""Generate task documents for quantlink-fin.

Each task document contains: goal, scope, deliverables, design notes,
acceptance criteria, test cases, visual verification, risks and DoD.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TASKS_DIR = ROOT / "docs" / "tasks"

TASKS = [
    {
        "id": "T-001",
        "title": "仓库与工程骨架",
        "status": "DONE",
        "phase": "M0",
        "deps": "—",
        "goal": "建立 quantlink-fin 全新工程骨架，后端 Gradle 多模块、前端 React/MUI、Electron、文档与 CI 可运行。",
        "scope": [
            "创建 Java Gradle 多模块（control-plane/runtime/ors-core/sim-exchange/replay-gateway/shared）",
            "创建 React + MUI Web 骨架与 Electron 骨架",
            "创建 docs/tests/deploy/tools 目录规范",
            "配置 Java 25 toolchain、Gradle Wrapper、pnpm workspace",
            "建立最小 CI：编译、单元测试、文档链接检查",
        ],
        "out": ["不实现业务逻辑", "不接 CTP", "不实现页面"],
        "deliverables": [
            "settings.gradle.kts、build.gradle.kts、gradle wrapper",
            "backend/* 模块空骨架",
            "web/、desktop/、packages/ 前端骨架",
            "README、.gitignore、docs 索引",
            "CI 配置文件",
        ],
        "design": "模块名统一 quantlink-fin-*；Java 25 toolchain；前端 pnpm workspace；文档先行。",
        "acceptance": [
            "./gradlew build 通过（空模块）",
            "pnpm install 通过",
            "文档索引链接无死链",
            "目录结构与 README 一致",
        ],
        "tests": [
            ("TC-T001-01", "build", "Gradle 全模块编译", "执行 ./gradlew build", "所有模块 BUILD SUCCESSFUL", "空仓库"),
            ("TC-T001-02", "env", "Java 版本检查", "执行 java -version / ./gradlew -q javaToolchains", "使用 Java 25", "本机/CI"),
            ("TC-T001-03", "build", "前端依赖安装", "pnpm install", "workspace 安装成功", "空前端"),
            ("TC-T001-04", "docs", "文档链接检查", "运行文档链接检查脚本", "无死链", "docs/"),
        ],
        "visual": "截取仓库目录树、Gradle build 成功输出、任务看板 README。",
        "risks": "Java 25 未安装；pnpm 版本不一致；模块命名冲突。",
    },
    {
        "id": "T-002",
        "title": "SBE 协议与领域模型",
        "status": "DONE",
        "phase": "M0",
        "deps": "T-001",
        "goal": "定义期货/期权统一 SBE schema、消息版本策略与 Java/C++ 生成代码。",
        "scope": [
            "Instrument（FUTURE/OPTION + 期权字段）",
            "MarketData、OrderRequest、OrderUpdate、Trade",
            "AccountSnapshot、PositionSnapshot、GatewayHealth",
            "SBE schema 版本与兼容规则",
            "Java/C++ codegen 与互操作测试",
        ],
        "out": ["不实现业务逻辑", "不接 CTP"],
        "deliverables": ["abi/sbe/*.xml", "Java/C++ 生成代码", "ABI 文档", "roundtrip 测试"],
        "design": "固定字段、小端、只追加字段；消息头含 schemaId/version；期权字段可选但布局固定。",
        "acceptance": [
            "所有消息 Java 编解码 roundtrip 一致",
            "C++ 与 Java 对同一字节流解析一致",
            "未知字段/版本可安全拒绝",
            "字段 offset/size 文档化",
        ],
        "tests": [
            ("TC-T002-01", "unit", "Instrument 期货/期权 roundtrip", "编码再解码", "字段完全一致", "au2612、au2612C600"),
            ("TC-T002-02", "unit", "MarketData 五档盘口 roundtrip", "编码再解码", "价格/数量/时间戳一致", "固定 tick"),
            ("TC-T002-03", "contract", "Java/C++ 互操作", "Java 编码→C++ 解码；反向", "字段一致", "同一 schema"),
            ("TC-T002-04", "unit", "版本不兼容", "注入未知 schema version", "明确拒绝/降级策略", "伪造 header"),
        ],
        "visual": "输出消息字段表、hexdump、Java/C++ 解码对照截图。",
        "risks": "Schema 演进破坏兼容；期权字段遗漏；C++ 生成代码差异。",
    },
    {
        "id": "T-003",
        "title": "Aeron IPC 基础设施",
        "status": "DONE",
        "phase": "M0",
        "deps": "T-001",
        "goal": "建立 Java 与 C++ 通过 Aeron IPC + SBE 双向通信的基础设施与延迟基线。",
        "scope": [
            "Aeron media driver 配置（aeron:ipc、独立 CnC）",
            "Java publisher/subscriber 封装",
            "C++ publisher/subscriber PoC",
            "stream id 分配、消息分片、背压处理",
            "延迟/吞吐测试工具",
        ],
        "out": ["不做业务路由", "不做持久化"],
        "deliverables": ["shared/aeron 模块", "ctp-adapter/aeron PoC", "配置样例", "延迟报告"],
        "design": "单 writer 单 publication；BusySpinIdleStrategy；固定 stream id；启动校验 schema/stream。",
        "acceptance": [
            "Java→C++、C++→Java 双向 10 万条消息无丢失",
            "p99 延迟报告（单机）",
            "背压/重启可恢复",
            "无内存泄漏",
        ],
        "tests": [
            ("TC-T003-01", "integration", "Java→C++ echo", "发送 10 万条 SBE 消息", "全部收到且内容一致", "固定消息"),
            ("TC-T003-02", "integration", "C++→Java echo", "反向发送 10 万条", "全部收到", "固定消息"),
            ("TC-T003-03", "perf", "延迟基准", "1 万条往返，记录 p50/p99/p999", "输出 HDR 报告", "空载"),
            ("TC-T003-04", "chaos", "media driver 重启", "kill media driver 后重启", "客户端重连/明确报错", "测试环境"),
        ],
        "visual": "Aeron 拓扑图、延迟直方图、吞吐曲线。",
        "risks": "C++ Aeron client 构建失败；/dev/shm 权限；CPU 绑核冲突。",
    },
    {
        "id": "T-004",
        "title": "配置、密钥与环境管理",
        "phase": "M0",
        "deps": "T-001",
        "goal": "统一 YAML 配置、环境变量覆盖、密钥文件、启动校验与脱敏。",
        "scope": [
            "config schema（runtime/ors/ctp/web）",
            "env override 与优先级",
            "secret 文件加载（不落日志）",
            "test/dev/prod profile",
            "配置校验与启动失败策略",
        ],
        "out": ["不做配置 UI"],
        "deliverables": ["shared/config 模块", "config 样例", "密钥模板", "校验测试"],
        "design": "YAML + JSON Schema；secret 与普通配置分离；日志脱敏；启动 fail-fast。",
        "acceptance": [
            "非法配置启动失败并给出字段路径",
            "secret 不出现在日志/异常",
            "环境变量可覆盖",
            "test/prod 配置隔离",
        ],
        "tests": [
            ("TC-T004-01", "unit", "合法配置加载", "加载样例", "字段正确", "config 样例"),
            ("TC-T004-02", "unit", "非法配置", "缺少必填字段", "启动失败，指出字段", "缺字段"),
            ("TC-T004-03", "security", "密钥脱敏", "打印配置", "secret 显示为 ***", "secret 文件"),
            ("TC-T004-04", "unit", "环境变量覆盖", "设置 QF_* 环境变量", "覆盖 YAML", "测试环境"),
        ],
        "visual": "配置校验报告截图、脱敏日志截图。",
        "risks": "密钥泄漏；配置优先级混乱。",
    },
    {
        "id": "T-005",
        "title": "Replay Gateway（期货+期权）",
        "status": "DONE",
        "phase": "M1",
        "deps": "T-002, T-003",
        "goal": "将 190 上的 u50 CSV/convert_md 二进制回放为 Aeron MarketData，支持期货与期权，供 Runtime 使用。",
        "scope": [
            "u50 CSV 解析（43 列，期货+期权）",
            "convert_md 二进制读取",
            "合约过滤、时间排序、去重",
            "回放速度：原始/加速/单步/暂停",
            "Aeron + SBE 发布",
        ],
        "out": ["不做撮合", "不做实时 CTP 行情"],
        "deliverables": ["replay-gateway 模块", "CLI", "fixtures", "回放报告"],
        "design": "事件时间驱动；symbol 索引预计算；批量发布；EOF/异常可观测。",
        "acceptance": [
            "回放期货与期权数据，tick 数与源文件一致",
            "时间戳单调/可配置",
            "按 symbol/合约类型过滤正确",
            "回放速度控制准确",
        ],
        "tests": [
            ("TC-T005-01", "integration", "CSV 解析（期货+期权）", "回放 20260318 样本（含 ad2604C/P）", "期货/期权 tick 数一致", "190 数据/本地 fixture"),
            ("TC-T005-02", "unit", "合约过滤", "只保留指定期货或期权", "输出仅含目标合约", "混合 CSV"),
            ("TC-T005-03", "integration", "加速回放", "10x 速度", "耗时约为原始 1/10", "固定数据"),
            ("TC-T005-04", "error", "坏行/缺列", "注入格式错误行", "跳过并记录，不崩溃", "坏 fixture"),
        ],
        "visual": "回放进度条、tick 数对比图、时间轴截图。",
        "risks": "CSV 格式差异；时区；数据重复。",
    },
    {
        "id": "T-006",
        "title": "Synthetic Option Chain",
        "status": "DONE",
        "phase": "M1",
        "deps": "T-002, T-005",
        "goal": "在缺少实时期权行情的日期/场景，基于期货回放生成模拟期权链（平值 IV + 简单 skew），并支持后续切换到真实期权 replay。",
        "scope": [
            "按标的/到期/行权价生成期权合约",
            "BS 定价、IV skew、bid/ask 价差",
            "Greeks 计算",
            "Aeron + SBE 发布，标记 synthetic",
            "确定性 seed",
            "可切换真实期权 replay（20260318 样本）",
        ],
        "out": ["不模拟真实期权流动性", "不做行权"],
        "deliverables": ["synthetic-chain 模块", "配置样例", "CLI", "单元测试"],
        "design": "F 来自期货中间价；IV = base + skew*(K/F-1) + term；bid/ask 围绕 theo；synthetic=true。",
        "acceptance": [
            "期权链数量/行权价正确",
            "看涨看跌 parity 合理",
            "Greeks 与 BS 公式一致",
            "相同 seed 输出确定",
        ],
        "tests": [
            ("TC-T006-01", "unit", "期权链生成", "au2612 + 10 个行权价", "生成 20 个期权合约", "配置"),
            ("TC-T006-02", "unit", "IV skew", "K/F 偏离", "IV 按 skew 变化", "固定 F"),
            ("TC-T006-03", "unit", "Parity 检查", "C-P 与 F-K 关系", "在容差内", "固定 T/r"),
            ("TC-T006-04", "integration", "Aeron 发布", "回放 1 分钟", "Runtime 收到 synthetic 行情", "Sim 环境"),
        ],
        "visual": "期权链表格、波动率微笑曲线、Greeks 曲线截图。",
        "risks": "模拟数据误导策略；IV 参数不合理。",
    },
    {
        "id": "T-007",
        "title": "Sim Exchange（期货+期权）",
        "status": "DONE",
        "phase": "M1",
        "deps": "T-002, T-003",
        "goal": "实现内部模拟交易所，支持期货/期权订单撮合、成交、拒单、持仓与资金。",
        "scope": [
            "订单簿（期货/期权）",
            "限价/市价/FAK/FOK/DAY",
            "撤单/改单",
            "成交模型：触价/排队/部分成交/延迟",
            "账户/持仓/保证金/手续费",
        ],
        "out": ["不模拟真实交易所全部规则", "不做结算"],
        "deliverables": ["sim-exchange 模块", "配置", "Aeron gateway", "撮合测试"],
        "design": "确定性 seed；订单簿由回放行情驱动；可配置 fill/reject；支持 synthetic 行情。",
        "acceptance": [
            "限价单可成交/挂单",
            "无流动性时正确拒单/挂单",
            "撤单/改单状态正确",
            "持仓/资金随成交更新",
        ],
        "tests": [
            ("TC-T007-01", "unit", "限价买入成交", "卖一价低于买价", "成交并更新持仓", "固定订单簿"),
            ("TC-T007-02", "unit", "无流动性", "订单簿为空", "挂单或拒单按配置", "空簿"),
            ("TC-T007-03", "unit", "FAK 部分成交", "可成交量小于订单量", "成交可用部分，剩余取消", "部分深度"),
            ("TC-T007-04", "integration", "期权订单", "买入 call", "成交/持仓正确", "synthetic 链"),
        ],
        "visual": "订单簿/订单/成交表截图，撮合深度图。",
        "risks": "撮合模型过于理想；期权保证金简化。",
    },
    {
        "id": "T-008",
        "title": "Runtime 核心管线",
        "status": "DONE",
        "phase": "M1/P2",
        "deps": "T-002, T-003, T-005",
        "goal": "实现行情→指标 DAG→策略→风控→OMS 的热路径框架。",
        "scope": [
            "Aeron 订阅/发布",
            "MarketData 归一化",
            "Indicator DAG 与算子",
            "Strategy 接口/生命周期",
            "Risk/OMS 接口",
            "Telemetry 快照",
        ],
        "out": ["不实现具体期权策略", "不做 Web"],
        "deliverables": ["runtime 模块", "示例策略", "指标算子", "集成测试"],
        "design": "单 Shard 单线程；Agrona RingBuffer；热路径零分配；定时器独立。",
        "acceptance": [
            "回放 tick 能驱动完整管线",
            "指标按 DAG 顺序计算",
            "策略收到 OnTick/OnTimer",
            "优雅停止无丢失订单",
        ],
        "tests": [
            ("TC-T008-01", "integration", "tick 驱动", "回放 1000 tick", "指标/策略回调次数正确", "固定数据"),
            ("TC-T008-02", "unit", "指标 DAG 顺序", "A→B→C 依赖", "计算顺序正确", "测试 DAG"),
            ("TC-T008-03", "integration", "策略下单", "示例策略产生 OrderIntent", "OMS 收到", "Sim"),
            ("TC-T008-04", "perf", "热路径分配", "跑 10 万 tick", "无持续堆增长/低 GC", "JFR"),
        ],
        "visual": "管线时序图、tick 处理速率、延迟直方图。",
        "risks": "热路径分配；线程模型错误；指标依赖环。",
    },
    {
        "id": "T-009",
        "title": "期权定价与组合 Greeks",
        "status": "DONE",
        "phase": "P2",
        "deps": "T-008",
        "goal": "实现 BS 定价、IV 反解、Parity、Basis EMA、Greeks、组合 Delta/Vega/PnL。",
        "scope": ["BS call/put", "Newton/Bisection IV", "Parity/basis", "Delta/Vega/Gamma/Theta", "组合 Greeks/乘数"],
        "out": ["不做行权", "不做复杂波动率曲面拟合"],
        "deliverables": ["option/pricing", "option/greeks", "option/portfolio", "黄金测试"],
        "design": "纯函数优先；价格 long 缩放；IV 失败回退；Greeks 每 tick 或 100ms 更新。",
        "acceptance": [
            "BS 价格与已知值一致",
            "IV roundtrip 误差 < 1e-6",
            "Parity 关系成立",
            "组合 Delta 与手工汇总一致",
        ],
        "tests": [
            ("TC-T009-01", "unit", "BS call/put", "已知 F/K/T/r/IV", "价格匹配基准", "黄金数据"),
            ("TC-T009-02", "unit", "IV 反解", "价格→IV→价格", "误差 < 1e-6", "多组"),
            ("TC-T009-03", "unit", "Parity", "C-P 与 F-K", "容差内", "固定参数"),
            ("TC-T009-04", "unit", "组合 Greeks", "两手期权+期货", "Delta/Vega 汇总正确", "固定持仓"),
        ],
        "visual": "Greeks 曲线、IV 微笑、组合 Delta 柱状图。",
        "risks": "公式与 C++ 基线差异；IV 不收敛。",
    },
    {
        "id": "T-010",
        "title": "OptionQuoting 策略",
        "status": "DONE",
        "phase": "P2",
        "deps": "T-009, T-007",
        "goal": "实现期权双边做市报价：理论价、价差、偏置、最大持仓、撤改。",
        "scope": ["theo bid/ask", "quote width", "delta/vega/position bias", "max quote level", "cancel/replace"],
        "out": ["不做复杂波动率套利"],
        "deliverables": ["optionquoting 策略", "配置", "回放+Sim 集成测试", "报价截图"],
        "design": "基于组合 Greeks 偏置；禁止穿价；库存超限只减仓；报价粘性 slop。",
        "acceptance": [
            "能生成双边报价",
            "不穿过对手价",
            "达到最大持仓停止同方向报价",
            "Sim 中可成交并更新持仓",
        ],
        "tests": [
            ("TC-T010-01", "integration", "生成报价", "回放 1 分钟", "bid/ask 存在且合法", "synthetic 链"),
            ("TC-T010-02", "unit", "不穿价", "theo 穿越市场", "报价被夹住", "固定盘口"),
            ("TC-T010-03", "unit", "最大持仓", "netpos 达上限", "同方向停止报价", "固定持仓"),
            ("TC-T010-04", "integration", "成交/撤改", "Sim 成交后", "持仓/报价更新", "Sim"),
        ],
        "visual": "报价 Ladder 截图、持仓/Greeks 截图。",
        "risks": "偏置公式错误；报价抖动；Greeks 滞后。",
    },
    {
        "id": "T-011",
        "title": "期货/期权对冲策略",
        "status": "DONE",
        "phase": "P2",
        "deps": "T-009, T-007",
        "goal": "实现 SimpleHedging（期货腿）与 PortfolioHedging（期权腿 IOC/被动）。",
        "scope": ["Delta 对冲", "对冲候选评分", "IOC/被动", "剩余 Delta 跟踪", "0 价保护"],
        "out": ["不做跨交易所对冲"],
        "deliverables": ["simplehedging", "portfoliohedging", "配置", "测试"],
        "design": "组合 Delta 阈值触发；数量按期权 delta 换算；禁止 0/负价；超阈值才发单。",
        "acceptance": [
            "期货腿对冲方向/数量正确",
            "期权对冲不会发 0 价单",
            "剩余 Delta 正确更新",
            "阈值以下不发单",
        ],
        "tests": [
            ("TC-T011-01", "unit", "期货对冲", "组合 Delta +120", "卖出对应期货", "固定持仓"),
            ("TC-T011-02", "unit", "阈值以下", "Delta +50 < 100", "不发单", "阈值 100"),
            ("TC-T011-03", "unit", "0 价保护", "hedgeBid=0", "拒单/跳过并告警", "异常状态"),
            ("TC-T011-04", "integration", "期权 IOC", "Delta 超阈值", "IOC 单成交/取消", "Sim"),
        ],
        "visual": "对冲队列/剩余 Delta 截图。",
        "risks": "过度对冲；0 价单；组合 Delta 滞后。",
    },
    {
        "id": "T-012",
        "title": "Risk 与 OMS",
        "status": "DONE",
        "phase": "P2",
        "deps": "T-008, T-007",
        "goal": "实现前置风控与订单状态机，保证订单/持仓/资金账本一致。",
        "scope": ["持仓/频率/价格带/自成交限制", "订单 ID/幂等", "状态机", "撤改节流", "持仓账本"],
        "out": ["不做交易所规则全量"],
        "deliverables": ["risk 模块", "oms 模块", "配置", "测试"],
        "design": "所有订单先过 Risk；OMS 单 writer；订单 ID 规则；状态迁移显式。",
        "acceptance": [
            "超限订单被拒",
            "订单状态迁移正确",
            "重复订单幂等",
            "持仓/资金与成交一致",
        ],
        "tests": [
            ("TC-T012-01", "unit", "最大持仓", "下单超过限额", "拒绝并告警", "限额配置"),
            ("TC-T012-02", "unit", "订单状态机", "New→Ack→Fill", "状态正确", "模拟回报"),
            ("TC-T012-03", "unit", "重复订单", "相同 Idempotency-Key", "只处理一次", "重复请求"),
            ("TC-T012-04", "integration", "价格带", "超出涨跌停", "拒绝", "固定盘口"),
        ],
        "visual": "风控看板截图、订单状态时间线。",
        "risks": "风控绕过；状态机丢回报；重复下单。",
    },
    {
        "id": "T-013",
        "title": "Control Plane 基础",
        "status": "DONE",
        "phase": "M3",
        "deps": "T-001",
        "goal": "建立 Spring Boot 管理面：本地账号、RBAC、PostgreSQL、Flyway、审计基础。",
        "scope": ["用户/角色/权限", "登录/JWT/会话", "Flyway migration", "审计表", "OpenAPI"],
        "out": ["不做业务页面"],
        "deliverables": ["control-plane 模块", "migration", "API 文档", "测试"],
        "design": "Argon2id/bcrypt；RBAC；审计切面；test/prod profile。",
        "acceptance": [
            "登录成功/失败",
            "角色权限拒绝",
            "migration 可重复",
            "审计记录写入",
        ],
        "tests": [
            ("TC-T013-01", "integration", "登录成功", "正确用户名/密码", "返回 token", "影子库用户"),
            ("TC-T013-02", "integration", "登录失败", "错误密码", "401 且审计", "影子库用户"),
            ("TC-T013-03", "integration", "RBAC", "只读用户调用写接口", "403", "角色配置"),
            ("TC-T013-04", "integration", "Flyway", "空库启动", "表结构创建成功", "影子库"),
        ],
        "visual": "OpenAPI/Swagger 截图、审计表截图。",
        "risks": "密码安全；权限遗漏。",
    },
    {
        "id": "T-014",
        "title": "指标/策略配置与一键部署",
        "status": "DONE",
        "phase": "M3",
        "deps": "T-013, T-008",
        "goal": "实现指标/策略配置、版本、校验、部署到 Runtime、影子/激活/回滚。",
        "scope": ["配置 CRUD", "版本", "Schema/语义/风险校验", "DeploymentPackage", "部署状态机", "回滚"],
        "out": ["不做代码热更新"],
        "deliverables": ["indicator/strategy/deployment 模块", "API", "测试"],
        "design": "期望状态/实际状态；部署包校验和；影子模式；原子切换；回滚保留上一版。",
        "acceptance": [
            "创建/编辑策略",
            "非法配置被拒",
            "部署到 Runtime 生效",
            "回滚成功",
        ],
        "tests": [
            ("TC-T014-01", "integration", "创建策略", "填写配置", "返回版本号", "影子库"),
            ("TC-T014-02", "integration", "非法配置", "缺字段/越界", "校验失败", "坏配置"),
            ("TC-T014-03", "integration", "部署", "部署到 Sim Runtime", "状态 ACTIVE", "测试 Runtime"),
            ("TC-T014-04", "integration", "回滚", "激活旧版本", "Runtime 切换成功", "两版本"),
        ],
        "visual": "部署 diff/版本时间线截图。",
        "risks": "部分部署；配置漂移。",
    },
    {
        "id": "T-015",
        "title": "Telemetry 与监控",
        "phase": "M3",
        "deps": "T-013, T-008",
        "status": "DONE",
        "goal": "Runtime 状态/事件上报，写 ClickHouse，WebSocket 推送，告警。",
        "scope": ["状态快照", "订单/成交事件", "指标/PnL", "延迟", "告警规则", "TTL"],
        "out": ["不做前端页面"],
        "deliverables": ["telemetry 模块", "ClickHouse schema", "WebSocket", "告警", "测试"],
        "design": "热路径旁路；批量异步；快照+增量；序列号；采样。",
        "acceptance": [
            "状态快照写入 ClickHouse",
            "WebSocket 收到更新",
            "阈值告警触发/恢复",
            "TTL 366 天配置生效",
        ],
        "tests": [
            ("TC-T015-01", "integration", "状态上报", "Runtime 启动", "CH 有快照", "影子 CH"),
            ("TC-T015-02", "integration", "订单事件", "Sim 下单", "CH 有事件", "Sim"),
            ("TC-T015-03", "unit", "告警阈值", "连续 N 次超阈值", "触发告警", "阈值配置"),
            ("TC-T015-04", "integration", "TTL", "插入旧数据", "按 366 天 TTL 清理", "CH"),
        ],
        "visual": "监控面板截图、告警列表、延迟曲线。",
        "risks": "热路径阻塞；数据膨胀。",
    },
    {
        "id": "T-016",
        "title": "手工交易与审计",
        "status": "DONE",
        "phase": "M3",
        "deps": "T-013, T-012",
        "goal": "实现手工下单/撤单/全撤/平仓，经 Runtime 风控并完整审计。",
        "scope": ["手工订单 API", "风险预览", "二次确认阈值 10000", "全撤/平仓", "审计"],
        "out": ["不做双人复核", "panic 权限分级 TODO"],
        "deliverables": ["manual 模块", "API", "审计", "测试"],
        "design": "Idempotency-Key；source=manual；风控前置；大额提示；全撤幂等。",
        "acceptance": [
            "手工单到达 Sim",
            "超限被拒",
            "全撤生效",
            "审计可查",
        ],
        "tests": [
            ("TC-T016-01", "integration", "手工买入", "下 1 手限价", "Sim 成交/挂单", "Sim"),
            ("TC-T016-02", "integration", "撤单", "撤销刚下的单", "状态 CANCELED", "Sim"),
            ("TC-T016-03", "integration", "全撤", "多个挂单", "全部撤销", "Sim"),
            ("TC-T016-04", "security", "审计", "手工单后查审计", "操作人/来源/参数完整", "影子库"),
        ],
        "visual": "手工交易面板截图、审计日志截图。",
        "risks": "误下单；审计缺失。",
    },
    {
        "id": "T-017",
        "title": "Web UI 基础（React/MUI）",
        "phase": "M3",
        "deps": "T-013",
        "status": "DONE",
        "goal": "建立 React + MUI Web 基础：登录、布局、导航、主题、API SDK、WebSocket。",
        "scope": ["Vite/React/TS", "MUI 主题", "登录页", "主布局/侧栏", "API client", "WebSocket", "路由"],
        "out": ["不做交易页面"],
        "deliverables": ["web 应用", "packages/ui", "packages/api-client", "截图基线"],
        "design": "MUI Core + X Community；暗色交易主题；响应式；data-testid。",
        "acceptance": [
            "登录/退出",
            "导航可用",
            "1366/1440/1920 无溢出",
            "深色/浅色通过截图",
        ],
        "tests": [
            ("TC-T017-01", "e2e", "登录", "正确账号", "进入首页", "影子库"),
            ("TC-T017-02", "visual", "登录页截图", "1920 dark", "与基线一致", "固定数据"),
            ("TC-T017-03", "visual", "主布局截图", "1440 light", "与基线一致", "固定数据"),
            ("TC-T017-04", "e2e", "响应式", "1366 视口", "无横向滚动", "固定数据"),
        ],
        "visual": "登录/布局/导航截图（Web）。",
        "risks": "MUI 主题差异；截图不稳定。",
    },
    {
        "id": "T-018",
        "title": "Web 交易驾驶舱/期权链/Greeks",
        "phase": "M3",
        "deps": "T-017, T-009",
        "status": "DONE",
        "goal": "实现交易驾驶舱：行情、期权链、波动率曲面、Greeks、订单/成交、PNL。",
        "scope": ["驾驶舱布局", "期权链表格", "IV 曲面/微笑", "Greeks 仪表盘", "订单/成交", "实时更新"],
        "out": ["不做管理配置页"],
        "deliverables": ["驾驶舱页面", "图表组件", "截图基线", "测试"],
        "design": "MUI + ECharts/lightweight-charts；虚拟滚动；1–10Hz 更新；synthetic 标记。",
        "acceptance": [
            "期权链正确渲染",
            "波动率曲面/Greeks 显示",
            "订单/成交实时更新",
            "三视口截图通过",
        ],
        "tests": [
            ("TC-T018-01", "visual", "驾驶舱", "1920 dark", "与基线一致", "影子库"),
            ("TC-T018-02", "visual", "期权链", "1440 light", "与基线一致", "synthetic 链"),
            ("TC-T018-03", "e2e", "实时更新", "Sim 成交", "订单/持仓变化", "Sim"),
            ("TC-T018-04", "perf", "表格滚动", "1000 行期权", "无明显卡顿", "压测数据"),
        ],
        "visual": "驾驶舱/期权链/曲面/Greeks 截图（Web）。",
        "risks": "图表性能；数据更新抖动。",
    },
    {
        "id": "T-019",
        "title": "Web 管理页（配置/部署/监控）",
        "phase": "M3",
        "deps": "T-017, T-014, T-015",
        "status": "DONE",
        "goal": "实现策略/指标配置、部署、监控、手工交易、账号资金、审计、拓扑页面。",
        "scope": ["配置页", "部署页", "监控页", "手工交易", "账号资金", "审计", "拓扑"],
        "out": ["不做桌面端"],
        "deliverables": ["管理页面", "截图基线", "E2E 测试"],
        "design": "MUI 表单/表格；Schema 生成表单；部署 diff；告警中心。",
        "acceptance": [
            "配置 CRUD",
            "部署/回滚",
            "监控/告警",
            "手工交易",
            "截图通过",
        ],
        "tests": [
            ("TC-T019-01", "e2e", "策略配置", "新建/编辑/保存", "版本更新", "影子库"),
            ("TC-T019-02", "e2e", "部署", "点击部署", "状态 ACTIVE", "测试 Runtime"),
            ("TC-T019-03", "visual", "监控页", "1920 dark", "与基线一致", "固定数据"),
            ("TC-T019-04", "visual", "手工交易页", "1440 light", "与基线一致", "固定数据"),
        ],
        "visual": "配置/部署/监控/手工/审计/拓扑截图。",
        "risks": "表单复杂；权限遗漏。",
    },
    {
        "id": "T-020",
        "title": "CTP Adapter（国盛 CTP）",
        "phase": "M4",
        "deps": "T-002, T-003, T-004",
        "status": "DONE",
        "goal": "实现 C++ CTP Adapter，连接国盛 CTP 柜台，提供行情/报单/撤单/查询，经 Aeron+SBE 与 ORS Core 通信。",
        "scope": ["登录/认证/结算", "MD 订阅", "报单/撤单", "资金/持仓/合约查询", "重连", "查询限流"],
        "out": ["不实现策略", "不做风控"],
        "deliverables": ["ctp-adapter", "config", "Aeron/SBE", "联调报告"],
        "design": "独立进程；回调只入队；查询串行；双登录保护；断线重连。",
        "acceptance": [
            "国盛 CTP 登录成功",
            "行情订阅成功",
            "报单/撤单回报正确",
            "资金/持仓查询正确",
            "重连不双登录",
        ],
        "tests": [
            ("TC-T020-01", "integration", "登录", "国盛评测 CTP", "登录成功", "凭据"),
            ("TC-T020-02", "integration", "行情", "订阅 au/ag 期货+期权", "收到 tick", "评测盘"),
            ("TC-T020-03", "integration", "报单/撤单", "下 1 手限价", "回报正确", "评测盘"),
            ("TC-T020-04", "integration", "查询", "资金/持仓", "与柜台一致", "评测盘"),
            ("TC-T020-05", "chaos", "断线重连", "断网/重启", "重连且无双登录", "测试"),
        ],
        "visual": "CTP 会话时间线、Gateway 拓扑、对账截图。",
        "risks": "国盛兼容性；CTP 细节；双登录。",
    },
    {
        "id": "T-021",
        "title": "New ORS Core（期货+期权）",
        "phase": "M4",
        "deps": "T-020, T-012",
        "status": "DONE",
        "goal": "实现 Java ORS Core：期货/期权合约、订单路由、OMS、账户/持仓/保证金、查询、健康。",
        "scope": ["Instrument Registry", "Option Chain", "Order Router", "Account/Position", "Query", "Health"],
        "out": ["不做策略", "不做前端"],
        "deliverables": ["ors-core", "API", "测试", "联调报告"],
        "design": "期权一等公民；多交易所 Adapter；订单/持仓账本；账户查询。",
        "acceptance": [
            "期权合约可查询/订阅",
            "期货/期权订单路由正确",
            "持仓/资金一致",
            "健康/指标可观测",
        ],
        "tests": [
            ("TC-T021-01", "integration", "期权合约", "查询 au 期权链", "合约/字段正确", "CTP"),
            ("TC-T021-02", "integration", "订单路由", "期货/期权各下 1 手", "回报正确", "CTP"),
            ("TC-T021-03", "integration", "持仓/资金", "成交后查询", "与 CTP 一致", "CTP"),
            ("TC-T021-04", "integration", "多交易所", "SHFE/CFFEX", "路由到正确 Adapter", "测试"),
        ],
        "visual": "ORS 仪表盘、合约树、对账截图。",
        "risks": "期权规则；保证金；多交易所差异。",
    },
    {
        "id": "T-022",
        "title": "并行验证与对账",
        "phase": "M4",
        "deps": "T-021, T-015",
        "status": "DOING",
        "goal": "新旧系统并行运行，对账订单/成交/持仓/资金/PNL，形成切换依据。",
        "scope": ["并行配置", "逐笔对账", "差异分类", "报表", "切换门禁"],
        "out": ["不做自动切换"],
        "deliverables": ["对账工具", "报表", "切换 checklist"],
        "design": "不同账户/柜台避免互踢；按 orderId/tradeId/时间对账；差异可追踪。",
        "acceptance": [
            "订单/成交逐笔对齐",
            "持仓/资金一致",
            "差异有分类和负责人",
            "切换门禁通过",
        ],
        "tests": [
            ("TC-T022-01", "integration", "订单对账", "同策略双跑", "订单一致", "模拟/评测"),
            ("TC-T022-02", "integration", "持仓对账", "收盘", "持仓一致", "CTP"),
            ("TC-T022-03", "integration", "资金对账", "收盘", "余额/保证金一致", "CTP"),
            ("TC-T022-04", "report", "差异报告", "注入差异", "报告能定位", "测试"),
        ],
        "visual": "对账仪表盘、差异明细截图。",
        "risks": "双登录；账户隔离；时间偏差。",
    },
    {
        "id": "T-023",
        "title": "Electron Desktop Shell",
        "phase": "M5",
        "deps": "T-017",
        "status": "DOING",
        "goal": "实现 Electron 桌面壳：多窗口/多显示器/托盘/全局快捷键/声音告警/系统通知。",
        "scope": ["main/preload", "多窗口", "窗口布局持久化", "托盘", "globalShortcut", "声音/通知"],
        "out": ["不做离线/更新（T-024）"],
        "deliverables": ["desktop 应用", "安装包", "截图基线", "测试"],
        "design": "contextIsolation/sandbox；preload 白名单；窗口状态持久化；macOS 权限引导。",
        "acceptance": [
            "Windows/macOS 启动",
            "多窗口/布局恢复",
            "托盘/快捷键/声音",
            "截图通过",
        ],
        "tests": [
            ("TC-T023-01", "e2e", "启动", "Windows/macOS", "主窗口显示", "安装包"),
            ("TC-T023-02", "e2e", "多窗口", "打开期权链/下单窗口", "独立窗口", "桌面"),
            ("TC-T023-03", "e2e", "托盘/快捷键", "最小化/热键", "行为正确", "桌面"),
            ("TC-T023-04", "visual", "桌面驾驶舱", "1600x1000 dark", "与基线一致", "影子库"),
        ],
        "visual": "桌面多窗口/托盘/快捷键提示截图。",
        "risks": "macOS 权限；窗口布局；打包。",
    },
    {
        "id": "T-024",
        "title": "离线缓存与更新服务器",
        "phase": "M5",
        "deps": "T-023, T-013",
        "status": "DOING",
        "goal": "实现 Electron 离线只读 SQLite 缓存、内网更新服务器（190:8443）与迁移脚本。",
        "scope": ["SQLite schema", "缓存同步", "离线模式", "electron-updater", "manifest", "publish/verify/migrate"],
        "out": ["不做离线下单"],
        "deliverables": ["offline 模块", "update-server", "迁移脚本", "测试"],
        "design": "服务端权威；断线只读；更新地址由控制面下发；签名校验；迁移不改客户端。",
        "acceptance": [
            "断线可查看缓存",
            "断线禁止下单",
            "内网更新/回滚成功",
            "迁移脚本可切换服务器",
        ],
        "tests": [
            ("TC-T024-01", "e2e", "离线只读", "断网", "显示离线/禁止下单", "桌面"),
            ("TC-T024-02", "e2e", "重连", "恢复网络", "增量同步", "桌面"),
            ("TC-T024-03", "e2e", "更新", "发布新版本", "升级成功", "内网"),
            ("TC-T024-04", "e2e", "迁移", "执行 migrate.sh", "新服务器可用", "测试机"),
        ],
        "visual": "离线模式/更新进度/迁移报告截图。",
        "risks": "更新签名；迁移中断；缓存一致性。",
    },
    {
        "id": "T-026",
        "title": "影子库与测试数据",
        "phase": "M1",
        "deps": "T-001",
        "status": "DOING",
        "goal": "建立独立影子库、schema、种子数据与一键重置/校验脚本，保证测试不污染开发/生产库。",
        "scope": [
            "Shadow PostgreSQL schema",
            "用户/账户/合约/策略/订单/持仓/审计种子",
            "reset/seed/verify 脚本",
            "数据库名 _shadow 安全检查",
        ],
        "out": ["不做 Control Plane 业务 API", "不做生产库迁移"],
        "deliverables": [
            "tools/db/schema-shadow.sql",
            "tests/seed/shadow-seed.sql",
            "tools/db/reset-shadow.sh",
            "tools/db/seed-shadow.sh",
            "tools/db/verify-shadow.sh",
        ],
        "design": "数据库名必须以 _shadow 结尾；reset 会 drop/create；种子全部 TEST_ONLY。",
        "acceptance": [
            "一键 reset 成功",
            "种子行数符合预期",
            "非 _shadow 库拒绝操作",
            "可重复执行",
        ],
        "tests": [
            ("TC-T026-01", "db", "重置影子库", "执行 reset-shadow.sh", "表结构+种子创建", "本地 PostgreSQL"),
            ("TC-T026-02", "db", "行数校验", "执行 verify-shadow.sh", "users=3/accounts=2/instruments=7/orders=4", "seed"),
            ("TC-T026-03", "security", "非法库名", "QF_PG_DB=bad_database_name 执行", "拒绝", "测试"),
            ("TC-T026-04", "db", "重复 reset", "连续执行两次", "第二次成功", "测试"),
        ],
        "visual": "verify 输出表格截图。",
        "risks": "误连生产库；种子与 schema 漂移。",
    },
    {
        "id": "T-027",
        "title": "模拟交易所（CTP Adapter 接口）",
        "phase": "M4",
        "deps": "T-020, T-005, T-007, T-026",
        "status": "DOING",
        "goal": "在 CTP Adapter 的 CtpSession 接口下实现可配置的模拟交易所：基于真实回放数据加随机抖动，异步返回行情/报单/撤单/查询，行为尽量贴近真实交易所。",
        "scope": [
            "SimulatedCtpSession 实现 CtpSession",
            "Replay 驱动的行情生成 + 随机抖动",
            "价格-时间优先撮合、部分成交、排队",
            "异步回调与随机延迟队列",
            "报单/撤单/查询/资金/持仓模拟",
            "拒单/断线/重连/限流故障注入",
            "按交易所配置 tick/lot/乘数/涨跌停/交易时段",
            "固定 seed 可复现",
        ],
        "out": [
            "不复刻交易所内部隐藏流动性",
            "不复刻 CTP 二进制 wire protocol",
            "不做真实结算/行权交割",
            "不替代真实 CTP 联调",
        ],
        "deliverables": [
            "ctp-adapter/src/sim_exchange.h/.cpp",
            "sim-exchange.yaml 配置",
            "C++ 单元/集成测试",
            "行为差异与限制报告",
        ],
        "design": "模拟器在 CtpSession 内运行；行情/回报走独立事件队列，按随机延迟投递；撮合价格-时间优先；配置驱动规则；固定 seed 可复现。",
        "acceptance": [
            "模拟登录/订阅/报单/撤单/查询可用",
            "行情基于真实 tick 并可加抖动",
            "异步回报有可配置延迟",
            "限价/市价/FAK/FOK/DAY/部分成交行为可验证",
            "拒单/断线/重连可注入",
            "固定 seed 重复运行结果一致",
        ],
        "tests": [
            ("TC-T027-01", "unit", "登录/订阅", "模拟会话登录并订阅 au/ag", "READY 且收到 tick", "replay fixture"),
            ("TC-T027-02", "unit", "限价单成交", "买价 >= 卖一", "成交回报+持仓", "模拟盘口"),
            ("TC-T027-03", "unit", "部分成交", "大单 vs 薄盘口", "多次成交/剩余挂单", "模拟盘口"),
            ("TC-T027-04", "unit", "FAK/FOK", "FAK 部分可成/FOK 不可全成", "FAK 剩撤/FOK 全撤", "模拟盘口"),
            ("TC-T027-05", "unit", "撤单", "挂单后撤单", "CANCELED 回报", "模拟盘口"),
            ("TC-T027-06", "unit", "异步延迟", "配置 p50/p99", "回报延迟落在区间", "seed"),
            ("TC-T027-07", "unit", "拒单", "价格越界/数量越限", "REJECTED+原因", "模拟规则"),
            ("TC-T027-08", "chaos", "断线重连", "模拟断线后重连", "重连成功且无重复回报", "故障注入"),
            ("TC-T027-09", "unit", "查询", "资金/持仓查询", "与成交一致", "模拟账户"),
            ("TC-T027-10", "unit", "可复现", "同 seed 跑两次", "成交/回报完全一致", "seed=42"),
            ("TC-T027-11", "unit", "5 档盘口", "扫 10@100.00+15@100.02", "成交 25，均价 100.012", "模拟盘口"),
            ("TC-T027-12", "unit", "u50 回放", "读取 ad2605 并 FAK 下单", "5 档数据/成交正确", "u50 fixture"),
            ("TC-T027-13", "unit", "SHFE 规则", "非法 tick/lot/涨跌停", "REJECTED+原因", "规则表"),
            ("TC-T027-14", "unit", "乘数/手续费", "au 买入 1 手@100", "余额 899,990，手续费 10", "规则表"),
            ("TC-T027-15", "chaos", "强制断线", "下单后断线并重连", "DOWN→READY", "故障注入"),
            ("TC-T027-16", "unit", "期权撮合", "au2612C920 买 2 手", "FILLED/持仓+2", "模拟期权"),
            ("TC-T027-17", "unit", "队列概率", "restingFillProbability=0", "挂单不成交", "seed"),
            ("TC-T027-18", "unit", "条件单", "LAST_GE 触发", "触发后成交", "模拟盘口"),
            ("TC-T027-19", "unit", "保证金", "au 买 1 手@100", "保证金 9,999", "规则表"),
            ("TC-T027-20", "unit", "结算", "settle() 盯市", "已实现 PNL/余额正确", "模拟盘口"),
        ],
        "visual": "会话时间线、订单/成交回报、延迟分布图。",
        "risks": "与真实交易所细节偏差；随机延迟导致测试不稳定；期权保证金/行权规则复杂。",
    },
    {
        "id": "T-025",
        "title": "性能、稳定性与试点",
        "phase": "M6",
        "deps": "所有",
        "status": "DOING",
        "goal": "完成压测、长稳、故障注入、影子模式、小资金试点与 Runbook。",
        "scope": ["JMH/HDR", "GC/内存", "长稳", "故障注入", "影子", "试点", "回滚演练"],
        "out": ["不做全量上线"],
        "deliverables": ["性能报告", "稳定性报告", "试点报告", "Runbook"],
        "design": "固定硬件/数据；可重复；对比 C++ 基线；门禁明确。",
        "acceptance": [
            "内部 p99 < 100µs",
            "连续 5 个交易日无重大故障",
            "对账无差异",
            "回滚演练成功",
        ],
        "tests": [
            ("TC-T025-01", "perf", "延迟", "10 万 tick", "p99 达标", "压测数据"),
            ("TC-T025-02", "perf", "吞吐", "持续 1 小时", "无丢包/积压", "压测"),
            ("TC-T025-03", "chaos", "故障注入", "kill/断网/磁盘慢", "可恢复/告警", "测试"),
            ("TC-T025-04", "pilot", "影子/小资金", "一个交易日", "对账一致", "评测/小资金"),
        ],
        "visual": "性能仪表盘、长稳曲线、试点日报截图。",
        "risks": "生产事故；数据膨胀；回滚失败。",
    },
]


def safe_filename(task):
    return f"{task['id']}-{task['title'].replace('/', '-').replace(' ', '-')}.md"


def render_index():
    lines = ["# 任务索引\n",
             "- 每个任务一个文档，文档内包含测试用例与可视化验证",
             "- 状态：`TODO` / `DOING` / `DONE` / `BLOCKED`",
             "- **P0 技术验证门禁**：`docs/validation/P0-技术验证.md`（M0 完成后开始）",
             "- 完成必须更新状态、附验证证据、更新里程碑\n",
             "| ID | 任务 | 阶段 | 状态 | 文档 |",
             "|---|---|---|---|---|"]
    for task in TASKS:
        lines.append(f"| {task['id']} | {task['title']} | {task['phase']} | {task.get('status', 'TODO')} | [{task['id']}]({safe_filename(task)}) |")
    lines.append("")
    lines.append("---\n")
    lines.append("## 任务文档模板\n")
    lines.append("```markdown")
    lines.append("# T-xxx 标题\n")
    lines.append("- 状态：TODO")
    lines.append("- 阶段：Mx")
    lines.append("- 依赖：")
    lines.append("- 负责人：AI\n")
    lines.append("## 1. 目标")
    lines.append("## 2. 范围（做/不做）")
    lines.append("## 3. 交付物")
    lines.append("## 4. 设计要点")
    lines.append("## 5. 验收标准")
    lines.append("## 6. 测试用例")
    lines.append("## 7. 可视化验证")
    lines.append("## 8. 风险")
    lines.append("## 9. DoD")
    lines.append("- [ ] 代码/文档已提交")
    lines.append("- [ ] 已 commit 并 push 到 origin")
    lines.append("- [ ] 测试用例全部通过")
    lines.append("- [ ] 可视化证据已归档")
    lines.append("```")
    lines.append("")
    return "\n".join(lines)


def render(task):
    done = task.get("status", "TODO") == "DONE"
    mark = "x" if done else " "
    lines = []
    lines.append(f"# {task['id']} {task['title']}\n")
    lines.append(f"- 状态：{task.get('status', 'TODO')}")
    lines.append(f"- 阶段：{task['phase']}")
    lines.append(f"- 依赖：{task['deps']}")
    lines.append(f"- 负责人：AI\n")
    lines.append("## 1. 目标\n")
    lines.append(task["goal"] + "\n")
    lines.append("## 2. 范围\n")
    lines.append("### 做\n")
    for item in task["scope"]:
        lines.append(f"- {item}")
    lines.append("\n### 不做\n")
    for item in task["out"]:
        lines.append(f"- {item}")
    lines.append("\n## 3. 交付物\n")
    for item in task["deliverables"]:
        lines.append(f"- {item}")
    lines.append("\n## 4. 设计要点\n")
    lines.append(task["design"] + "\n")
    lines.append("## 5. 验收标准\n")
    for item in task["acceptance"]:
        lines.append(f"- [{mark}] {item}")
    lines.append("\n## 6. 测试用例\n")
    lines.append("| 用例 ID | 类型 | 场景 | 步骤 | 期望结果 | 测试数据 |")
    lines.append("|---|---|---|---|---|---|")
    for tc in task["tests"]:
        lines.append(f"| {tc[0]} | {tc[1]} | {tc[2]} | {tc[3]} | {tc[4]} | {tc[5]} |")
    lines.append("\n## 7. 可视化验证\n")
    lines.append(task["visual"] + "\n")
    lines.append("## 8. 风险\n")
    lines.append(task["risks"] + "\n")
    lines.append("## 9. DoD\n")
    lines.append(f"- [{mark}] 代码/文档已提交")
    lines.append(f"- [{mark}] 已 commit 并 push 到 origin")
    lines.append(f"- [{mark}] 测试用例全部通过")
    lines.append(f"- [{mark}] 可视化证据已归档")
    lines.append(f"- [{mark}] 任务状态更新为 DONE")
    lines.append(f"- [{mark}] 里程碑验收清单已更新")
    lines.append("")
    return "\n".join(lines)


def main():
    TASKS_DIR.mkdir(parents=True, exist_ok=True)
    for task in TASKS:
        path = TASKS_DIR / safe_filename(task)
        path.write_text(render(task), encoding="utf-8")
        print(path.relative_to(ROOT))
    index_path = TASKS_DIR / "README.md"
    index_path.write_text(render_index(), encoding="utf-8")
    print(index_path.relative_to(ROOT))


if __name__ == "__main__":
    main()
