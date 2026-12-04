# Aeron Archive 执行事件持久化

> systemd 禁止使用。文中的 `.service` 名称仅作历史参考，不要安装；启动方式见
> `deploy/README.md`，定时任务见 `deploy/cron/README.md`。

## 组件

```text
quantlink-fin-aeron-archive.service   Archive 服务
quantlink-fin-archive-recorder.service 录制执行流
tools/archive/ArchiveRecorder.java   录制客户端
```

当前录制流：

```text
1001 行情
2001/2002/2003/2004 通用执行流
2120/2121/2122/2123 SimLocal ORS 订单/撤单/回报/成交
```

## 安装

```bash
curl -L -o /opt/quantlink-fin/archive/aeron-archive-1.54.0.jar \
  https://repo1.maven.org/maven2/io/aeron/aeron-archive/1.54.0/aeron-archive-1.54.0.jar

javac -cp "/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:/opt/quantlink-fin/runtime-runner/lib/*" \
  -d /opt/quantlink-fin/archive tools/archive/ArchiveRecorder.java
```

服务单元：

```text
deploy/quantlink-fin-aeron-archive.service
deploy/quantlink-fin-archive-recorder.service
```

关键配置：

```text
aeron.archive.control.stream.id=8010
aeron.archive.control.response.channel=aeron:udp?endpoint=127.0.0.1:0
aeron.archive.recording.events.stream.id=8011
```

注意：Archive 控制通道必须是 UDP；`aeron.archive.control.stream` 不是有效属性，正确名称为
`aeron.archive.control.stream.id`。

## 当前状态

```text
recording: 已接通
replay:    未接通
消费位点:   未接通
```

## 重放

```bash
javac -cp "/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:/opt/quantlink-fin/runtime-runner/lib/*" \
  -d /opt/quantlink-fin/archive tools/archive/ArchiveReplayTool.java

# 列出 recording
java -Daeron.dir=/var/lib/quantlink-fin/aeron \
  -cp "/opt/quantlink-fin/archive:/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:/opt/quantlink-fin/runtime-runner/lib/*" \
  ArchiveReplayTool --list

# 重放到原 stream（控制面按 client_order_id/trade_id 幂等）
java -Daeron.dir=/var/lib/quantlink-fin/aeron \
  -cp "/opt/quantlink-fin/archive:/opt/quantlink-fin/archive/aeron-archive-1.54.0.jar:/opt/quantlink-fin/runtime-runner/lib/*" \
  ArchiveReplayTool --recording-id <id> --replay-channel aeron:ipc --replay-stream 2122
```

控制面消费位点：

```text
GET /api/v1/aeron/consumer-positions
```

## 启动自动重放

`deploy/quantlink-fin-archive-replay.service` 在 control-plane 启动后，重放最新
2120/2121/2122/2123 recording 到原 stream，持续 30 秒后停止。控制面按
`client_order_id`/`trade_id` 幂等，OrderUpdate 用 `last_update_ts` 防止旧消息回退状态。
