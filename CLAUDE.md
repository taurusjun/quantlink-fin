# quantlink-fin — Claude instructions

Project rules live in `AGENTS.md`; read it before any action.

@AGENTS.md

## OpenSpec workflow — mandatory

Every task that advances project work (code, config, docs, scripts, tests, data) must be driven through OpenSpec (`openspec` CLI): propose/update the change artifacts, get approval, apply the approved change, then validate and archive it.

If `openspec` is not installed, install it first:

```bash
npm install -g @fission-ai/openspec
openspec --version
```

Do not bypass OpenSpec for implementation work. Read-only investigation and answering questions do not modify files and do not need an OpenSpec change.

## Branch workflow — mandatory

Before any project modification, sync `main` and create/checkout a dedicated branch (`feat/<topic>`, `fix/<topic>`, `docs/<topic>`, or `chore/<topic>`). Never develop, commit, or push directly to `main`. After implementation and verification (and OpenSpec archive when applicable), merge the branch back to `main` via PR when GitHub protection is enabled, update local `main`, and delete the temporary branch. GitHub `main` must be protected with a Ruleset/branch protection: require a pull request before merging, block force pushes, restrict deletions, and do not grant bypass to administrators.
