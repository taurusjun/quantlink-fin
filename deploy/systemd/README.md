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

## 交易日历检查

`quantlink-fin-calendar-check.timer` 每天 06:15 运行
`update_trading_days.py --check --file /etc/quantlink-fin/trading_days.txt`，
只检查覆盖范围和内部缺口，不自动改写日历。
