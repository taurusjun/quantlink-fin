-- VIEWER / TRADER / RISK 权限夹具（2026-11-11）
--
-- 用途：让 B6-010（越权访问策略详情）、B9-001（角色矩阵）、B9-002（账户范围）
-- 从 NONE 变成可执行。必须在影子库执行，禁止在生产库执行。
--
--   psql -d qf_it_config_shadow -f tests/seed/viewer_trader_accounts.sql
--   或在 190 SHADOW 执行同一文件（需要写权限，属于测试数据）
--
-- 账号密码均为 `test`（与 tests/seed/shadow-seed.sql 一致；BCrypt 哈希相同）。
--
-- 授权矩阵（故意留一个未授权账户用于 403）：
--   test_viewer  VIEWER  SIMVENUE-001, TEST-001
--   test_trader  TRADER  SIMVENUE-001
--   test_risk    VIEWER  SIMVENUE-001
--   （TEST-GUOSHENG 对三者都未授权 → 用于越权 403）
--
-- AccountAccessService 是“显式授权”模型：没有 user_account_permission 行就没有权限，
-- 不会回退到 users.role。所以只建用户不建授权，VIEWER 会连列表都读不到。

BEGIN;

INSERT INTO users (username, password_hash, role, active)
VALUES
    ('test_viewer', '$2y$10$8fLOHqE9zd84sEYdT84yFuXjBi./LZM4Rva97NXUqaRCfIluvTUJW', 'viewer', TRUE),
    ('test_trader', '$2y$10$WJ6PzLhQ7NiyvogM7wOXzegnvpyy3CrjFZAFbbvprq9dw42M5fvk2', 'trader', TRUE),
    ('test_risk',   '$2y$10$yBe1RIkg8UuXszHqTI8RQeDy2vnfAgSeizMV.G7vU8fzGkTDXOVr.', 'risk',   TRUE)
ON CONFLICT (username) DO UPDATE
SET password_hash = EXCLUDED.password_hash,
    role = EXCLUDED.role,
    active = TRUE;

-- 只给存在的账户授权：本地影子库未必有 SIMVENUE-001 / TEST-001，
-- 缺账户时静默跳过，避免外键失败中断种子。
INSERT INTO user_account_permission (user_id, account_id, role, granted_by)
SELECT u.id, a.id, v.role, 'seed:viewer_trader_accounts'
FROM (VALUES
        ('test_viewer', 'SIMVENUE-001', 'VIEWER'),
        ('test_viewer', 'TEST-001',     'VIEWER'),
        ('test_trader', 'SIMVENUE-001', 'TRADER'),
        ('test_risk',   'SIMVENUE-001', 'VIEWER')
     ) AS v(username, account_id, role)
JOIN users u ON u.username = v.username
JOIN accounts a ON a.id = v.account_id
ON CONFLICT (user_id, account_id) DO UPDATE
SET role = EXCLUDED.role,
    granted_by = EXCLUDED.granted_by,
    granted_at = now();

COMMIT;

-- 执行后自检（结果应为 4 行）：
--   SELECT u.username, p.account_id, p.role
--   FROM user_account_permission p JOIN users u ON u.id = p.user_id
--   WHERE u.username IN ('test_viewer', 'test_trader', 'test_risk')
--   ORDER BY 1, 2;
--
-- 验证越权：应返回 403（test_viewer 未授权 TEST-GUOSHENG）
--   curl -u test_viewer:test -o /dev/null -w '%{http_code}\n' \
--     https://101.43.54.190:8443/api/v1/strategy-center/strategies/<TEST-GUOSHENG 策略>
--
-- 验证只读：应返回 200，且 accounts 只含已授权账户
--   curl -u test_viewer:test https://101.43.54.190:8443/api/v1/strategy-center/overview
