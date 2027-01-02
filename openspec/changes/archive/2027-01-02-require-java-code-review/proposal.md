# Proposal

## Why

Java 改动目前由提交钩子 `.claude/hooks/java-review-gate.mjs` 拦截，但开发规范没有明确写出“新代码必须调用 `.claude/skills/java-code-review` 扫描并记录结论”的流程，容易出现未审查代码或审查结论不可追溯。

## What Changes

- 在 `AGENTS.md` / `CLAUDE.md` 增加强制规则：任何新增或修改的 Java 代码在提交前必须调用 `java-code-review` skill 扫描，修复全部 P0，处理 P1，并通过 `java-review-gate.mjs approve` 记录结论。
- 明确扫描范围为 staged Java diff；修改 Java 后重新扫描。
- 不改变现有六类检查规则本身，不修改业务逻辑。

## Capabilities

### New Capabilities

- `development-workflow/java-code-review`: Java 代码提交前的强制审查规则与证据要求。

### Modified Capabilities

无。

## Impact

- 修改 `AGENTS.md`、`CLAUDE.md`。
- 新增本 OpenSpec change 文档；提交钩子与 skill 实现保持不变。
