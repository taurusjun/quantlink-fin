# SBE schema v0

- 文件：`quantlink-fin-sbe.xml`
- Schema ID：1
- Version：0
- 语义版本：0.1.0

## 消息

| ID | 消息 | 用途 |
|---|---|---|
| 1 | Instrument | 期货/期权合约 |
| 2 | MarketData | 行情（最多 5 档） |
| 3 | OrderRequest | 新订单请求 |
| 4 | OrderUpdate | 订单状态 |
| 5 | Trade | 成交 |
| 6 | AccountSnapshot | 资金快照 |
| 7 | PositionSnapshot | 持仓快照 |
| 8 | GatewayHealth | 网关健康 |
| 20 | OrderRequestV2 | V2 下单请求（fencing/generation/epoch） |
| 21 | OrderUpdateV2 | V2 订单回报 |
| 22 | TradeV2 | V2 成交 |
| 23 | CancelRequestV2 | V2 撤单 |
| 24 | PositionSnapshotV2 | V2 持仓快照 |
| 30 | CentreFrame | 报价中枢帧（每链每分钟，33 §4.2） |
| 31 | InstantCurveFrame | 即时 C 曲线帧（每次重拟合，至少 5 秒一帧，33 §4.4） |

## 规则

- 字段只追加，不删除、不重排
- 消息头包含 schemaId/version
- Java/C++ 生成代码必须做互操作测试
- 期权通过 `Instrument.type=OPTION` + `underlyingId/strike/expiry/callPut` 表达
- 价格单位：double；订单价格可另用 scaled long（后续优化）

## 生成

```bash
# 安装 SBE 工具后
java -jar sbe-all.jar \
  -Dsbe.target.language=Java \
  -Dsbe.output.dir=backend/shared/sbe/src/main/java \
  abi/sbe/quantlink-fin-sbe.xml

java -jar sbe-all.jar \
  -Dsbe.target.language=Cpp \
  -Dsbe.output.dir=ctp-adapter/include/generated \
  abi/sbe/quantlink-fin-sbe.xml
```
