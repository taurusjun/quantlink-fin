# Tasks

## 1. 规范更新

- [x] 1.1 在 `AGENTS.md` 新增“分支开发与合并回 main”硬规则，包含适用范围、先切分支、禁止直接提交 main、验证后合并且清理分支；验证：`grep` 检查规则文本存在且表述完整。
- [x] 1.2 在 `CLAUDE.md` 补充同一分支工作流规则（保持与 `@AGENTS.md` 一致）；验证：`grep` 检查 `CLAUDE.md` 包含规则说明。
- [x] 1.3 在仓库文档中记录 GitHub `main` 分支保护/Ruleset 设置建议（Require PR、禁止直接 push/force push、禁止删除 main、管理员不绕过）；验证：审阅 `docs/runbooks/` 相关说明或方案文档与环境一致。

## 2. 校验、提交与合并

- [x] 2.1 执行 `openspec validate add-branch-workflow-rule` 和 `git diff --check`；验证：校验通过、无空白错误。
- [x] 2.2 按新规则创建并 checkout 独立分支提交本次改动，推送分支并通过 PR 合并回 `main`；验证：`git log origin/main` 包含本次提交且临时分支已清理。（注：GitHub 远端保护设置需仓库管理员按方案在 GitHub 页面开启。）
- [x] 2.3 归档 OpenSpec change；验证：`openspec list --json` 无活动变更，`openspec validate --specs` 通过。
