# T-020 CTP 实盘 Smoke

- 运行时间：**交易时段**
- 默认：**只读**（登录/订阅/资金/持仓）
- 下单：必须显式 `QF_CTP_ORDER=1`，且人工确认

## 命令

```bash
CTP_HOME=/opt/finrobot/ors/third_party/ctp/linux \
  bash tools/ctp_live_smoke.sh
```

只读输出应包含：

```text
[ctp] mode=live CTP
[ctp] login ready frontId=... sessionId=...
[ctp] subscribed au2612
[ctp] subscribed ag2612
[ctp] read-only: no order sent (add --order to send)
[ctp] account balance=... available=...
[ctp] position ...
```

## 单手测试

```bash
QF_CTP_ORDER=1 bash tools/ctp_live_smoke.sh
```

仅限交易时段、人工确认、1 手、最小合约。

## 配置

`~/.quantlink-fin/ors_server.cfg`，前置 `222.71.253.5:34205/34213`，
BrokerID 88888，InvestorID 99000943，PRODUCTION_MODE=0。
