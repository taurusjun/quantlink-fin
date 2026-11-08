# T-025 热路径指标与 3 分钟 soak 证据

执行日期：2026-11-08
环境：SimLocal / Aeron 直连 / 4 vCPU

## 热路径指标

Pair runner 最新指标：

```text
tickToDecisionP50Ns = 976,567
tickToDecisionP99Ns = 4,921,724   (< 5ms)
decisionToOrderP50Ns = 1,051,941
decisionToOrderP99Ns = 3,065,397
aeronBackpressure = 0
runnerQueueDepth = 0
controlPlaneLagMs = 1
```

OPT runner 同期：

```text
tickToDecisionP50Ns ≈ 1.1ms
decisionToOrderP99Ns ≈ 6.3ms
aeronBackpressure = 0
controlPlaneLagMs = 1~2ms
```

## Soak

```bash
/opt/quantlink-fin/tools/soak-simlocal.sh 180 10
```

结果：

```text
samples=18
failures=0
control-plane/runtime-agent/sim-exchange/sim-feed = active
reconciliation = true:0 throughout
orders 114 → 121 during sample
```

说明：完整 1 小时/5 个交易日长稳仍需在交易时段或更长时间窗口执行；
本次为可重复的非交易时段 soak 样本。
