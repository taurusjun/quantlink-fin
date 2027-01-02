# development-workflow/java-code-review Specification

## Purpose
确保所有 Java 新代码/修改在提交前都经过统一的 `java-code-review` 规则扫描，并留下与 staged diff 绑定的审查记录。

## Requirements

### Requirement: Java 改动提交前必须扫描
任何涉及 Java 代码新增或修改的提交 SHALL 在执行 `git commit` 前调用 `.claude/skills/java-code-review` skill 对 staged Java diff 进行扫描；审查 MUST 覆盖 N+1 查询、全限定类名、请求唯一键与日志关联、生产 Mock/Fake 静默回退、裸 JDBC、手拼 JSON 六类规则。

#### Scenario: 提交包含 Java 改动
- **WHEN** 开发者准备提交包含 `*.java` 改动的 staged diff
- **THEN** 必须先完成 `java-code-review` 扫描并修复问题，再通过 `node .claude/hooks/java-review-gate.mjs approve <verdict>` 记录审查结论；未记录时提交钩子拒绝提交

#### Scenario: 审查结论为 BLOCK
- **WHEN** 审查发现 P0 问题（结论 `BLOCK`）
- **THEN** 必须修复所有 P0 并重新扫描，不得记录 BLOCK 或继续提交

### Requirement: 审查证据可追溯
审查结论 MUST 与当前 staged Java diff 指纹绑定；Java diff 变化后 MUST 重新扫描并记录新的结论。

#### Scenario: staged diff 变化
- **WHEN** 审查记录生成后又修改了 staged Java 代码
- **THEN** 原审查记录失效，提交前必须重新扫描并记录
