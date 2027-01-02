# Design

## Context

见 `proposal.md` 的 Why。本次只调整项目开发规范文档，不改变运行时行为、代码、数据或部署。

## Goals / Non-Goals

**Goals:**
- 让 `AGENTS.md` 与 `CLAUDE.md` 明确要求所有修改先 checkout 独立分支，完成后合并回 `main`。
- 给出与 GitHub `main` 分支保护/Ruleset 配合的操作约束，避免规则只停留在文档。

**Non-Goals:**
- 不自动修改 GitHub 远端仓库设置，不重写既有 Git 历史。
- 不改变 OpenSpec 流程或 CTP Adapter 代码。

## Decisions

- 规则只写在 `AGENTS.md`（`CLAUDE.md` 已导入 `@AGENTS.md`，同时保留一条简短镜像说明），避免多个规范源产生偏差。
- 分支命名采用 `<type>/<topic>` 建议（如 `feat/`、`fix/`、`docs/`、`chore/`），不强制校验具体前缀，便于小改动执行。
- 合并路径默认为 PR 合并回 `main`；GitHub 侧通过 Ruleset/Branch protection 强制，本地规范同时要求不得直接向 `main` 提交。
- 本次规范变更本身也必须按新流程在独立分支提交并通过 PR 合并回 `main`。

## Risks / Trade-offs

- [个人仓库单分支操作变多] → 规则同时给出固定命令流程，且 GitHub 可用 0 审批人的 PR 规则禁止直接 push。
- [管理员绕过保护] → GitHub 设置要求不加入 bypass 列表/关闭管理员绕过；文档同时声明即使服务端未拦截也不得直接提交 main。
