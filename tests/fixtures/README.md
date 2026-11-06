# Fixtures

- `u50_sample.csv`：从 190 `/data/u50_data/20260318/source/u50_20260318.csv` 截取前 100 行
  - **包含期权 tick**（如 `ad2604C26200`、`ad2604P18400`）
  - 仅用于解析/过滤测试，不代表全天分布
- `convert_md` 二进制样本
- SBE 编解码 golden bytes
- SimExchange 订单簿/订单/成交样本
- 视觉测试固定数据快照

注意：

- 190 上 20260318 原始 CSV 约 9.5GB，不提交到 git
- 最新 `/home/u50_data/u50_*.csv` 仅有期货，无期权
- 大文件放 190/对象存储，仓库只保留小样本
