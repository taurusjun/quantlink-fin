# v4 界面证据截图（2026-12-28）

v4 报告（`report/系统测试报告（程序化）-190实测-CTP仿真-v4.docx`）的 23 个图槽全部使用本目录的 190 面板（QuantlinkTrader Web 控制台）界面截图，不再使用终端日志截图。

| 文件 | 对应报告槽位 |
|---|---|
| ui_01_执行拓扑_正常登录.png | 1.1 登录认证成功、2.1 正常运行 |
| ui_02_驾驶舱.png | 1.1 登录认证成功(第2张) |
| ui_03_订单列表_全部.png | 1.2 开仓/平仓报单及回报、2.2 报单总笔数统计、6.1 交易日志 |
| ui_04_订单列表_已撤.png | 1.2 撤单报单及回报、2.2 撤单总笔数统计 |
| ui_05_订单列表_拒绝.png | 4.2 交易所返回错误 |
| ui_06_拒单详情_CTP错误.png | 4.2 交易信息系统返回错误（拒单/错误：50:CTP:平今仓位不足）、6.1 错误提示记录 |
| ui_07_系统告警.png | 3.1 报单/撤单笔数阈值设置及监测预警（risk-threshold-order_count / cancel_count 两条 P1）、6.1 监测记录 |
| ui_08_审计日志.png | 6.1 系统运行记录/操作留痕 |
| ui_10_4.1错误合约.png | 4.1 报单错误的合约代码（"合约不存在或未启用"） |
| ui_11_4.1最小变动价位.png | 4.1 报单错误的最小变动价位（"价格不是最小变动价位 1.0 的整数倍"） |
| ui_12_4.1价格区间.png | 4.1 报单错误的价格区间（"价格偏离最新价超过 5%: 1.0758"，报单价 30000 超涨停价） |
| ui_13_4.1最大委托数量.png | 4.1 报单错误的最大委托数量（"单笔数量超过 100 手上限"+"可用资金不足"） |
| ui_14_应急菜单.png | 5.1 暂停交易（全撤 / 停全部并平仓 / 切换只减仓） |
| ui_15_断开ERROR.png | 2.1 断开连接（ORS 状态 ERROR） |
| ui_16_恢复RUNNING.png | 2.1 恢复连接（ORS RUNNING 已登录） |

## 本轮（v4）期间的环境改动

- 190 面板 web（`/opt/quantlink-fin/web`）品牌 `quantlink-fin` → **`QuantlinkTrader`**：`index.html` 标题 + JS 内 5 处展示文案；资源文件改名 `index-QT-20261228.js` 以刷新浏览器缓存（原件 `.bak-20261228` 备份）
- 修复 3 条订单 error_msg 乱码（`50:CTP:平今仓位不足` / `51:CTP:平昨仓位不足`，按 ORS 日志原文回填：900000001003/1020/1037）
- 从 `ctp_trade_snapshots` 补 1049 的 trades 镜像（成交落库缺口）
- 截图期间临时关闭对账门控（`QF_RECON_GATE_ENABLED=false`）避免预览噪声，截图后已恢复 `true`；未下任何新单
- 2.1 断开/恢复为停启 ORS 进程所得（非发单）

## 附加修复（v4 截图重拍原因）

1. **时间显示修复**：控制面 `ApiMapper.xml` 的 `pageOrders`/`pageTrades` SQL 将 `to_char(created_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD HH24:MI:SS')`（无时区字符串）改为带 `+08:00` 的 ISO-8601 格式（`'YYYY-MM-DD"T"HH24:MI:SS"+08:00"'`），在 190 重建并部署 control-plane.jar；190 面板 JS 补丁把 `toLocaleTimeString/toLocaleString("zh-CN")` 统一指定 `timeZone:"Asia/Shanghai"`，并把「今日」筛选起止边界改为北京时间 0 点，消除浏览器时区（America/Los_Angeles, UTC-8）造成的 `2026/12/29 05:xx CST` 错显
2. **柜台显示修复**：面板 JS 把 `SIMGUOSHENG` 显示映射为 `CTP仿真`（手工单弹窗「柜台：」、订单列表/详情「来源/柜台」列）
3. 说明：以上 JS 修复是对 190 已部署 web 资源（`index-QT4-20261228.js`）的补丁，仓库 `web/src` 源码未重新构建（保留原状）
