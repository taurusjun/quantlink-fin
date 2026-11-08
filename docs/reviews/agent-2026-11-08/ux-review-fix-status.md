# UX 复审 P0/P1 修复状态

针对 `ux-review.md` 的首轮修复（2026-11-08）：

| 编号 | 状态 | 修复 |
|---|---|---|
| UX-P0-01 | 已修 | `ackTriggered` 乐观更新 `historyAlerts` 并 `await loadHistory()`；ACK 锁防重复；PAIR/横幅共用同一入口 |
| UX-P0-02 | 已修 | 横幅“手动激活”改为打开现有确认 Dialog；仅 INACTIVE/FAILED 且已部署时显示；激活不再隐式 ACK |
| UX-P0-03 | 已修 | 切换无行情合约清空价格；无行情禁用预检 |
| UX-P0-04 | 已修 | 确认按钮 `busy` 锁定并显示提交中；提交入口 busy 防双击 |
| UX-P0-05 | 已修 | 期权快捷单引入 previewKey；改价/改量/方向清空预检；未预检/预检失效禁用提交；Drawer 避开 AppBar |
| UX-P1-02 | 已修 | 行情条断点从 `xl` 改 `lg`，1440/1366 可见 |
| UX-P1-03 | 已修 | 策略详情 document.title 含策略 ID；侧栏策略中心高亮 |
| UX-P1-06 | 部分 | 订单默认 OPEN、5s 自动刷新、搜索、列/密度/CSV；sticky/batch/detail 仍待 |
| UX-P1-14 | 已修 | MUI ButtonBase focus-visible 轮廓；badge 0 不渲染；日历按钮 aria-label |
| UX-P1-16 | 已修 | Electron monitor 路由追加 `?kiosk=1` |
| UX-P1-17 | 部分 | Dashboard 环境读取 system/status；保证金比例保护/阈值色 |
| UX-P1-20 | 已修 | apiPost 支持额外 header；策略详情激活 Dialog 可选择 APPROVED 审批并传 `X-Approval-Id` |

仍需下一轮：
- 订单 sticky header / 详情生命周期 / 批量撤单
- 消息中心统一收件箱
- 监控 kiosk 专用布局
- 导航 IA 需以产品最终确认为准
