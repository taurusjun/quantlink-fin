# quantlink-fin — Agent Memory

This file is persistent project context for coding agents. Do not ask the user
again for the venue/account facts below; they are already confirmed.

## OpenSpec workflow — mandatory

`2027-01-01` user rule, applies to every task that advances project work
(code, config, docs, scripts, tests, data):

```text
Every change must be driven through OpenSpec (propose -> approve/apply -> archive)
using the openspec CLI. If openspec is not installed, install it before doing
anything else: npm install -g @fission-ai/openspec (verify with openspec --version).
Do not bypass OpenSpec for implementation work.
```

- Before implementation, create/update the OpenSpec change artifacts
  (proposal, specs, design, tasks) and get the user's approval.
- Implement only the approved OpenSpec change; when finished, validate and
  archive it per OpenSpec workflow.
- If `openspec` is missing, install it first as above; do not skip the workflow.
- The project is initialized with OpenSpec (`openspec/`, `.claude/`, `.opencode/`).
- Read-only investigation and answering questions do not change files; they do
  not need an OpenSpec change.

## Branch workflow — mandatory

`2027-01-02` user rule, applies to every task that advances project work
(code, config, docs, scripts, tests, data):

```text
Before any implementation, sync main and create/checkout a dedicated branch.
Never develop, commit, or push directly to main.
After implementation and verification (and OpenSpec archive when applicable),
merge the branch back to main, update local main, and delete the branch.
```

Hard rules:

- Start from up-to-date `main`: `git switch main && git pull --ff-only`, then
  create/checkout a topic branch such as `feat/<topic>`, `fix/<topic>`,
  `docs/<topic>`, or `chore/<topic>`.
- Do not develop on, commit to, or push directly to `main`; `main` only
  receives merges from a verified branch/PR.
- After implementation and verification (and OpenSpec archive when
  applicable), merge the branch back into `main`, update local `main`, and
  delete the temporary branch.
- GitHub `main` must be protected with a Ruleset/branch protection: require a
  pull request before merging, block force pushes, restrict deletions, and do
  not grant bypass to administrators. Even if server-side protection is
  temporarily absent, this local rule still applies.

## Java code review — mandatory

`2027-01-02` user rule, applies to every task that adds or modifies Java code:

```text
Any new or modified Java code MUST be scanned by the java-code-review skill
(.claude/skills/java-code-review) before commit.
```

- Run the review against the staged Java diff (`git diff --cached -- '*.java'`).
- Fix every P0; resolve or explicitly report every P1/P2.
- Record the verdict with `node .claude/hooks/java-review-gate.mjs approve <APPROVE|COMMENT|REQUEST_CHANGES>` before `git commit`.
- A `BLOCK` verdict (any P0) MUST NOT be approved or committed; fix and re-review.
- Any later change to staged Java code invalidates the recorded review and requires a fresh scan.

## P0 product principle — no compatibility code

`2026-11-09` user decision, applies to all future work:

```text
This is a NEW product, not a migration of a legacy deployment.
Data may be deleted and rebuilt. Never add compatibility branches, legacy
fallbacks, dual-write, old-schema shims, backfill-only paths, or "keep old
producers working" code. If a contract changes, change the producer, consumer,
schema and tests together; delete the obsolete path.
```

This is a P0 review gate. Reject any design or implementation whose primary
justification is backward compatibility with the pre-V2 system.

## P0 system boundary — management never computes

`2026-11-09` user decision, applies to all future work:

```text
Management (control-plane API/UI) does not produce derived data.
All PnL, indicators, account equity, positions, Greeks, reconciliation,
unassigned positions, risk utilization and portfolio aggregates MUST come
from the runtime system (Agent/ORS/Adapter) or a scheduled data task.
The management plane may only configure, authorize, command lifecycle,
read already-computed data, forward WebSocket events and store/query history.
```

Hard rules:

- No request-time PnL/indicator/portfolio computation in controllers.
- No browser polling for strategy PnL, positions, indicators or portfolio.
- No control-plane tick loop computing derived data.
- A scheduled data task writes data tables/event streams only; it does not
  expose management APIs.
- If a value depends on market data, orders, trades, positions, account
  balances or history, it does not belong to the management plane.

This is a P0 review gate. Management-plane calculations are rejected.

## P0 execution principle — autonomous delivery

`2026-11-09` user decision:

```text
Follow the task order, implement, self-test and accept the result. Use SimVenue
for validation and extend it when needed. Do not ask for confirmation. Do not
stop to summarize unless the requested work is exhausted. Put all unresolved
problems at the end for later review.
```

The old V1 pages are intentionally deleted, not adapted with compatibility code:
`Strategies`, `ManualOrder`, `Orders`, `Monitoring`, `OptionChain`, `useVenues`.

Exact standing instruction (2026-11-09): follow task order, implement and
self-accept, use SimVenue for validation and extend it when needed, do not ask
for confirmation, keep pushing, and put every unresolved issue at the end for
the user's later review.

## Anti-stop protocol

A turn may end only for one of these reasons:

1. The requested scope is exhausted and verified.
2. A true external block exists that cannot be routed around.
3. The user explicitly says stop.

The following are **not** reasons to stop:

- a phase/task is complete
- a commit was made
- an issue was discovered
- a remaining task is not yet implemented
- a test is pending
- a UI page is missing
- a non-blocking problem needs future work

When a true block exists, record it, continue every independent task, and put
the block at the end of the final report. Do not stop to ask whether to continue.

## Authoritative venue / account mapping

```text
SimVenue     SIMVENUE-001   （SimLocal 已退役，不再使用）
SimNow       TEST-001
SimNow7x24   TEST-7X24      （可选 7x24 测试源，与 SimNow 互斥运行）
SimGuosheng   TEST-GUOSHENG
```

### SimVenue（SimLocal 已退役）

```text
venue_id:   SIMVENUE
account_id: SIMVENUE-001
adapter:    SIM (独立进程 sim-venue，自带撮合与状态文件)
agent:      agent-simvenue-01
ors:        ors-simvenue-001
streams:    order 3140 / cancel 3141 / update 3142 / trade 3143 / md 1001
```

SimLocal 的进程内 ORS 与 `ors-simlocal-001` 已删除；`SIMLOCAL` 仅作为历史数据标识保留。

### SimNow

```text
venue_id:       SIMNOW
account_id:     TEST-001
adapter:        CTP
agent:          agent-simnow-01
ors:            ors-simnow-test-001
BrokerID:       9999
InvestorID:     142266
front trader:   tcp://182.254.243.31:30001
front market:   tcp://182.254.243.31:30011
APP_ID:         simnow_client_test
```

### SimNow7x24（可选 7x24 测试源）

```text
venue_id:       SIMNOW7X24
account_id:     TEST-7X24
adapter:        CTP
agent:          agent-simnow7x24-01
ors:            ors-simnow7x24-test-7x24
BrokerID:       9999
InvestorID:     142266
front trader:   tcp://182.254.243.31:40001
front market:   tcp://182.254.243.31:40011
APP_ID:         simnow_client_test
streams:        order 2130 / cancel 2131 / update 2132 / trade 2133 / md 1120 / position 2019 / account 2020 / order snapshot 2021 / trade snapshot 2022 / session 4130
```

SimNow and SimNow7x24 share the same SimNow CTP test account credentials, so
**only one of `SIMNOW` and `SIMNOW7X24` may run at a time**; stop the other
Agent/ORS before starting either. SimNow7x24 is an optional test source and
does not provide settlement.

### SimGuosheng / 国盛期货仿真评测

```text
venue_id:       SIMGUOSHENG
account_id:     TEST-GUOSHENG
adapter:        CTP
agent:          agent-guosheng-01
ors:            ors-guosheng-test-guosheng
BrokerID:       88888
InvestorID:     99000943
front trader:   tcp://222.71.253.5:34205
front market:   tcp://222.71.253.5:34213
PRODUCTION_MODE: 0   (评测前置必须为 0，否则 4040 握手失败)
APP_ID:         quantlink_trader_1.0
session:        day session only (night front is closed)
gateway config: /etc/quantlink-fin/ctp/ors_server_guosheng.cfg
```

SimGuosheng is a **day-session-only** venue; its night front is closed. Do not
start it at night for validation.

CTP secrets are being moved to the local encrypted store:

```text
/etc/quantlink-fin/secrets             root:quantlink 0750
/etc/quantlink-fin/secrets/ctp.key   root:quantlink 0640
/etc/quantlink-fin/secrets/ctp.enc   root:quantlink 0640
/etc/quantlink-fin/ctp/*.cfg.tpl     root:quantlink 0640
```

`tools/security/ctp_secrets.py` imports/renders them. The SimGuosheng agent uses
`deploy/shared/run-ors-secure.sh` to render `/opt/quantlink-fin/run/ors-guosheng.cfg`
before starting ORS. Plaintext `.cfg` remains only as a fallback until day-session
validation. Do not commit or echo secrets.

## Execution ownership invariant

```text
1 account = 1 RuntimeAgent = 1 ORS
```

- SimLocal and SimNow must never share an account.
- `agent-simvenue-01` only hosts `ors-simvenue-001`.
- `agent-simnow-01` only hosts `ors-simnow-test-001`.
- `agent-guosheng-01` only hosts `ors-guosheng-test-guosheng`.
- Strategies must run on the same host as their ORS.
- Do not ask the user to re-state these mappings.


## Architecture hard constraints (P0)

Full document: `docs/architecture/01-架构硬约束.md`

```text
Control Plane = management only, never in the tick/order hot path.
Market data: CTP Adapter -> Aeron -> runner directly.
Orders: runner -> local risk -> Aeron order stream -> ORS/CTP.
Control plane: config, UI, alerts, audit, async replication only.
Control-plane outage must not stop trading.
No HTTP/JDBC/blocking IO inside the strategy loop.
Latency SLO: tick->decision p99 < 5ms; decision->Aeron p99 < 1ms.
1 strategy = 1 agent; 1 account = 1 agent = 1 ORS.
Position/PnL/closeout ownership: strategy_id + account_id + instrument_id.
Any hot-path HTTP/JDBC addition is a P0 review rejection.
```

## ORS / strategy lifecycle

```text
ORS status: RUNNING / STOPPED / ERROR / HALTED
ORS is a child of the agent.
Agent start -> ORS start.
Agent stop  -> ORS stop.
There is no ORS activate / drain / release.

Strategy without any deployment: UNDEPLOYED
Deployed to an agent:            INACTIVE
Manually activated:              ACTIVE
Agent start failed:              FAILED
```

`agent_strategy_bindings` = placement/ownership.
`strategy_deployments` = activation/version/desired state.
Do not ask the user which one is active; the API and DB define it.
