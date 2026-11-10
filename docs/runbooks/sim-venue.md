# Sim Venue 运行手册

## 组成

```text
quantlink-fin-sim-venue.service
  → /opt/quantlink-fin/sim-venue/bin/sim-venue
  → /etc/quantlink-fin/sim-venue.env
  → /var/lib/quantlink-fin/sim-venue/
```

## 启动 / 停止

```bash
systemctl start quantlink-fin-sim-venue
systemctl stop quantlink-fin-sim-venue
systemctl status quantlink-fin-sim-venue
journalctl -u quantlink-fin-sim-venue -f
```

## 配置

```text
QF_SIM_VENUE_ID
QF_SIM_VENUE_ACCOUNT
QF_SIM_VENUE_CASH
QF_SIM_VENUE_AERON_DIR
QF_SIM_VENUE_STATE_DIR
QF_SIM_VENUE_ORDER_CHANNEL / STREAM
QF_SIM_VENUE_CANCEL_CHANNEL / STREAM
QF_SIM_VENUE_UPDATE_CHANNEL / STREAM
QF_SIM_VENUE_TRADE_CHANNEL / STREAM
QF_SIM_VENUE_MD_CHANNEL / STREAM
```

同机 Phase 1：

```text
channel = aeron:ipc
streams = 3120 / 3121 / 3122 / 3123
md = 1001
```

独立主机 Phase 2：

```text
order/cancel/update/trade/md channel = aeron:udp?endpoint=<peer>:<port>
```

## 状态恢复

```text
snapshot.json   原子快照
journal.jsonl   状态 journal

启动时选择 sequence 最大的有效状态
```

snapshot v2 会保存净持仓和 today/yesterday 四个持仓桶；加载 v1 旧快照时，
缺失的桶按 today 持仓恢复，兼容升级。

手工恢复：

```bash
ls -l /var/lib/quantlink-fin/sim-venue-simvenue/
# 不要手工编辑 snapshot；损坏时保留文件并联系运维
```

## 验收

```text
1. service active
2. order/update/trade publication 有订阅者
3. 手工单经控制面 route 到 venue
4. OrderUpdate / Trade 回到控制面
5. 重启后 sequence/orders/positions 恢复
```

## 24×7

Sim Venue 是模拟交易所，不受真实交易日历/交易时段限制。

```text
venue_type = SIM
  → Control Plane 跳过日历/时段门禁
  → Runner risk snapshot calendarRequired=false
  → CTP / SimNow / SimShengli 仍走真实日历
```

TIF 说明：

- `DAY` 在 24×7 模拟中不会自动跨日撤销，会保留到成交或撤单。
- `CLOSE_YESTERDAY` 只有在快照或种子数据中存在 yesterday 桶时可用。
- 资金口径是现金账户：开仓扣/加名义本金，平仓回补名义本金并计手续费；
  `equity = cash + 持仓市值`。不是期货保证金账户模型。

Pair Runner 如需在周末运行，需在策略配置中设置：

```text
trading247=true
```

## 注意

```text
- 不要和 SimLocal 使用同一组 stream/channel 同时跑同一账户
- 一个 account 只能有一个 ACTIVE ORS
- health.json 由 SimVenue 每秒更新，Control Plane 通过 system/status 读取
```

## 健康与场所对账

```bash
curl -s -u "$QF_USER:$QF_PASS" \
  http://127.0.0.1:18081/api/v1/system/status | jq '.simVenue'
curl -s -u "$QF_USER:$QF_PASS" \
  http://127.0.0.1:18081/api/v1/reconciliation/venue | jq .
```

`simVenue.sequenceGap` 是 journal 恢复时检测到的序号缺口；`journalLagMs` 同步写入为 0；
`lastEventAgeMs` 空闲时增大是正常的。`available=false` 或 `venueReconciliationPass=false`
时，SimVenue Runner 会拒绝新增风险订单。

## 受控切换 / 回滚

前提：新旧 deployment 均已创建，且目标账户只有一个 ACTIVE ORS。

```bash
export QF_CONTROL_URL=http://127.0.0.1:18081
export QF_CONTROL_USER=test_admin
export QF_CONTROL_PASSWORD=test

# 旧 owner -> 新 owner
tools/sim-venue/cutover.sh <oldDeploymentId> <newDeploymentId>

# 回滚
tools/sim-venue/rollback.sh <newDeploymentId> <oldDeploymentId>
```

切换前先确认旧策略无未完成订单/持仓，并确认 `reconciliation/venue` 为 0 差异。
