# CTP Adapter

薄 C++ 进程，负责 CTP 登录/行情/报单/撤单/查询，经 Aeron + SBE 与 ORS Core 通信。

## 配置

复用 quantlink-trading 的 `ors_server.cfg` 键名：

```ini
FRONT_ADDR_ORS = tcp://...
FRONT_ADDR_MD  = tcp://...
BROKER_ID      = ...
INVESTOR_ID    = ...
INVESTOR_ID_SHFE / DCE / ZCE / CFFEX = ...
PASSWORD       = ...
AUTH_CODE      = ...
APP_ID         = ...
PRODUCTION_MODE = 1
```

真实配置放在仓库外，例如 `~/.quantlink-fin/ors_server.cfg`，不要提交。

## 当前状态

- `--simulate`：非交易时间/CI 用，加载配置并完成登录/订阅/下单/查询模拟。
- 实盘 CTP：需要 Linux + CTP SDK，后续接入 `CtpSession` 实现。

## 实盘编译（Linux）

```bash
CTP_HOME=/opt/finrobot/ors/third_party/ctp/linux bash tools/build_ctp_live.sh
.tools/bin/qf-ctp-live --config ~/.quantlink-fin/ors_server.cfg
```

非交易时间请加 `--simulate`。

## 运行

```bash
bash tools/run_ctp_sim.sh
```

或：

```bash
.tools/bin/qf-ctp-adapter \
  --config ~/.quantlink-fin/ors_server.cfg \
  --simulate \
  --instrument au2612 --instrument ag2612
```

## Aeron 直连订单（P0）

runner 直接发布 SBE `OrderRequest` 到 ORS 订单流；CTP Adapter 解码后
调用 CTP，并把 `OrderUpdate` / `Trade` 写回对应 update/trade 流。

`OrderRequest` / `OrderUpdate` / `Trade` 均包含：

```text
requestId
strategyKey
```

`requestId` 用于 HTTP/审计/订单/成交/告警关联；`strategyKey` 用于
成交归属 `strategy_positions`。

构建（Linux，带 Aeron C++ 头文件和 libaeron）：

```bash
CTP_HOME=/opt/finrobot/ors/third_party/ctp/linux \
AERON_SRC=/opt/quantlink-fin/aeron-src \
AERON_RUNTIME=/opt/quantlink-fin/aeron-runtime \
bash tools/build_ctp_aeron.sh
```
