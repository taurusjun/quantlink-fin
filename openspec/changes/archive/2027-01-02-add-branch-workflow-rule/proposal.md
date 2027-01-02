# Proposal

## Why

当前仓库允许直接在 `main` 上开发和提交，容易把未完成、未验证的改动直接推到主分支，也不利于按主题隔离改动和追踪回溯。需要在项目开发规范中明确“先 checkout 分支开发，完成后再合并回 main”的强制流程，并与 GitHub 分支保护设置配合。

## What Changes

- 在 `AGENTS.md` 的项目规范中新增分支工作流硬规则：
  - 任何涉及代码、配置、文档、脚本、测试或数据的修改，实施前必须先基于最新 `main` 创建并 checkout 独立分支。
  - 不得直接在 `main` 上开发或提交。
  - 改动在该分支完成、验证通过后，合并回 `main`；合并后同步更新本地 `main` 并清理临时分支。
- 在 `CLAUDE.md` 中补充同一规则，保持 Claude/OpenCode 读取一致。
- 说明 GitHub 侧建议开启的 `main` 分支保护/Ruleset 设置（需仓库管理员在 GitHub 页面操作，不写入代码）。
- 不改动现有 OpenSpec 流程、CTP Adapter 代码、构建脚本或运行配置。

## Capabilities

### New Capabilities

无（纯开发规范文档修改，不涉及运行时系统行为；本变更设置 `skip_specs: true`）。

### Modified Capabilities

无。

## Impact

- 仅修改 `AGENTS.md`、`CLAUDE.md` 以及本 OpenSpec change 工件。
- 后续所有项目修改都必须走“分支开发 -> 验证 -> 合并回 main”流程；不会自动改变现有代码或数据库。
