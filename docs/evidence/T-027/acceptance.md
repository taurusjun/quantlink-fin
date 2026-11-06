# T-027 模拟交易所验收测试

- 命令：`bash tools/run_sim_exchange_acceptance.sh`
- 结果：**20/20 PASS**

| 用例 | 场景 | 验证点 | 结果 |
|---|---|---|---|
| TC-T027-01 | 登录/订阅 | READY、tick 进入盘口 | PASS |
| TC-T027-02 | 限价成交 | BUY 穿价 → FILLED 1 手 | PASS |
| TC-T027-03 | 部分成交 | 2 手成交、3 手剩余；补量后 5 手全成 | PASS |
| TC-T027-04 | FAK/FOK | FAK 部分成交剩余撤；FOK 不足全撤 | PASS |
| TC-T027-05 | 撤单 | DAY 挂单撤单 → CANCELED | PASS |
| TC-T027-06 | 异步延迟 | 延迟在配置区间内 | PASS |
| TC-T027-07 | 拒单 | rejectRate=1.0 → REJECTED | PASS |
| TC-T027-08 | 断线重连 | DOWN → login → READY → 重新订阅 | PASS |
| TC-T027-09 | 资金/持仓查询 | 成交后余额下降、持仓 long=2 | PASS |
| TC-T027-10 | 固定 seed | 同 seed 两次成交/回报一致 | PASS |
| TC-T027-11 | 5 档盘口 | 扫 10@100.00 + 15@100.02，均价 100.012 | PASS |
| TC-T027-12 | u50 CSV | 读取 ad2605，5 档盘口，FAK 成交 | PASS |
| TC-T027-13 | SHFE 规则 | tick/lot/涨跌停不合规拒单 | PASS |
| TC-T027-14 | 乘数/手续费 | 100×1000，手续费 10，余额 899,990 | PASS |
| TC-T027-15 | 故障注入 | 下单后强制断线，重新登录 READY | PASS |
| TC-T027-16 | 期权撮合 | au2612C920 买 2 手成交 | PASS |
| TC-T027-17 | 队列概率 | `restingFillProbability=0` 时挂单不成交 | PASS |
| TC-T027-18 | 条件单 | LAST_GE 触发后成交 | PASS |
| TC-T027-19 | 保证金 | 买 1 手 au，保证金 9,999 | PASS |
| TC-T027-20 | 结算 | 结算盯市 -10，余额/保证金不变 | PASS |

实测输出：

```text
[PASS] TC-T027-01 登录/订阅
[PASS] TC-T027-02 限价成交
[PASS] TC-T027-03 部分成交
[PASS] TC-T027-04 FAK/FOK
[PASS] TC-T027-05 撤单
[PASS] TC-T027-06 异步延迟 (26ms)
[PASS] TC-T027-07 拒单
[PASS] TC-T027-08 断线重连
[PASS] TC-T027-09 资金/持仓查询
[PASS] TC-T027-10 固定 seed 可复现
[PASS] TC-T027-11 5 档盘口扫单
[PASS] TC-T027-12 u50 CSV 回放
[PASS] TC-T027-13 SHFE 规则拒单
[PASS] TC-T027-14 乘数/手续费
[PASS] TC-T027-15 故障注入断线
[PASS] TC-T027-16 期权撮合
[PASS] TC-T027-17 队列成交概率
[PASS] TC-T027-18 条件单触发
[PASS] TC-T027-19 保证金计算
[PASS] TC-T027-20 结算
ACCEPTANCE PASSED: 20/20
```
