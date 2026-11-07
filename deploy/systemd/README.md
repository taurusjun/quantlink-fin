# systemd

运行时组件（ctp-adapter / ors-core / runtime）使用 systemd 部署：

- CPU 绑核
- 自动重启策略
- 日志落盘
- 运行时不得使用容器

## 交易日启动定时器

`quantlink-fin-trading-start.timer` 在周一至周五 08:45 调用
`/api/v1/calendar/status`；只有 `todayTradingDay=true` 才重启
`quantlink-fin-runtime-agent-simnow` / `-shengli`，因此节假日不会误启 CTP。
