# cron 定时任务

`quantlink-fin` 不使用 systemd。原来的 `*.timer` 只作为历史参考，禁止安装；
定时任务请写入部署用户的 crontab。

以下示例假设安装根目录是 `/opt/quantlink-fin`，系统时区为 Asia/Shanghai。
如果 cron 实现支持 `CRON_TZ`，可显式声明。

```cron
CRON_TZ=Asia/Shanghai

# 交易日历检查：每天 06:15
15 6 * * * /usr/bin/python3 /opt/quantlink-fin/tools/trading_calendar/update_trading_days.py --check --file /etc/quantlink-fin/trading_days.txt >> /var/log/quantlink-fin/trading_calendar_check.log 2>&1

# 数据库备份：每天 02:15
15 2 * * * /opt/quantlink-fin/tools/db/backup.sh >> /var/log/quantlink-fin/db_backup.log 2>&1

# 费率/保证金刷新：日盘 15:05，夜盘次日 02:35
5 15 * * 1-5 /opt/quantlink-fin/deploy/quantlink-fin-fee-refresh.sh >> /var/log/quantlink-fin/fee_refresh.log 2>&1
35 2 * * 2-6 /opt/quantlink-fin/deploy/quantlink-fin-fee-refresh.sh >> /var/log/quantlink-fin/fee_refresh.log 2>&1

# 开盘观察：工作日 08:00
0 8 * * 1-5 /usr/bin/python3 /opt/quantlink-fin/bin/market_watch.py 7200 60 >> /var/log/quantlink-fin/market_watch.log 2>&1

# 交易日启动 CTP agent：08:45 / 20:45
# 必须由部署方提供非 systemd 启动器，并让 QF_AGENT_START_CMD 指向它。
45 8 * * 1-5 QF_AGENT_START_CMD=/opt/quantlink-fin/bin/start-runtime-agent /opt/quantlink-fin/deploy/quantlink-fin-trading-start.sh
45 20 * * 1-5 QF_AGENT_START_CMD=/opt/quantlink-fin/bin/start-runtime-agent /opt/quantlink-fin/deploy/quantlink-fin-trading-start.sh

# 期权行情面板：跟交易时段启停，与行情接入 ORS（/etc/cron.d/quantlink-ors）同步
# （08:45 / 20:45 起，15:10 / 02:40 以 SIGTERM 停，停时保存中枢）。每 2 分钟对一次账：
# 时段内不在就起、时段外在就停
*/2 * * * * /opt/quantlink-fin/deploy/option-panel-session.sh >> /var/log/quantlink-fin/option-panel-session.log 2>&1

# Archive monitor：每 5 分钟
*/5 * * * * /opt/quantlink-fin/tools/archive/archive_monitor.sh >> /var/log/quantlink-fin/archive_monitor.log 2>&1
```

`archive-replay.timer` 和 `archive-retention.timer` 对应的 Java 命令较长，先用
非 systemd 包装脚本包住原 `ExecStart`，再写入 cron；在包装脚本就绪前不要启用。

## 说明

- 不要在 cron 里调用 `systemctl`；所有服务都应已用非 systemd 方式启动。
- `QF_AGENT_START_CMD` 接收一个参数：`simnow` 或 `shengli`。
- 旧 `deploy/*.service` / `deploy/*.timer` 不要复制到 `/etc/systemd/system`。
