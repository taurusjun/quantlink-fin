# Design

## Context

仓库已存在 `.claude/skills/java-code-review/SKILL.md` 与 `.claude/hooks/java-review-gate.mjs`。钩子会在 `git commit` 时检查 staged Java diff 是否已有对应指纹的审查批准记录；但规范文档未写明流程。

## Decisions

- 规范写入 `AGENTS.md`（项目持久上下文）与 `CLAUDE.md`（Claude 入口），两条规则一致。
- 审查流程：`git diff --cached -- '*.java'` → 按 `java-code-review` skill 六类规则扫描 → 修复 P0/P1 → `node .claude/hooks/java-review-gate.mjs approve <APPROVE|COMMENT|REQUEST_CHANGES>` → `git commit`。
- 若结论为 `BLOCK` 不得提交；任何新的 Java 变更都需要重新扫描并重新记录。

## Risks / Trade-offs

- 审查需要人工/Agent 执行，钩子只校验是否存在批准记录和 diff 指纹，不替代实际审查。
- 不会自动修改业务代码或绕过钩子。
