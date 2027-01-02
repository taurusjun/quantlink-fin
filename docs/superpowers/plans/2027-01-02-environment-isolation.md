# Environment Isolation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Isolate the entire quantlink-fin shadow deployment (config, secrets, data/state, logs, PostgreSQL, ClickHouse, services, cron, nginx, backups) from a future prod deployment so deleting shadow cannot affect prod.

**Architecture:** A required `QF_DEPLOY_ENV=shadow|prod` deployment environment selects isolated roots under `/etc|/var/lib|/var/log|/opt|/var/backups/quantlink-fin/<env>/`, isolated PostgreSQL/ClickHouse databases and roles, and env-qualified service/cron/nginx names. Every service and script validates the environment at startup and fails closed on absent or mismatched configuration; the shared external Redis quote cache remains read-only.

**Tech Stack:** Java 25 / Gradle / Spring Boot / MyBatis / Logback / Logstash JSONL; C++17 ctp-adapter header logger; Bash/Python operational scripts; PostgreSQL 15, ClickHouse; systemd, cron, nginx on 190.

**Spec:** `docs/superpowers/specs/2027-01-02-environment-isolation-design.md`

Before Task 1: create the OpenSpec change (`openspec/changes/environment-isolation/` with proposal, specs, design, tasks) and get user approval; do not edit implementation code or live 190 state until that approval.

## Global Constraints

- `QF_DEPLOY_ENV` is required and must be `shadow` or `prod` for deployable services; test harnesses may use explicit `test` only with temp `test` roots and `quantlink_fin_test_*` databases.
- No shared mutable paths: config `/etc/quantlink-fin/<env>/`, data/state `/var/lib/quantlink-fin/<env>/`, logs `/var/log/quantlink-fin/<env>/`, install `/opt/quantlink-fin/<env>/`, backups `/var/backups/quantlink-fin/<env>/`.
- PostgreSQL database `quantlink_fin_<env>` and per-env role; ClickHouse database `quantlink_fin_<env>` and per-env account; remove all hardcoded `quantlink_fin`, `quantlink_fin_shadow`, `/var/lib/quantlink-fin`, `/var/log/quantlink-fin`, `/etc/quantlink-fin` defaults from production code/templates.
- External Redis quote cache is shared read-only; do not add writes to Redis.
- No compatibility branches, legacy flat paths, dual read/write, or fallback to shadow.
- All service/script changes must keep existing business protocols, SBE schema, Aeron stream IDs, DB schema, and API semantics unchanged.
- All Java changes must pass `.claude/skills/java-code-review` before commit; all commands/builds/tests run on 190.

## Review Focus

- Missing `QF_DEPLOY_ENV` during normal startup must fail closed, not silently use a shadow path.
- A shadow service pointed at `quantlink_fin_prod` or a prod log dir must refuse to start before connecting/writing.
- `delete-deployment-env.sh` must never remove a path/DB/unit without the exact `shadow` segment/prefix; prod deletion requires explicit force and the script must refuse cross-env targets before deleting anything.
- Existing E2E isolated-DB harness (`tools/e2e/isolated-db.sh`) must still work via explicit `test` env and must not touch real shadow data/logs.
- Shared external Redis reads must remain functional in both environments without introducing Redis write commands or key-prefix assumptions.

---
### Task 1: Java deployment environment resolver and log field

**Files:**
- Create: `backend/shared/config/src/main/java/com/quantlink/fin/config/DeployEnvironment.java`
- Modify: `backend/shared/config/src/test/java/com/quantlink/fin/config/ConfigLoaderTest.java` or add `DeployEnvironmentTest.java`
- Modify: `backend/shared/logging/src/main/java/com/quantlink/logging/CommonFieldsJsonProvider.java`, `LoggingContext.java`
- Modify: `backend/control-plane/src/main/resources/application.yaml`, `backend/control-plane/src/main/java/.../telemetry/TelemetryConfig.java`, `TelemetryService.java`, `backend/telemetry/src/main/java/com/quantlink/fin/telemetry/ClickHouseTelemetrySink.java`, `backend/runtime-runner/src/main/java/com/quantlink/fin/runner/db/RunnerDatabase.java`

**Interfaces:**
- `DeployEnvironment.fromEnv(Map<String,String> env)`, `DeployEnvironment.current()`, fields `id`, `configRoot`, `dataRoot`, `logRoot`, `optRoot`, `backupRoot`; `validateDatabaseUrl(String)`, `validateClickHouseDb(String)`.
- `DeployEnvironment` accepts `shadow|prod`; `test` only when `QF_DEPLOY_ENV=test` and roots are under temp/test prefixes, DB name starts `quantlink_fin_test_`.

- [ ] Write `DeployEnvironmentTest` for missing/invalid env, root derivation, DB/CH mismatch, test profile isolation; run `./gradlew :backend:shared:config:test` expect fail before implementation.
- [ ] Implement `DeployEnvironment` and wire `CommonFieldsJsonProvider` to output `deploy_env` from `QF_DEPLOY_ENV` (tests set env/system property).
- [ ] Remove hardcoded defaults in control-plane/runner/telemetry classes; make `QF_PG_URL`, `QF_CLICKHOUSE_DB`, roots required via env; add startup validation in `ControlPlaneApplication`, `RuntimeAgentMain`, `RuntimeRunnerMain`, `SimVenueMain`, `SimExchangeAeronMain`, `IndicatorRuntimeMain`.
- [ ] Update logging tests and run `./gradlew :backend:shared:config:test :backend:shared:logging:test :backend:telemetry:test`.
- [ ] Commit.

### Task 2: C++ logger deploy_env and path isolation

**Files:**
- Modify: `ctp-adapter/src/ctp_log.h`, `ctp-adapter/src/main.cpp`, `ctp-adapter/test/ctp_log_test.cpp`
- Modify: `ctp-adapter/README.md` env docs if needed

**Interfaces:**
- `qf::log::init(service, instance, filePath)` reads `QF_DEPLOY_ENV`; JSONL adds `"deploy_env":"shadow|prod|test"`; defaults false/missing fail in main wrapper (`ctp-adapter` run via agent always inherits env; direct daemon checks `QF_DEPLOY_ENV` in `main.cpp`).

- [ ] Add `deploy_env` field test to `ctp_log_test`; assert JSONL contains matching field and sensitive handling unchanged.
- [ ] Implement field and main startup guard; add test for missing/invalid `QF_DEPLOY_ENV` direct main? (unit via `--help` not requiring; live main requires).
- [ ] Build on 190 and run C++ `ctp_log_test`, `ctp_reactive_test`; commit.

### Task 3: Scripts/config/systemd/cron/nginx environment templating

**Files:**
- Create/modify: `deploy/qf-env.sh` (shared resolver; requires `--env`/`QF_DEPLOY_ENV`, exports config/data/log/opt roots)
- Modify: `deploy/run-*.sh`, `deploy/option-panel-session.sh`, `deploy/quantlink-fin-*.sh`, `deploy/run-ors-secure.sh`, `deploy/quantlink-fin-*.service`, `deploy/cron/quantlink-fin.cron`, `tools/archive/archive_monitor.sh`, `tools/db/backup.sh`, `tools/db/apply-v2-migrations.sh`, `tools/e2e/isolated-db.sh`, `deploy/control.env.example`, `deploy/panel.env.example`, `deploy/sim-venue.env.example`, `deploy/db-backup.env.example`, `deploy/README.md`, `docs/runbooks/deployment-config.md`
- Modify nginx templates/readme if repo has them; document 190 actual configs in migration task.

**Interfaces:**
- Every script takes `--env <shadow|prod>` or requires `QF_DEPLOY_ENV`; sources `/etc/quantlink-fin/<env>/...`; logs under `/var/log/quantlink-fin/<env>/`; rejects missing/mismatched env. Service unit/cron names include `quantlink-fin-<env>-`; no default `/etc|/var|/opt/quantlink-fin` fallback.

- [ ] Add `deploy/qf-env.sh` and unit tests/shell assertions: missing env fails; shadow resolves `shadow` roots; prod resolves `prod`; path traversal/unknown env fails.
- [ ] Migrate all scripts and examples; update `tools/e2e/isolated-db.sh` to use `QF_DEPLOY_ENV=test`, temp roots/log/CH DB, `quantlink_fin_test_<id>` DB; keep existing invocation path.
- [ ] Add config/static scan test `tools/testing/checks/logging?`/new `tools/testing/checks/environment_isolation_scan.py` rejecting flat defaults in production files/templates.
- [ ] Run shell syntax checks and isolated-db smoke; commit.

### Task 4: PostgreSQL/ClickHouse env separation

**Files:**
- Modify: `backend/control-plane/src/main/resources/application.yaml`, `backend/telemetry/src/main/java/com/quantlink/fin/telemetry/ClickHouseTelemetrySink.java`, `backend/control-plane/src/main/java/com/quantlink/fin/control/telemetry/TelemetryConfig.java`
- Modify: `tools/db/clickhouse-init.sql`, `tools/db/schema-shadow.sql` (if env names/database qualifiers), `tools/db/backup.sh`, `tools/db/apply-v2-migrations.sh` docs/config examples, `docs/runbooks/deployment-config.md`
- Create: `tools/ops/provision-deployment-env.sh` or migration helper? (keep minimal; could be in Task 6 migration instead)

**Interfaces:**
- Env config requires `QF_PG_URL` matching `quantlink_fin_<env>` and `QF_PG_USER` matching `quantlink_<env>`; `QF_CLICKHOUSE_DB=quantlink_fin_<env>`; no default.
- `ClickHouseTelemetrySink` requires explicit db/user/password; no `quantlink_fin` default.

- [ ] Add tests for DB/CH mismatch validation and ClickHouse sink constructor failing on missing/unsafe DB.
- [ ] Update SQL/init scripts to be parameterized by env DB/role; update backup script to take env and write `/var/backups/quantlink-fin/<env>/`.
- [ ] Run Java/DB unit tests; commit.

### Task 5: Cleanup/delete script with strict guards

**Files:**
- Create: `tools/ops/delete-deployment-env.sh` (or `.py`), tests under `tools/testing/checks/test_delete_deployment_env.py` or shell test
- Update: `deploy/README.md`, `docs/runbooks/deployment-config.md`

**Interfaces:**
- CLI: `delete-deployment-env.sh --env shadow [--dry-run] [--root-prefix <sandbox>] [--skip-db]`; `prod` refused unless explicit `--force-prod` and interactive confirmation; every path must be `.../<env>/...`, DB must `quantlink_fin_<env>`, unit/cron names must include `<env>`; stop/disable shadow units and cron, drop PG/CH only matching env, remove root dirs; dry-run prints all actions; no operations if any target fails validation.

- [ ] Write guard tests with fake root prefix and fake prod sentinels: assert shadow deletion works in sandbox, prod dict files survive, `--env prod` refuses, mismatched path/DB target abort.
- [ ] Implement script + dry-run output; run tests; commit.

### Task 6: E2E isolation suite

**Files:**
- Create: `tools/testing/environment_isolation_e2e.py` (or `.sh`), tests in `tools/testing/checks/`
- Modify: `tools/e2e/isolated-db.sh`, `tools/testing/run-regression.sh` / docs mapping as needed

**Interfaces:**
- `python3 tools/testing/environment_isolation_e2e.py --env shadow --live-root-check --dry-run-clean` exits 0 only if all assertions pass; emits JSONL/console results.
- E2E cases from design §7.2: layout/active-process scan; startup fail-closed with missing/mismatched env; isolated-db `test` env smoke; prod sentinel dry-run/sandbox cleanup safety; post-migration shadow full API/agent/ORS/log check.

- [ ] Write failing E2E test cases first (using a disposable temp root/test env; no live shadow mutation).
- [ ] Implement helper commands/scripts needed; make `isolated-db.sh` pass under test env; run E2E suite on 190 before live migration if possible.
- [ ] Add `environment_isolation_scan.py` to regression runner/docs; commit.

### Task 7: 190 shadow migration, verification, and evidence

**Files:**
- Modify live 190 (not repo): `/etc/quantlink-fin/shadow/...`, `/var/lib/quantlink-fin/shadow/...`, `/var/log/quantlink-fin/shadow/...`, `/opt/quantlink-fin/shadow/...`, `/var/backups/quantlink-fin/shadow/...`; env files; systemd units; cron; nginx configs; PostgreSQL/ClickHouse role/db.
- Create: `docs/evidence/environment-isolation-20270102/report.md`; update `openspec/changes/...` and archive; README/runbooks.

- [ ] Backup current 190 config/data/DB/CH metadata; stop shadow services; create shadow role/database `quantlink_shadow` ownership and `quantlink_fin_shadow` ClickHouse DB (rebuild empty schema).
- [ ] Move/copy config/secrets/templates/strategies/calendar into `/etc/quantlink-fin/shadow/`; move data/state into `/var/lib/quantlink-fin/shadow/`; move logs into `/var/log/quantlink-fin/shadow/`; install scripts/binaries under `/opt/quantlink-fin/shadow/`; rewrite env/agent/template/script paths; rename systemd units/cron/nginx to `quantlink-fin-shadow-*` and `/etc/nginx/conf.d/quantlink-fin-shadow-*.conf` with shadow roots/ports.
- [ ] Start shadow under new names; run `environment_isolation_e2e.py --env shadow` plus existing API smoke (`/api/v1/health`, `/api/v1/exchanges`, contexts/accounts/positions); verify logs JSONL `deploy_env=shadow`, DB/CH shadow names, no flat references in active processes/config; run `delete-deployment-env.sh shadow --dry-run` and record target list only shadow.
- [ ] Update docs/runbooks and evidence; commit PR.
