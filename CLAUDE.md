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
