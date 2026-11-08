# 保证金静态表

CTP 保证金率与手续费率是两套数据：

```text
ReqQryInstrumentCommissionRate → instrument_fees
ReqQryInstrumentMarginRate     → instrument_margins
```

`fee_refresh` 已扩展 CTP 保证金查询，生成 margin CSV：

```bash
/root/quantlink-trading/deploy_cpp/bin/fee_refresh \
  --config /etc/quantlink-fin/ctp/ors_server_simnow.cfg \
  --out /tmp/fee.csv \
  --margin-out /tmp/margin.csv
```

然后导入：

```bash
python3 tools/margin/import_margin_csv.py \
  --file /tmp/margin.csv \
  --url http://127.0.0.1:18081 \
  --account SIMLOCAL-001
```

CSV 列：

```text
instrument, exchange, hedge_flag,
long_margin_ratio_by_money, long_margin_ratio_by_volume,
short_margin_ratio_by_money, short_margin_ratio_by_volume, is_relative
```

运行时只读 `instrument_margins`。没有保证金记录时，开仓风控必须 fail-closed，不能按 0 保证金放行。
