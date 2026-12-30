# 策略组的结构与三条处理流程 {#volrev-flows}

40 个子策略共用一个策略线程。**整链评估一轮走完 40 个合约，期间到达的回报和成交在事件队列里等候。**

- 整链评估先算完全部合约的波动率，再逐个判断信号并发单。
- 委托回报只决定在途订单和额度何时释放。
- 成交更新持仓和费用，并触发对冲检查。

@answer scope="vol_reversion 策略 · 默认参数 · 一条链 40 个合约"
@meta locale=zh-CN feedback_links=false

## 各模块怎么连接？ {#p-structure span=12}

@diagram architecture id=structure-map source=structure.json title="策略组内各模块的联系"

## 每秒一次的整链评估经过哪些步骤？ {#p-scan span=12}

@diagram workflow id=scan-flow source=scan.json title="每秒一次的整链评估"

| 阶段 | 40 个合约怎么处理 |
| --- | --- |
| 算波动率和半价差 | 先把 40 个全部算完，再算整条链的半价差；此时还没有发单 |
| 判断信号并发单 | 一个接一个；前一个发单后不等回报，直接判断下一个 |
| 评估结束 | 检查到期的持仓是否该平仓，再回到事件队列 |

@callout level=note title="顺序不固定"
| 代码按哈希表顺序遍历合约，不保证从 1 号到 40 号，也不按行权价排序。 |

## 委托回报到了怎么处理？ {#p-status span=12}

@diagram workflow id=status-flow source=status.json title="委托回报的流程"

委托回报不改持仓，也不直接触发对冲。如果释放的是对冲单，下一笔相关行情会重新检查对冲。

## 成交到了怎么处理？ {#p-trade span=12}

@diagram workflow id=trade-flow source=trade.json title="成交的流程"

委托回报和成交是两条流，先后不固定。哪一个后到，就由哪一个完成释放。
