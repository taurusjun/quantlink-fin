# T-020 CTP Adapter — 阶段证据

- 日期：2026-11-06
- 状态：DOING（模拟模式 PASS；实盘待交易时段）
- 配置键来自 quantlink-trading `ors_server.cfg`

## 已完成

- C++ `CtpConfig` 解析全部 CTP 键
- 秘钥脱敏日志
- `CtpSession` 接口 + `SimCtpSession`
- 登录/订阅/下单/撤单/资金/持仓模拟
- `tools/run_ctp_sim.sh`

## 验证

```text
ctp config/sim test OK
[ctp] config loaded: trader=tcp://127.0.0.1:34205 md=tcp://127.0.0.1:34213 broker=9999 investor=000001 production=0 authCode=*** appId=***
[ctp] mode=simulation (non-trading hours)
[ctp] login ok, state=3
[ctp] subscribed 2 instruments
[ctp] order 1 au2612 status=FILLED filled=1 avg=918.42
[ctp] account balance=999082 available=999082
[ctp] position au2612 long=1 short=0
```

## 待完成

- 实盘 CTP SPI 实现（Linux）
- Aeron + SBE 发布/订阅
- 断线重连/双登录保护
- 交易时段联调
