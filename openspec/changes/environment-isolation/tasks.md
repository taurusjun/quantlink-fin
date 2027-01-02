# Tasks

## 1. Java 环境解析与日志字段

- [x] 1.1 编写 DeployEnvironmentTest（缺失/非法 env、根目录推导、DB/CH 错配、test 隔离）并确认 RED
- [x] 1.2 实现 DeployEnvironment 与 JSONL deploy_env 字段
- [x] 1.3 移除 control-plane/runner/telemetry 共享默认值并增加启动校验
- [x] 1.4 运行 config/logging/telemetry 测试并提交

## 2. C++ 日志与启动校验

- [x] 2.1 ctp_log_test 增加 deploy_env 断言并确认 RED
- [x] 2.2 实现 ctp_log deploy_env 字段与 main 启动校验
- [ ] 2.3 190 构建并运行 ctp_log_test/ctp_reactive_test

## 3. 脚本、配置、服务与 nginx 环境化

- [x] 3.1 新增 deploy/qf-env.sh 并测试缺失/非法 env、shadow/prod 根路径
- [x] 3.2 迁移脚本、配置示例、systemd、cron、nginx 模板及 isolated-db.sh
- [x] 3.3 增加静态扫描测试并运行 shell/isolated-db 检查

## 4. PostgreSQL/ClickHouse 隔离

- [ ] 4.1 增加 DB/CH 错配测试和 ClickHouse 构造校验
- [ ] 4.2 更新 SQL/init/backup 脚本为按环境参数化
- [ ] 4.3 运行 Java/DB 测试

## 5. 清理脚本保护

- [ ] 5.1 编写 guard 测试（沙箱删除、prod 哨兵、prod 拒绝、错配 abort）
- [ ] 5.2 实现 tools/ops/delete-deployment-env.sh 并运行测试

## 6. E2E 隔离测试

- [ ] 6.1 编写 environment_isolation_e2e.py 失败用例
- [ ] 6.2 实现 helper 与 isolated-db test 模式并运行 E2E
- [ ] 6.3 更新回归文档/脚本

## 7. 190 shadow 迁移与验收

- [ ] 7.1 备份并停止旧 shadow 服务，创建 shadow 角色/DB/CH
- [ ] 7.2 迁移根目录、配置、密钥、服务、cron、nginx 为 shadow 命名
- [ ] 7.3 启动新 shadow 链路并执行 E2E、API/Agent/ORS/日志/干跑验证
- [ ] 7.4 更新证据与 runbook，提交 PR
