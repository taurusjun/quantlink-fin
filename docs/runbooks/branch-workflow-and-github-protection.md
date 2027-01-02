# 分支开发与 GitHub main 保护

## 项目规则

任何涉及代码、配置、文档、脚本、测试或数据的修改：

1. 先同步 `main` 并 checkout 独立分支，不得直接在 `main` 开发、提交或推送。
2. 在分支上完成实现、测试/验收，以及适用的 OpenSpec 归档。
3. 验证完成后将分支合并回 `main`（GitHub 开启保护时通过 PR 合并），再更新本地 `main` 并删除临时分支。

```bash
git switch main
git pull --ff-only
git switch -c docs/<topic>      # 或 feat/、fix/、chore/
# 修改、验证
git add <files> && git commit -m "..."
git push -u origin docs/<topic>
# 在 GitHub 创建并合并 PR 到 main
git switch main
git pull --ff-only
git branch -d docs/<topic>
git push origin --delete docs/<topic>
```

## GitHub main 分支保护设置

在仓库 `Settings -> Rules -> Rulesets -> New branch ruleset`（推荐）或 `Settings -> Branches` 的经典保护规则中，以 `main` 为目标：

- Target branches：`Include default branch`（确认默认分支为 `main`）或 `Include by pattern` 填 `main`。
- 开启 `Require a pull request before merging`，禁止直接 push `main`；个人仓库可把 Required approvals 设为 `0`，多人协作建议设为 `1`。
- 开启 `Block force pushes`。
- 开启 `Restrict deletions`。
- Ruleset bypass list 留空；经典保护下勾选 `Do not allow bypassing the above settings` 和 `Include administrators`。
- 如已有 CI，可额外要求 status checks 通过；Branch lifecycle 的 `Restrict creations` 不是限制直接 push 必需项。

即使 GitHub 服务端保护暂时未生效或管理员有绕过权限，本项目开发规范仍禁止直接向 `main` 提交。
