// scripts/check-conventions.mjs のテスト（node --test scripts/check-conventions.test.mjs）。
// → docs/development/branch-and-pr.md の「ブランチ名」「コミットメッセージ」「PR」・issues-and-adr.md の「Issue の書き方」

import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import {
  TYPES,
  checkBranch,
  checkCommitMessage,
  checkHookInput,
  checkIssue,
  checkPr,
  findGhCalls,
  splitCommands,
} from "./check-conventions.mjs";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const ok = (errors) => assert.deepEqual(errors, []);
const ng = (errors, pattern) => {
  assert.ok(errors.length > 0, "止まるはず");
  if (pattern) assert.match(errors.join("\n"), pattern);
};

test("種類の語彙が branch-and-pr.md の表と同じ", () => {
  const md = readFileSync(join(ROOT, "docs/development/branch-and-pr.md"), "utf8");
  const section = md.split("## 種類（type）")[1].split("\n## ")[0];
  const inTable = [...section.matchAll(/^\| `(\w+)`/gm)].map((m) => m[1]);
  assert.deepEqual(inTable, TYPES);
});

test("コミットメッセージ: 形式に合うもの・git が作るものは通す", () => {
  ok(checkCommitMessage("feat(history): 経路の詳細に立ち寄りの数を出す\n\n本文\n"));
  ok(checkCommitMessage("docs: 用語集を直す"));
  ok(checkCommitMessage("build(deps)!: AGP を 9 に上げる"));
  ok(checkCommitMessage("# コメント\n\nfix(tracking): 記録が止まるのを直す"));
  ok(checkCommitMessage("Merge branch 'main' into feat/foo"));
  ok(checkCommitMessage('Revert "feat: 何か"'));
  ok(checkCommitMessage("fixup! feat: 何か"));
  ok(checkCommitMessage(""));
});

test("コミットメッセージ: 形式に合わないと直し方を出す", () => {
  ng(checkCommitMessage("経路の詳細を直す"), /<種類>\(<範囲>\): <日本語の要約>/);
  ng(checkCommitMessage("feature(history): 直す"), /feature → feat/);
  ng(checkCommitMessage("fix: update map"), /日本語/);
  ng(checkCommitMessage("fix: 地図を直す。"), /句点/);
  ng(checkCommitMessage("fix(Map): 地図を直す"), /範囲/);
  ng(checkCommitMessage("fix:地図を直す"));
  ng(checkCommitMessage("fix: map"), /git commit --amend/);
});

test("ブランチ名: 通すもの", () => {
  ok(checkBranch("feat/manual-add-stop"));
  ok(checkBranch("ci/mechanical-guards"));
  ok(checkBranch("fix/android-16-crash"));
  ok(checkBranch("dependabot/gradle/android/foo-1.2.3"));
  ok(checkBranch("main"));
});

test("ブランチ名: 弾いて git branch -m を示す", () => {
  ng(checkBranch("feature/foo"), /git branch -m feat\/foo/);
  ng(checkBranch("claude/happy-joliot-167395"), /Claude Desktop.*\n.*git branch -m/);
  ng(checkBranch("fix/Map_Crash"), /ハイフン/);
  ng(checkBranch("docs/rules-20261212"), /日付/);
  ng(checkBranch("docs/rules-2026-12-12"), /日付/);
  ng(checkBranch("fix/issue-385"), /番号/);
  ng(checkBranch("fix/foo-2"), /連番/);
  ng(checkBranch("foo"), /git branch -m/);
});

test("PR: タイトルと本文の Closes・Refs", () => {
  ok(
    checkPr({
      title: "ci(claude): 形式を機械で見る",
      body: "## 概要\n\nCloses #385, closes #387\n",
    }),
  );
  ok(checkPr({ title: "fix: 直す", body: "Refs #12" }));
  ng(checkPr({ title: "Update foo", body: "Closes #1" }), /リリースノート/);
  ng(
    checkPr({ title: "fix: 直す", body: "## 概要\n<!-- Closes #1 -->\nCloses #\n" }),
    /Closes #<番号>/,
  );
});

test("Issue: 見出しと種類のラベル", () => {
  const body = "## 背景\n\na\n\n## やること\n\nb\n\n## 完了の条件\n\n- [ ] c\n";
  ok(checkIssue({ body, labels: ["feat", "idea"] }));
  ng(checkIssue({ body: "## 背景\n\n## やること\n", labels: ["feat"] }), /完了の条件/);
  ng(checkIssue({ body, labels: ["idea"] }), /種類のラベル/);
  ng(checkIssue({ body, labels: ["feat", "fix"] }), /1 つだけ/);
});

test("コマンドの分解: 引用符・区切り・PowerShell の逃がし", () => {
  assert.deepEqual(splitCommands(`cd x && gh pr create --title 'a b' --body-file "c d"; echo`), [
    ["cd", "x"],
    ["gh", "pr", "create", "--title", "a b", "--body-file", "c d"],
    ["echo"],
  ]);
  assert.deepEqual(splitCommands('gh pr edit 1 --title "a `"b`""', "powershell"), [
    ["gh", "pr", "edit", "1", "--title", 'a "b"'],
  ]);
  const [call] = findGhCalls(
    'S=/tmp/x; gh issue create -t "題" -F "$S/b.md" -l feat,no-requirement --label ci',
  );
  assert.equal(call.kind, "issue create");
  assert.equal(call.title, "題");
  assert.equal(call.bodyFile, "$S/b.md");
  assert.deepEqual(call.labels, ["feat", "no-requirement", "ci"]);
  assert.equal(call.vars.S, "/tmp/x");
  assert.deepEqual(findGhCalls("gh pr view 1 && git commit -m 'gh pr create'"), []);
});

function hook(command, tool = "Bash") {
  return checkHookInput({ tool_name: tool, cwd: dir, tool_input: { command } });
}
const dir = mkdtempSync(join(tmpdir(), "check-conventions-"));
writeFileSync(join(dir, "pr.md"), "## 概要\n\nCloses #385\n");
writeFileSync(join(dir, "nopr.md"), "## 概要\n\nCloses #\n");
writeFileSync(join(dir, "issue.md"), "## 背景\n\n## やること\n\n## 完了の条件\n");

test("フック: 形式に合う gh は通す・関係ないコマンドは見ない", () => {
  ok(
    hook("gh pr create --base main --head ci/x --title 'ci(claude): 形式を見る' --body-file pr.md"),
  );
  ok(hook(`gh issue create --title 題 --label chore --body-file "${join(dir, "issue.md")}"`));
  ok(hook("gh pr edit 12 --add-label ci"));
  ok(hook("gh pr list && git status"));
  ok(hook(`$b = "x"; gh pr create --title "fix: 直す" --body-file pr.md`, "PowerShell"));
});

test("フック: 形式に合わない gh を止めて直し方を出す", () => {
  ng(hook("gh pr create --title 'Update docs' --body-file pr.md"), /gh pr create: PR のタイトル/);
  ng(hook("gh pr create --title 'fix: 直す' --body-file nopr.md"), /Closes #<番号>/);
  ng(hook("gh pr create --title 'fix: 直す' --body 'Closes #1'"), /--body-file/);
  ng(hook("gh pr create --fill"), /--body-file/);
  ng(hook("gh pr edit 3 --title 'wip'"), /PR のタイトル/);
  ng(hook("gh issue create --title 題 --body-file issue.md"), /種類のラベル/);
  ng(hook("gh issue create --title 題 --label fix --body-file nopr.md"), /背景/);
  ng(hook('gh pr create --title "fix: 直す" --body-file "$NOPE/x.md"'), /読めない/);
});
