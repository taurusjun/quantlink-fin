# UX 复审修复状态

日期：2026-11-08

## 已修复

| 编号 | 状态 | 说明 |
|---|---|---|
| UX-P0-01 | 已修 | `historyAlerts` 乐观 ACK + `loadHistory`；ACK 锁；PAIR/横幅共用入口 |
| UX-P0-02 | 已修 | 手动激活改为确认 Dialog；仅 INACTIVE/FAILED 且已部署显示；激活不再隐式 ACK |
| UX-P0-03 | 已修 | 无行情合约清空价格并禁用预检；行情刷新不覆盖用户输入 |
| UX-P0-04 | 已修 | 确认按钮 busy 锁定、提交中文本、双击防护 |
| UX-P0-05 | 已修 | 期权快捷单 previewKey；改价/改量/方向清空预检；未预检禁止提交；Drawer 避开 AppBar |
| UX-P1-02 | 已修 | 行情条断点 `lg`，1366/1440 可见 |
| UX-P1-03 | 已修 | 策略详情标题、返回策略中心、侧栏高亮 |
| UX-P1-04 | 已修 | 期权链 minWidth/隐藏 OI/Vol/Strike sticky |
| UX-P1-05 | 已修 | Drawer top 偏移 |
| UX-P1-06 | 已修 | 默认 OPEN、5s 刷新、搜索、sticky header、批量撤单、详情 Drawer |
| UX-P1-07 | 已修 | 单笔/批量撤单确认、逐单回执、时间格式化、来源列 |
| UX-P1-08 | 已修 | 状态筛选 chip、搜索、ACTIVE 隐藏部署、生命周期状态 |
| UX-P1-09 | 部分 | 第一步校验、创建 busy；逐字段完整校验/关闭未保存提示仍待 |
| UX-P1-10 | 部分 | 状态/日期筛选、批量确认/静默、确认人/时间；severity/系统告警待 |
| UX-P1-11 | 部分 | 5s 自动刷新、kiosk 两列、状态色；告警 ack/runbook 待 |
| UX-P1-12 | 已修 | 审批确认、busy、拒绝、备注列 |
| UX-P1-13 | 部分 | 账户选择器、tick/lot step；盘口/持仓上下文待 |
| UX-P1-14 | 已修 | MUI focus-visible、badge 0、日历 aria-label |
| UX-P1-15 | 已修 | 买卖/涨跌语义色拆分 token |
| UX-P1-16 | 已修 | Electron monitor 自动 kiosk、2 列 |
| UX-P1-17 | 已修 | Dashboard 环境动态、保证金阈值；重复日历 Alert 移除 |
| UX-P1-18 | 部分 | 策略向导 beforeunload；全局更新 reload 保护待 |
| UX-P1-19 | 已修 | 顶栏 connected 纳入 agent/ORS/market |
| UX-P1-20 | 已修 | 审批选择器 + `X-Approval-Id` |
| UX-P2-01 | 已修 | main maxWidth 1680 |
| UX-P2-02 | 部分 | 订单时间格式化；格式化工具全站接线待 |
| UX-P2-03 | 已修 | 无报价禁用、错误关闭、strike sticky |
| UX-P2-04 | 已修 | StrategyView Tabs 真正切换面板 |
| UX-P2-05 | 已修 | 生命周期状态、PnL 正负色 |
| UX-P2-06 | 已修 | 全局待处理计数、日期切换、空态刷新 |
| UX-P2-07 | 已修 | 空对账/ENABLED 颜色区分 |
| UX-P2-08 | 已修 | 日历文案、月份 aria-label |
| UX-P2-09 | 已修 | Skeleton table/chain/detail 变体 |
| UX-P2-10 | 已修 | 顶栏移除静态环境/路径 |
| UX-P2-11 | 部分 | 登录默认用户名、品牌文案；生产隐藏离线演示待 |
| UX-P2-12 | 已修 | badge 0、chip 字号 |
| UX-P2-13 | 部分 | 向导视觉断言更新；ACK/双击等交互用例待 |
| UX-P2-14 | 部分 | 审计搜索/动作筛选/展开；审批详情 diff 待 |

## 仍需下一轮

```text
UX-P1-01 导航最终归属：与用户指定的“策略中心/指标中心在交易、日历在数据接入”冲突，
          保留用户当前选择，等待产品最终拍板。
UX-P1-09 向导完整字段校验/关闭未保存。
UX-P1-10 系统告警统一、severity。
UX-P1-11 监控告警 ack/silence/runbook。
UX-P1-18 全局未保存/更新 reload 阻断。
UX-P2-02 全站 format 接线。
UX-P2-11 生产构建隐藏离线演示。
UX-P2-13 Playwright 交互用例。
UX-P2-14 审批 payload/diff 详情。
```
