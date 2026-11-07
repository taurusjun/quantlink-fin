# 交易日历更新工具

从 `quantlink-trading/tools/trading_calendar/update_trading_days.py` 迁移。

```bash
python3 tools/trading_calendar/update_trading_days.py --check
python3 tools/trading_calendar/update_trading_days.py
python3 tools/trading_calendar/update_trading_days.py --year 2027
python3 tools/trading_calendar/update_trading_days.py --online --year 2026
```

`--online` 使用 `timor.tech` 公共法定节假日 API，失败自动回退内嵌
`HOLIDAYS`；更新外部文件后可调用控制面 reload：

```bash
curl -sk -u test_admin:test -X POST http://127.0.0.1:18081/api/v1/calendar/reload
```

默认写入：

```text
backend/control-plane/src/main/resources/trading_days.txt
```

生产 190 使用外部文件，避免每次更新都要重新打 jar：

```bash
python3 tools/trading_calendar/update_trading_days.py \
  --file /etc/quantlink-fin/trading_days.txt
```

控制面通过 `QF_CALENDAR_FILE=/etc/quantlink-fin/trading_days.txt`
读取外部日历；未配置时读取 jar 内资源。

规则沿用 trading：

```text
周一到周五 − HOLIDAYS
today / next / night-ok（下一交易日 > 3 自然日取消夜盘）
日历过期 fail-closed
```
