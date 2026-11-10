# Fee refresh

费率来源不是手写：`ctp-adapter/src/fee_refresh_main.cpp`
通过 CTP `ReqQryInstrumentCommissionRate` 查询后生成 `fee.csv`。

本系统不再把 `fee.csv` 作为运行时配置；迁移路径：

```text
fee_refresh（CTP 查询）
  → CSV
  → POST /api/v1/instrument-fees/import
  → instrument_fees
```

示例：

```bash
/opt/quantlink-fin/bin/qf-fee-refresh \
  --config /etc/quantlink-fin/ctp/ors_server_simnow.cfg \
  --out /tmp/fee.csv --margin-out /tmp/margin.csv \
  --instrument au2612 --instrument ag2612

python3 tools/fee/import_fee_csv.py \
  --file /tmp/fee.csv \
  --url http://127.0.0.1:18081 \
  --user test_admin --password test
```

`fee_refresh` 登录 CTP 查询期间要注意不要挤占 ORS 会话；按 trading 的运维窗口执行。
