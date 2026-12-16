#!/usr/bin/env node
// Commit gate: a `git commit` whose staged change touches Java files is denied
// until java-code-review (.claude/skills/java-code-review) has reviewed exactly
// that change and recorded its verdict here.
//
//   PreToolUse hook (Bash|PowerShell):  node java-review-gate.mjs        (reads hook JSON on stdin)
//   after the review:                   node java-review-gate.mjs approve <APPROVE|COMMENT|REQUEST_CHANGES> [--all]
//
// The approval is bound to a SHA-256 of the staged Java diff, so any further
// change to the staged Java code needs a new review. A BLOCK verdict (any P0)
// cannot be recorded.
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";

const VERDICTS = ["APPROVE", "COMMENT", "REQUEST_CHANGES"];
const GIT_COMMIT = /(?:^|[\s;&|(`'"])git(?:\s+(?:-C|-c|--git-dir|--work-tree)(?:\s+|=)\S+|\s+--?[A-Za-z-]+)*\s+commit\b/;

function git(args) {
  return execFileSync("git", args, { encoding: "utf8", maxBuffer: 256 * 1024 * 1024 });
}

function javaDiff(all) {
  // `git commit -a` also takes tracked, unstaged changes.
  const range = all ? ["diff", "HEAD"] : ["diff", "--cached"];
  return git([...range, "--no-color", "--no-ext-diff", "--", "*.java"]);
}

function fingerprint(diff) {
  return createHash("sha256").update(diff).digest("hex");
}

function markerPath() {
  return git(["rev-parse", "--git-path", "java-code-review.approved"]).trim();
}

function commitsAll(command) {
  const tail = command.slice(command.search(GIT_COMMIT));
  return /\s(?:-[a-zA-Z]*a[a-zA-Z]*|--all)(?=\s|$)/.test(tail.split(/[;&|]/)[0]);
}

function deny(reason) {
  process.stdout.write(JSON.stringify({
    hookSpecificOutput: {
      hookEventName: "PreToolUse",
      permissionDecision: "deny",
      permissionDecisionReason: reason,
    },
  }));
  process.exit(0);
}

function approve(argv) {
  const verdict = (argv[0] || "").toUpperCase();
  const all = argv.includes("--all");
  if (verdict === "BLOCK") {
    console.error("java-code-review verdict is BLOCK (P0 found): fix the P0 issues and review again.");
    process.exit(1);
  }
  if (!VERDICTS.includes(verdict)) {
    console.error(`usage: java-review-gate.mjs approve <${VERDICTS.join("|")}> [--all]`);
    process.exit(2);
  }
  const diff = javaDiff(all);
  if (!diff) {
    console.log("No staged Java changes; nothing to approve.");
    return;
  }
  const record = { fingerprint: fingerprint(diff), verdict, all, at: new Date().toISOString() };
  writeFileSync(markerPath(), JSON.stringify(record) + "\n");
  console.log(`java-code-review ${verdict} recorded for the staged Java diff (${record.fingerprint.slice(0, 12)}).`);
}

function gate() {
  let input = "";
  try {
    input = readFileSync(0, "utf8");
  } catch {
    return;
  }
  let command = "";
  try {
    command = String(JSON.parse(input)?.tool_input?.command ?? "");
  } catch {
    return;
  }
  if (!GIT_COMMIT.test(command)) return;

  let diff;
  try {
    diff = javaDiff(commitsAll(command));
  } catch {
    return; // not in a git work tree (e.g. `git -C elsewhere commit`): nothing to gate here
  }
  if (!diff) return;

  const expected = fingerprint(diff);
  const marker = markerPath();
  if (existsSync(marker)) {
    try {
      const record = JSON.parse(readFileSync(marker, "utf8"));
      if (record.fingerprint === expected && VERDICTS.includes(record.verdict)) return;
    } catch {
      // unreadable marker: treat as not reviewed
    }
  }
  const all = commitsAll(command) ? " --all" : "";
  deny(
    "This commit contains Java changes that java-code-review has not reviewed yet. "
      + "Run the java-code-review skill on the staged diff (git diff --cached -- '*.java') first. "
      + "If its conclusion is BLOCK, fix every P0 and review again. Otherwise record the verdict with "
      + `\`node .claude/hooks/java-review-gate.mjs approve <APPROVE|COMMENT|REQUEST_CHANGES>${all}\` `
      + "and retry the commit. Any later change to the staged Java code needs a new review.",
  );
}

const [mode, ...rest] = process.argv.slice(2);
if (mode === "approve") approve(rest);
else gate();
