# 系统告警 Runbook

## latency
检查 runner p99、控制面 lag、Aeron 队列；先暂停新单，确认没有持续背压。

## queue
检查 Runner 队列与消费线程；持续增长时停止策略、保留撤单通道。

## funds
检查 accounts.available、保证金、CTP 资金；可用资金不足时只允许减仓/撤单。

## tick
检查行情源、Aeron 订阅、行情龄；行情过期时 OPEN fail-closed。

## backpressure
检查 Aeron publication 是否连接、队列深度；断线重连后先撤单。
