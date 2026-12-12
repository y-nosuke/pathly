#!/usr/bin/env node
// ブランチ名・コミットメッセージ・PR のタイトルと本文・Issue の本文の形式を見る（#385）。
// 規則の文章は docs/development/branch-and-pr.md・issues-and-adr.md。ここはそれを機械で見る 1 か所で、
// git のフック（.githooks/）・Claude Code の PreToolUse フック（.claude/hooks/check-gh-conventions.sh）・
// CI（.github/workflows/pr-conventions.yml）から呼ぶ。落ちたときは直し方を stderr に出して終了コード 1（hook は 2）。
//
// 使い方（Node 18 以上、追加のパッケージは要らない）:
//   node scripts/check-conventions.mjs commit-msg <メッセージのファイル>   # .githooks/commit-msg
//   node scripts/check-conventions.mjs pre-push <リモート名>               # .githooks/pre-push（標準入力に押す ref）
//   node scripts/check-conventions.mjs branch <ブランチ名>
//   node scripts/check-conventions.mjs pr [--title T] [--body-file F]      # 省くと環境変数 PR_TITLE・PR_BODY（CI）
//   node scripts/check-conventions.mjs hook                                # 標準入力に PreToolUse の JSON
//   node scripts/check-conventions.mjs build-tree                          # 作業ツリーの中身の tree（run-build.sh の始め）
//   node scripts/check-conventions.mjs record-build <tree>                 # run-build.sh が通った印を残す（成功したとき）

import { execFileSync } from "node:child_process";
import { copyFileSync, existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { isAbsolute, join, resolve } from "node:path";
import { pathToFileURL } from "node:url";

// branch-and-pr.md の「種類（type）」の表と同じ（テストで食い違いを見る）
export const TYPES = ["feat", "fix", "perf", "refactor", "test", "docs", "build", "ci", "chore"];
const TYPE_RE = TYPES.join("|");
const RULES_BRANCH = "docs/development/branch-and-pr.md";
const RULES_ISSUE = "docs/development/issues-and-adr.md";

// run-build.sh が読むパス。push するコミットとこれが同じ中身なら、run-build.sh を通したとみなす
export const BUILD_PATHS = ["android", "docs/specs", "scripts"];
const BUILD_MARK = "pathly-run-build-ok";
const RUN_BUILD = ".claude/skills/emulator-check/run-build.sh";

const JAPANESE = /[\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Han}]/u;
const SUBJECT = new RegExp(`^(${TYPE_RE})(\\([a-z0-9-]+\\))?!?: (.+)$`);

// ---- 1 行の要約（コミットの 1 行目・PR タイトル） ------------------------------------------

/** 形式に合えば []、合わなければ直し方の行を返す。 */
export function checkSubject(line, what) {
  const m = SUBJECT.exec(line);
  if (!m) {
    const head = /^([A-Za-z]+)(\([^)]*\))?!?:/.exec(line);
    const hint =
      head && !TYPES.includes(head[1])
        ? `「${head[1]}」は種類に無い。${TYPES.join(" / ")} から選ぶ（feature → feat）。`
        : `「<種類>(<範囲>): <日本語の要約>」にする。種類は ${TYPES.join(" / ")}、範囲は小文字の英数とハイフン（省いてよい）。`;
    return [
      `${what}「${line}」が形式に合わない。`,
      hint,
      `例: feat(history): 経路の詳細に立ち寄りの数を出す`,
    ];
  }
  const summary = m[3];
  const errors = [];
  if (!JAPANESE.test(summary))
    errors.push(`${what}の要約「${summary}」は日本語で、何が変わるかを書く。`);
  if (/[。.]$/.test(summary)) errors.push(`${what}の要約の末尾の句点（${summary.at(-1)}）を取る。`);
  return errors;
}

// ---- コミットメッセージ ------------------------------------------------------------------

/** git が作るメッセージ（マージ・リバート・fixup! など）は通す。 */
export function checkCommitMessage(text) {
  const lines = text.split(/\r?\n/);
  const cut = lines.findIndex((l) => /^# -+ >8 -+$/.test(l)); // git commit -v の区切り
  const subject = (cut < 0 ? lines : lines.slice(0, cut)).find(
    (l) => l.trim() !== "" && !l.startsWith("#"),
  );
  if (subject === undefined) return []; // 空のメッセージは git 自身が止める
  if (/^(Merge |Revert "|(fixup|squash|amend)! )/.test(subject)) return [];
  const errors = checkSubject(subject.trim(), "コミットの 1 行目");
  if (errors.length)
    errors.push(
      `直し方: 1 行目を直して git commit をやり直す（入れた後のコミットなら git commit --amend。→ ${RULES_BRANCH} の「コミットメッセージ」）。`,
    );
  return errors;
}

// ---- ブランチ名 --------------------------------------------------------------------------

export function checkBranch(name) {
  if (name === "main" || name.startsWith("dependabot/")) return [];
  const fix = (suggest) => [
    `直し方: git branch -m ${suggest} で付け直してから push する（→ ${RULES_BRANCH} の「ブランチ名」）。`,
  ];
  const slash = name.indexOf("/");
  const prefix = slash < 0 ? "" : name.slice(0, slash);
  const rest = slash < 0 ? name : name.slice(slash + 1);
  if (prefix === "feature") {
    return [
      `ブランチ名「${name}」の feature/ は使わない（feat/ に揃える）。`,
      ...fix(`feat/${rest}`),
    ];
  }
  if (!TYPES.includes(prefix)) {
    const why = prefix === "claude" ? "（Claude Desktop が付けた名前のまま）" : "";
    return [
      `ブランチ名「${name}」が「<種類>/<英語のケバブケース>」でない${why}。種類は ${TYPES.join(" / ")}。`,
      ...fix("<種類>/<何をするかの英語のケバブケース>"),
    ];
  }
  if (!/^[a-z0-9]+(-[a-z0-9]+)*$/.test(rest)) {
    return [
      `ブランチ名「${name}」の「${rest}」は、小文字の英数をハイフンでつないだ形にする。`,
      ...fix(`${prefix}/<英語のケバブケース>`),
    ];
  }
  // 日付（4 桁以上の数）・末尾の連番や番号（-2・issue-385）。途中の短い数（android-16-crash）は通す
  const words = rest.split("-");
  if (words.some((w) => /^\d{4,}$/.test(w)) || /^\d+$/.test(words.at(-1))) {
    return [
      `ブランチ名「${name}」に日付・連番・番号を入れない。何をするかの語だけにする。`,
      ...fix(`${prefix}/<英語のケバブケース>`),
    ];
  }
  return [];
}

// ---- PR・Issue の本文 --------------------------------------------------------------------

const stripComments = (md) => md.replace(/<!--[\s\S]*?-->/g, "");

export function checkPrBody(body) {
  if (/\b(closes|refs)\s+#\d+/i.test(stripComments(body))) return [];
  return [
    "PR の本文に結ぶ Issue が無い。Closes #<番号>（マージで閉じる）か Refs #<番号>（一部だけ）を書く。",
    `Issue が無ければ先に立てる（Dependabot の PR だけは例外。→ ${RULES_BRANCH} の「PR」）。`,
  ];
}

export function checkPr({ title, body }) {
  const errors = [];
  if (title !== undefined) {
    const e = checkSubject(title, "PR のタイトル");
    if (e.length)
      errors.push(
        ...e,
        `PR のタイトルはそのままリリースノートの 1 行になる（→ ${RULES_BRANCH} の「PR」）。`,
      );
  }
  if (body !== undefined) errors.push(...checkPrBody(body));
  return errors;
}

export const ISSUE_HEADINGS = ["背景", "やること", "完了の条件"];

export function checkIssue({ body, labels }) {
  const errors = [];
  const text = stripComments(body);
  const missing = ISSUE_HEADINGS.filter((h) => !new RegExp(`^##\\s*${h}\\s*$`, "m").test(text));
  if (missing.length) {
    errors.push(
      `Issue の本文に見出し ${missing.map((h) => `「## ${h}」`).join("・")} が無い。背景・やること・完了の条件を必ず書く。`,
    );
  }
  const types = labels.filter((l) => TYPES.includes(l));
  if (types.length !== 1) {
    errors.push(
      `種類のラベルを 1 つだけ付ける（--label <種類>。${TYPES.join(" / ")}）。今は${types.length ? ` ${types.join("・")}` : "無い"}。`,
    );
  }
  if (errors.length) errors.push(`→ ${RULES_ISSUE} の「Issue の書き方」`);
  return errors;
}

// ---- コマンドの文字列から gh の呼び出しを拾う（PreToolUse フック） ---------------------------

/**
 * シェル（bash・PowerShell）のコマンドを、単語の並びに分ける。`&&`・`||`・`;`・`|`・改行でコマンドを区切る。
 * 引用符（'…'・"…"）の中は 1 語。bash の \ と PowerShell の ` で次の 1 文字を逃がす。展開はしない。
 */
export function splitCommands(command, shell = "bash") {
  const esc = shell === "powershell" ? "`" : "\\";
  const commands = [];
  let words = [];
  let word = null;
  const endWord = () => {
    if (word !== null) words.push(word);
    word = null;
  };
  const endCommand = () => {
    endWord();
    if (words.length) commands.push(words);
    words = [];
  };
  for (let i = 0; i < command.length; i++) {
    const c = command[i];
    if (c === "'") {
      const j = command.indexOf("'", i + 1);
      const end = j < 0 ? command.length : j;
      word = (word ?? "") + command.slice(i + 1, end);
      i = end;
    } else if (c === '"') {
      word = word ?? "";
      for (i++; i < command.length && command[i] !== '"'; i++) {
        if (
          command[i] === esc &&
          i + 1 < command.length &&
          (shell === "powershell" || '"\\$`'.includes(command[i + 1]))
        )
          i++;
        word += command[i];
      }
    } else if (c === esc && i + 1 < command.length) {
      if (command[i + 1] !== "\n") word = (word ?? "") + command[i + 1];
      i++;
    } else if (c === "\n" || c === ";" || c === "|" || (c === "&" && command[i + 1] === "&")) {
      if (c === "&" || (c === "|" && command[i + 1] === "|")) i++;
      endCommand();
    } else if (/\s/.test(c)) {
      endWord();
    } else {
      word = (word ?? "") + c;
    }
  }
  endCommand();
  return commands;
}

/** gh pr create|edit・gh issue create の呼び出しを、オプションを読み分けて返す。 */
export function findGhCalls(command, shell = "bash") {
  const calls = [];
  const vars = {};
  for (const words of splitCommands(command, shell)) {
    let k = 0;
    // 頭の VAR=値（bash）。後の --body-file "$VAR/x" の展開に使う
    while (k < words.length && /^[A-Za-z_]\w*=/.test(words[k])) {
      const eq = words[k].indexOf("=");
      vars[words[k].slice(0, eq)] = words[k].slice(eq + 1);
      k++;
    }
    if (words.length - k === 1 && /^\$\w+=/.test(words[k])) continue; // PowerShell の $VAR=値（展開はしない）
    if (words[k] !== "gh" && !/(^|[\\/])gh(\.exe)?$/.test(words[k] ?? "")) continue;
    const [obj, verb] = [words[k + 1], words[k + 2]];
    const kind = `${obj} ${verb}`;
    if (!["pr create", "pr edit", "issue create"].includes(kind)) continue;
    const call = { kind, labels: [], flags: new Set(), vars };
    const take = (name, value) => {
      if (name === "title") call.title = value;
      else if (name === "body-file") call.bodyFile = value;
      else if (name === "body") call.body = value;
      else if (name === "label" || name === "add-label")
        call.labels.push(...value.split(",").map((s) => s.trim()));
    };
    const short = { t: "title", F: "body-file", b: "body", l: "label" };
    const withValue = new Set([
      "title",
      "body-file",
      "body",
      "label",
      "add-label",
      "repo",
      "base",
      "head",
      "assignee",
      "milestone",
      "project",
      "reviewer",
      "template",
      "R",
      "B",
      "H",
      "a",
      "m",
      "p",
      "r",
      "T",
    ]);
    for (let i = k + 3; i < words.length; i++) {
      const w = words[i];
      let m;
      if ((m = /^--([\w-]+)=(.*)$/s.exec(w))) (take(m[1], m[2]), call.flags.add(m[1]));
      else if ((m = /^--([\w-]+)$/.exec(w))) {
        call.flags.add(m[1]);
        if (withValue.has(m[1])) take(m[1], words[++i] ?? "");
      } else if ((m = /^-(\w)$/.exec(w))) {
        const name = short[m[1]] ?? m[1];
        call.flags.add(name);
        if (withValue.has(name) || short[m[1]]) take(name, words[++i] ?? "");
      }
    }
    calls.push(call);
  }
  return calls;
}

/** --body-file のパスを、node が読めるパスにする。読めなければ null。 */
export function resolveBodyFile(p, { cwd, vars = {}, env = process.env } = {}) {
  let path = p.replace(/\$\{?(\w+)\}?/g, (all, name) => vars[name] ?? env[name] ?? all);
  if (path.includes("$")) return null;
  if (path.startsWith("~/")) path = join(env.HOME ?? env.USERPROFILE ?? "", path.slice(2));
  if (process.platform === "win32" && path.startsWith("/")) {
    const drive = /^\/([a-zA-Z])\/(.*)$/.exec(path);
    if (drive) path = `${drive[1]}:/${drive[2]}`;
    else {
      try {
        path = execFileSync("cygpath", ["-w", path], { encoding: "utf8" }).trim();
      } catch {
        return null;
      }
    }
  }
  return isAbsolute(path) ? path : resolve(cwd ?? process.cwd(), path);
}

/** PreToolUse の入力から、止める理由（直し方つき）を返す。止めないなら []。 */
export function checkHookInput(input) {
  const command = input?.tool_input?.command;
  if (typeof command !== "string" || !command.includes("gh")) return [];
  const shell = input.tool_name === "PowerShell" ? "powershell" : "bash";
  const errors = [];
  for (const call of findGhCalls(command, shell)) {
    const head = `gh ${call.kind}:`;
    if (
      call.body !== undefined ||
      call.flags.has("fill") ||
      call.flags.has("fill-first") ||
      call.flags.has("fill-verbose") ||
      call.flags.has("web") ||
      call.flags.has("template")
    ) {
      errors.push(
        `${head} 本文は --body-file <ファイル> で渡す（--body・--fill・--web・--template は使わない。→ CLAUDE.md の「進め方」）。`,
      );
      continue;
    }
    if (call.kind !== "pr edit" && (call.title === undefined || call.bodyFile === undefined)) {
      errors.push(`${head} --title と --body-file を渡す（聞き返しの画面を出さない）。`);
      continue;
    }
    let body;
    if (call.bodyFile !== undefined) {
      const path =
        call.bodyFile === "-"
          ? null
          : resolveBodyFile(call.bodyFile, { cwd: input.cwd, vars: call.vars });
      if (path === null || !existsSync(path)) {
        errors.push(
          `${head} --body-file「${call.bodyFile}」を読めない。変数や標準入力を使わず、書き出したファイルのパスを直に渡す。`,
        );
        continue;
      }
      body = readFileSync(path, "utf8");
    }
    const found =
      call.kind === "issue create"
        ? checkIssue({ body, labels: call.labels })
        : checkPr({ title: call.title, body });
    errors.push(...found.map((e, i) => (i === 0 ? `${head} ${e}` : e)));
  }
  return errors;
}

// ---- run-build.sh を通した印（pre-push） --------------------------------------------------

const git = (args, opts = {}) => execFileSync("git", args, { encoding: "utf8", ...opts }).trim();
const gitOk = (args) => {
  try {
    execFileSync("git", args, { stdio: "ignore" });
    return true;
  } catch {
    return false;
  }
};

/** 作業ツリーの中身（未コミット・追跡していないファイルも。.gitignore は除く）の tree のハッシュ。 */
export function buildTree() {
  const top = git(["rev-parse", "--show-toplevel"]);
  const index = git(["rev-parse", "--path-format=absolute", "--git-path", "index"]);
  const tmp = join(tmpdir(), `pathly-build-index-${process.pid}`);
  try {
    if (existsSync(index)) copyFileSync(index, tmp);
    const env = { ...process.env, GIT_INDEX_FILE: tmp };
    git(["add", "-A"], { cwd: top, env, stdio: ["ignore", "pipe", "ignore"] }); // 改行の変換の警告は要らない
    return git(["write-tree"], { cwd: top, env });
  } finally {
    rmSync(tmp, { force: true });
  }
}

const markPath = () => git(["rev-parse", "--path-format=absolute", "--git-path", BUILD_MARK]);

/** run-build.sh が通った tree を、worktree ごとの git ディレクトリに残す。 */
export function recordBuild(tree) {
  writeFileSync(markPath(), `${tree}\n`);
}

/** push するコミットが、run-build.sh を通した中身か（run-build.sh が読むパスだけ比べる）。 */
export function checkBuilt(sha, base = "origin/main") {
  const mergeBase = gitOk(["rev-parse", "--verify", "-q", base])
    ? git(["merge-base", base, sha])
    : null;
  // main から run-build.sh が読むパスを変えていない（ドキュメント・スキル・設定だけ）→ 見ない
  if (mergeBase && gitOk(["diff", "--quiet", mergeBase, sha, "--", ...BUILD_PATHS])) return [];
  const mark = existsSync(markPath()) ? readFileSync(markPath(), "utf8").trim() : "";
  if (mark && gitOk(["diff", "--quiet", mark, sha, "--", ...BUILD_PATHS])) return [];
  return [
    `push するコミット ${sha.slice(0, 8)} の ${BUILD_PATHS.join("/・")}/ が、${RUN_BUILD} を通した中身と違う${mark ? "" : "（この worktree で通した印が無い）"}。`,
    `直し方: ${RUN_BUILD} を回し、通ってから push し直す（ドキュメント・スキル・設定だけの直しなら回し直さなくてよい）。`,
  ];
}

/** pre-push の標準入力（<ローカルの ref> <sha> <リモートの ref> <sha> の行）を見る。 */
export function checkPrePush(stdin) {
  const errors = [];
  for (const line of stdin.split(/\r?\n/)) {
    const [, localSha, remoteRef] = line.trim().split(/\s+/);
    if (!remoteRef || /^0+$/.test(localSha) || !remoteRef.startsWith("refs/heads/")) continue; // 削除・タグ
    const branch = remoteRef.slice("refs/heads/".length);
    if (branch === "main") continue; // main への push は ruleset と ask が守る
    errors.push(...checkBranch(branch));
    errors.push(...checkBuilt(localSha));
  }
  return errors;
}

// ---- 入口 --------------------------------------------------------------------------------

function readStdin() {
  try {
    return readFileSync(0, "utf8");
  } catch {
    return "";
  }
}

function arg(args, name) {
  const i = args.indexOf(name);
  return i < 0 ? undefined : args[i + 1];
}

function main([cmd, ...args]) {
  let errors;
  switch (cmd) {
    case "commit-msg":
      errors = checkCommitMessage(readFileSync(args[0], "utf8"));
      break;
    case "branch":
      errors = checkBranch(args[0] ?? git(["branch", "--show-current"]));
      break;
    case "pre-push":
      errors = checkPrePush(readStdin());
      break;
    case "pr": {
      const file = arg(args, "--body-file");
      const title = arg(args, "--title") ?? process.env.PR_TITLE;
      const body = file !== undefined ? readFileSync(file, "utf8") : process.env.PR_BODY;
      errors = checkPr({ title: title ?? "", body: body ?? "" });
      break;
    }
    case "hook": {
      let input;
      try {
        input = JSON.parse(readStdin());
      } catch {
        console.error(
          "形式の検査のフックが入力（JSON）を読めなかった。gh の形式は docs/development/branch-and-pr.md を見て自分で確かめる。",
        );
        return 2;
      }
      errors = checkHookInput(input);
      if (errors.length) {
        console.error(errors.join("\n"));
        return 2; // PreToolUse: 終了コード 2 で止め、stderr を Claude に返す
      }
      return 0;
    }
    case "build-tree":
      console.log(buildTree());
      return 0;
    case "record-build":
      recordBuild(args[0] ?? buildTree());
      return 0;
    default:
      console.error("使い方は scripts/check-conventions.mjs の先頭のコメントを見る。");
      return 2;
  }
  if (errors.length) {
    console.error(errors.join("\n"));
    return 1;
  }
  return 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  process.exitCode = main(process.argv.slice(2));
}
