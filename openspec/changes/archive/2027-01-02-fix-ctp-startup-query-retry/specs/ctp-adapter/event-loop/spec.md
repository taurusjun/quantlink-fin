# Spec Delta

## ADDED Requirements

### Requirement: 启动查询瞬时流控重试
启动门禁查询遇到 CTP 瞬时流控错误（`ReqQry... rc=-2`、`rc=-3`）或会话尚未就绪时，ADAPTER SHALL 在 `QF_STARTUP_QUERY_TIMEOUT_MS` 内按查询间隔重试并保持 fail-closed；MUST NOT 因单次瞬时流控错误立即退出。

#### Scenario: 登录后首次账户查询返回 rc=-2
- **WHEN** 登录流程刚完成且 CTP 查询流控返回 `ReqQryTradingAccount rc=-2`
- **THEN** adapter 重新将账户查询入队，等待查询间隔后重试；在超时前成功则继续启动，超时则失败退出
