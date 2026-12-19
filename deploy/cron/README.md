# cron 定时任务

`quantlink-fin` 不使用 systemd；Linux 上的定时任务一律用 cron。

190 上的任务定义在 [`quantlink-fin.cron`](quantlink-fin.cron)，安装为独立文件
`/etc/cron.d/quantlink-fin`，**不要写进 root 的 crontab**（它归 quantlink-trading
管，整份替换安装，会把手工加的行静默清掉）：

```bash
install -o root -g root -m 0644 deploy/cron/quantlink-fin.cron /etc/cron.d/quantlink-fin
```

每条任务的时刻、用户、脚本、日志，安装与验收步骤，以及各机器的其他部署配置，
都在 [`docs/runbooks/deployment-config.md`](../../docs/runbooks/deployment-config.md)。
改任务时这两个文件一起改。

`archive-replay.timer` 和 `archive-retention.timer` 对应的 Java 命令较长，先用
非 systemd 包装脚本包住原 `ExecStart`，再加进 `quantlink-fin.cron`；在包装脚本就绪前不要启用。
