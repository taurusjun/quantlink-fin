# 波动率交易台（CARRY）本地端到端复现

本手册在一台没有 PostgreSQL 客户端、没有 systemd 的 Windows 开发机上复现
`docs/architecture/28-波动率交易台设计.md` 的完整链路：

```text
便携 PostgreSQL → shadow schema + 种子
Aeron media driver → SimVenue(期权链行情) → 控制面 → CARRY runner → 前端 / 控制面接口
```

验证脚本：`tools/e2e/vol-desk-e2e.mjs`（接口与撮合）与 `pnpm visual:vol-desk`
（前端交互与像素）。生产部署见 `docs/architecture/01-架构硬约束.md`，不要在本机
使用 systemd。

## 0. 前置

```text
Java 25（本机用便携 JDK 即可）
Node 24 + pnpm
PostgreSQL 16 二进制（服务端即可；没有 psql 时用 tools/db/RunSql.java）
```

本机示例路径：`$LOCALAPPDATA/Temp/qf-toolchain/jdk-25.0.5.1+2`、
`$LOCALAPPDATA/Temp/qf-pg`、`$LOCALAPPDATA/Temp/qf-e2e`。

## 1. 数据库

```bash
# 启动便携实例（端口 55432，仅 127.0.0.1）
"$QF_PG/bin/pg_ctl.exe" -D "$QF_PG/data" -o "-p 55432 -c listen_addresses=127.0.0.1" \
  -l "$QF_PG/pg.log" start -w
```

没有 `psql` 时用 `tools/db/RunSql.java`（JDBC，可建库并打印查询结果）：

```bash
JAR=$(find ~/.gradle/caches -name 'postgresql-42.7.4.jar' | head -1)
URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow
run() { "$JAVA/bin/java.exe" tools/db/RunSql.java "$JAR" "$URL" postgres - "$@"; }

run create:quantlink_fin_shadow tools/db/schema-shadow.sql
run tests/seed/shadow-seed.sql
run tools/db/migrate-t046-strategy-center-v2-safe.sql tool/db/migrate-t050-trade-dlq.sql \
    tools/db/migrate-t051-book-id-unify.sql tools/db/migrate-t053-position-ledger.sql \
    tools/db/migrate-t062-vol-desk.sql
run tools/db/schema-indicator-v2.sql tools/db/indicator-history-partitions.sql \
    tools/db/migrate-t060-venue-identity.sql
run tools/db/seed-t028-ors.sql tests/seed/vol-desk-seed.sql
```

`tests/seed/vol-desk-seed.sql` 会创建 AG/CU/AL 的期货与期权合约、三个 `carry_vol`
策略（INACTIVE）、IV 样本与 Band，并为期权写入模拟保证金费率。

激活（本地验证）：`ors_instances` 置 RUNNING，三个 `strategy_deployments` 置 ACTIVE。

## 2. Aeron media driver

```bash
./gradlew :backend:shared:aeron:mediaDriver -PmediaDir="$QF_E2E/aeron"
```

## 3. SimVenue（含期权链行情）

```bash
backend/sim-venue/build/install/sim-venue/bin/sim-venue \
  --aeron-dir "$QF_E2E/aeron" --venue-id SIMVENUE --account SIMVENUE-001 \
  --agent-id agent-simvenue-01 --cash 10000000 --md-stream 1001 \
  --md-instrument ag2702:14000:1 --md-instrument ag2703:14100:1 \
  --md-instrument cu2702:78000:10 --md-instrument cu2703:78500:10 \
  --md-instrument al2702:20500:5 \
  --md-option-chain ag2702:2702:0.255:-0.12:0.35:500:9:0.5 \
  --md-option-chain ag2703:2703:0.262:-0.11:0.34:500:9:0.5 \
  --md-option-chain cu2702:2702:0.19:-0.08:0.25:2000:9:5 \
  --md-option-chain cu2703:2703:0.195:-0.08:0.25:2000:9:5 \
  --md-option-chain al2702:2702:0.21:-0.09:0.28:500:9:1 \
  --snapshot-file "$QF_E2E/state/snapshot.json" \
  --journal-file "$QF_E2E/state/journal.jsonl" \
  --health-file "$QF_E2E/state/health.json"
```

`--md-option-chain underlying:expiry:baseIv:skew:curvature:strikeStep:strikeCount:tickSize[:exchange]`
按标的期货价格每 100ms 重新定价整条链，并每 20 秒轮换一贵一贱两张合约产生买卖候选。

## 4. 控制面

```bash
java --add-opens java.base/jdk.internal.misc=ALL-UNNAMED \
     --add-exports java.base/jdk.internal.misc=ALL-UNNAMED \
     --add-opens java.base/sun.nio.ch=ALL-UNNAMED \
     --add-exports java.base/sun.nio.ch=ALL-UNNAMED \
  -Dqf.aeron.enabled=true -Dqf.aeron.dir="$QF_E2E/aeron" \
  -Dqf.recon.simvenue.snapshot="$QF_E2E/state/snapshot.json" \
  -Dqf.recon.simvenue.health="$QF_E2E/state/health.json" \
  -jar backend/control-plane/build/libs/control-plane-0.1.0-SNAPSHOT.jar \
  --server.port=18081 \
  --spring.datasource.url=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow \
  --spring.datasource.username=postgres --spring.datasource.password= \
  --qf.environment=SHADOW
```

`qf.recon.simvenue.*` 默认指向 `/var/lib/quantlink-fin/sim-venue-simvenue/`，本地验证
必须覆盖，否则开仓会被场所对账正确拒绝。

## 5. CARRY runner

```bash
QF_DB_URL=jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow \
QF_DB_USER=postgres QF_DB_PASSWORD= \
QF_CONTROL_PLANE_URL=http://127.0.0.1:18081 \
QF_CONTROL_PLANE_USER=test_admin QF_CONTROL_PLANE_PASSWORD=test \
QF_AERON_DIR="$QF_E2E/aeron" QF_RUN_DIR="$QF_E2E/run" QF_ENVIRONMENT=SHADOW \
backend/runtime-runner/build/install/runtime-runner/bin/runtime-runner \
  --deployment-id <CARRY-AG-01 的 deployment_id>
```

启动日志应出现 `[carry] strategy=CARRY-AG-01 product=AG expiries=2 autoQuote=false
deployment=ACTIVE`；之后每 5 秒检查版本，`[carry] hot-loaded version=...` 表示
参数已在原地生效。

## 6. 验证

```bash
# 接口与撮合：草稿预览、发布、票据三态、成交回报、复位
node tools/e2e/vol-desk-e2e.mjs

# 前端：交互 + 像素（需要先 pnpm --filter @quantlink-fin/web build）
pnpm --filter @quantlink-fin/web preview --port 4173 &
QF_WEB_URL=http://127.0.0.1:4173 pnpm visual:vol-desk
```

没有下载 Playwright 浏览器时，可指向已安装的 Chrome：
`QF_LOCAL_BROWSER=1 pnpm visual:vol-desk`。

## 7. 常见现象

| 现象 | 原因 |
|---|---|
| 总览显示「未运行 / RUNNER_NOT_RUNNING」 | runner 未启动或刚启动，等 1 秒 |
| 开仓被拒「对账未通过」 | 控制面 `qf.recon.simvenue.snapshot` 未指向本机快照 |
| 开仓被拒「保证金费率未配置」 | 未执行 `tests/seed/vol-desk-seed.sql` 的保证金段 |
| 票据 `QUOTE_MOVED` | SimVenue 每 100ms 重报价，复核后价格已变；重新复核即可 |
| 票据 `NO_OPPORTUNITY` | 机会随轮换合约变化，选当前带候选的合约 |
| Band 缺失 | 该到期月 IV 样本不足 3 个交易日，`CarryBandTask` 尚未出 Band |
