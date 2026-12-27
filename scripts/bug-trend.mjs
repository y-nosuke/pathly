#!/usr/bin/env node
// 不具合（`fix` の Issue）の傾向を集計する。手順は .claude/skills/bug-trend/SKILL.md、
// 記録の書き方は docs/development/issues-and-adr.md の「不具合の Issue に足すこと」。
//
// - 機能（パッケージ）別: 直したコミットが触ったアプリ本体（com.pathly）のパッケージ。
//   並べるコミット数・変更行数は、同じ期間の main の履歴から数える。
// - 時期別: Issue を作った月。
// - きっかけ別: `## 不具合の記録` の「きっかけ」。無ければ「記録なし」。
//
// 使い方（gh にログインしていて、`git fetch origin` した後に。Node 18 以上、追加のパッケージは要らない）:
//   node scripts/bug-trend.mjs                      # 3 つの表
//   node scripts/bug-trend.mjs --since 2026-12-01   # その日以降に作った Issue だけ
//   node scripts/bug-trend.mjs --list               # Issue ごとの記録（パッケージ・入った時期・漏れた理由）も出す
//
// 取れなかったもの（Issue の取りこぼし・手元に無いコミット）があれば、知らせて終了コード 1。

import { execFileSync } from "node:child_process";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const REPO = { owner: "y-nosuke", name: "pathly" };
const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const APP_DIR = "android/app/src/main/java/com/pathly/";
export const NO_RECORD = "記録なし";
export const NO_PR = "（直した PR なし）";
export const NOT_APP = "（アプリのコードの外）";
export const OPEN = "（未修正）";

// 上から順に当てる。「エミュレータでのテスト」はエミュレータ、のように場所の言葉を先に見る。
const TRIGGERS = [
  [/エミュレータ/, "エミュレータ"],
  [/スマホ|実機|ふだん使/, "スマホ・ふだん使い"],
  [/コードを読|レビュー/, "コードを読んで・レビュー"],
  [/テスト|CI/, "テスト・CI"],
];

export const USAGE = "使い方: node scripts/bug-trend.mjs [--since YYYY-MM-DD] [--list]";

// 知らない引数があれば null。
export function parseArgs(args) {
  const options = { since: null, list: false };
  for (let i = 0; i < args.length; i++) {
    if (args[i] === "--list") options.list = true;
    else if (args[i] === "--since" && /^\d{4}-\d{2}-\d{2}$/.test(args[i + 1] ?? "")) {
      options.since = args[++i];
    } else return null;
  }
  return options;
}

// GitHub の UTC の時刻を、この PC の日付にする（git の --since と境目を揃える）。
export function localDate(iso) {
  const d = new Date(iso);
  const two = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`;
}

// Issue を直したマージ済みの PR。Closes で閉じたものと、`Refs #番号` の fix の PR
// （（マージ後）の項目が残ると Refs になる）。
export function fixingPrs(issue) {
  const refs = new RegExp(`\\brefs:? +#${issue.number}(?!\\d)`, "i");
  const referring = issue.timelineItems.nodes
    .map((n) => n.source)
    .filter((p) => p?.title?.startsWith("fix") && refs.test(p.body));
  const prs = [...issue.closedByPullRequestsReferences.nodes, ...referring].filter((p) => p.merged);
  return [...new Map(prs.map((p) => [p.number, p])).values()];
}

// 不具合ではないとして閉じたもの（重複・対応しない）は数えない。
export const isNotABug = (issue) => ["NOT_PLANNED", "DUPLICATE"].includes(issue.stateReason);

export function parseRecord(body) {
  const section = (body ?? "").split(/^## 不具合の記録[ \t]*\r?$/m)[1]?.split(/^## /m)[0];
  const line = (head) =>
    section?.match(new RegExp(`^- ${head}[ \\t]*[:：](.*)$`, "m"))?.[1].trim() || null;
  return { trigger: line("きっかけ"), since: line("入った時期"), reason: line("漏れた理由") };
}

export function classifyTrigger(text) {
  if (!text) return NO_RECORD;
  if (text.startsWith("不明")) return "不明";
  return TRIGGERS.find(([pattern]) => pattern.test(text))?.[1] ?? "その他";
}

// アプリ本体のファイルなら "presentation/plans" のようなパッケージ。それ以外は null。
export function packageOf(path) {
  if (!path.startsWith(APP_DIR)) return null;
  const dirs = path.slice(APP_DIR.length).split("/").slice(0, -1);
  return dirs.slice(0, 2).join("/") || "（直下）";
}

// numstat の名前の変更（"a/{x => y}/f"・"a => b"）は、移った先の名前にする。
export function renamedPath(path) {
  return path
    .replace(/\{[^{}]* => ([^{}]*)\}/, "$1")
    .replace(/^.* => /, "")
    .replaceAll("//", "/");
}

export function closes(message, number) {
  return new RegExp(`\\b(close[sd]?|fix(es|ed)?|resolve[sd]?):? +#${number}(?!\\d)`, "i").test(
    message,
  );
}

// PR のどのファイルが、この Issue の直しか。PR が 1 つの Issue だけを閉じるなら PR の全部。
// 複数閉じるなら `Closes #番号` を持つコミットのぶん（そういうコミットが無ければ PR の全部）。
export function filesForIssue(number, pr) {
  if (pr.closingCount > 1) {
    const own = pr.commits.filter((c) => closes(c.message, number));
    if (own.length > 0) return { files: own.flatMap((c) => c.files), shared: false };
    return { files: pr.files, shared: true };
  }
  return { files: pr.files, shared: false };
}

export function describeIssue(issue) {
  const record = parseRecord(issue.body);
  let shared = false;
  const files = issue.prs.flatMap((pr) => {
    const found = filesForIssue(issue.number, pr);
    shared ||= found.shared;
    return found.files;
  });
  let packages = [...new Set(files.map(packageOf).filter(Boolean))].sort();
  if (packages.length === 0) {
    packages = [issue.state === "OPEN" ? OPEN : issue.prs.length ? NOT_APP : NO_PR];
  }
  return {
    number: issue.number,
    title: issue.title,
    month: localDate(issue.createdAt).slice(0, 7),
    packages,
    category: classifyTrigger(record.trigger),
    record,
    shared,
  };
}

// commits: [{ files: [{ path, added, deleted }] }]
export function churnByPackage(commits) {
  const totals = new Map();
  for (const commit of commits) {
    const touched = new Set();
    for (const { path, added, deleted } of commit.files) {
      const name = packageOf(path);
      if (!name) continue;
      const total = totals.get(name) ?? totals.set(name, { commits: 0, lines: 0 }).get(name);
      total.lines += added + deleted;
      if (!touched.has(name)) total.commits += 1;
      touched.add(name);
    }
  }
  return totals;
}

function countBy(values) {
  const counts = new Map();
  for (const v of values) counts.set(v, (counts.get(v) ?? 0) + 1);
  return counts;
}

export function aggregate(issues, commits) {
  const rows = issues.map(describeIssue);
  const fixes = countBy(rows.flatMap((r) => r.packages));
  const churn = churnByPackage(commits);
  const packages = [...new Set([...fixes.keys(), ...churn.keys()])]
    .map((name) => ({ name, fixes: fixes.get(name) ?? 0, ...churn.get(name) }))
    .sort((a, b) => b.fixes - a.fixes || (b.lines ?? 0) - (a.lines ?? 0));
  return {
    rows,
    packages,
    months: [...countBy(rows.map((r) => r.month))].sort(([a], [b]) => a.localeCompare(b)),
    triggers: [...countBy(rows.map((r) => r.category))].sort(([, a], [, b]) => b - a),
  };
}

const table = (head, rows) =>
  [head, head.map(() => "---"), ...rows].map((r) => `| ${r.join(" | ")} |`).join("\n");

export function render(result, { fetched, total, since, from, list, missing, excluded = [] }) {
  const out = [`fix の Issue: 取得 ${fetched} 件 / 全 ${total} 件`];
  if (fetched < total) {
    out.push(`警告: ${total - fetched} 件を取れていない。下の件数はその分少ない。`);
  }
  for (const m of missing) out.push(`警告: ${m}`);
  if (excluded.length) {
    const numbers = excluded.map((n) => `#${n}`).join("・");
    out.push(`重複・対応しないで閉じた ${numbers} は数えない。`);
  }
  if (from) out.push(`コミット数と変更行数は ${from} 以降の origin/main。`);
  if (since) out.push(`${since} 以降に作った ${result.rows.length} 件を数える。`);

  out.push(
    "\n## 機能（パッケージ）別\n",
    "複数のパッケージを直した Issue は、それぞれに 1 件と数える（合計は Issue の数より多くなる）。\n",
    table(
      ["パッケージ", "fix の件数", "コミット数", "変更行数"],
      result.packages.map((p) => [p.name, p.fixes, p.commits ?? "-", p.lines ?? "-"]),
    ),
    "\n## 時期別（Issue を作った月）\n",
    table(["月", "fix の件数"], result.months),
    "\n## きっかけ別\n",
    table(["きっかけ", "fix の件数"], result.triggers),
  );

  const shared = result.rows.filter((r) => r.shared);
  if (shared.length) {
    out.push(
      `\n注: ${shared.map((r) => `#${r.number}`).join("・")} は、複数の Issue を閉じた PR のうち自分のコミットが分からず、PR の全部のファイルで数えた。`,
    );
  }
  if (list) {
    out.push("\n## Issue ごと\n");
    for (const r of result.rows) {
      out.push(
        `- #${r.number} ${r.title}`,
        `  - ${r.month}・${r.packages.join(", ")}`,
        `  - きっかけ: ${r.record.trigger ?? NO_RECORD}／入った時期: ${r.record.since ?? NO_RECORD}／漏れた理由: ${r.record.reason ?? NO_RECORD}`,
      );
    }
  }
  return out.join("\n");
}

const run = (command, args) =>
  execFileSync(command, args, { cwd: ROOT, encoding: "utf8", maxBuffer: 256 * 1024 * 1024 });
const git = (...args) => run("git", ["-c", "core.quotepath=false", ...args]);

const QUERY = `query($owner: String!, $name: String!, $endCursor: String) {
  repository(owner: $owner, name: $name) {
    issues(labels: ["fix"], first: 50, after: $endCursor, orderBy: {field: CREATED_AT, direction: ASC}) {
      totalCount
      pageInfo { hasNextPage endCursor }
      nodes {
        number title state stateReason createdAt body
        closedByPullRequestsReferences(first: 20, includeClosedPrs: true) {
          nodes { number merged mergeCommit { oid } closingIssuesReferences { totalCount } }
        }
        timelineItems(first: 100, itemTypes: [CROSS_REFERENCED_EVENT]) {
          nodes { ... on CrossReferencedEvent { source { ... on PullRequest {
            number title body merged mergeCommit { oid } closingIssuesReferences { totalCount }
          } } } }
        }
      }
    }
  }
}`;

function fetchIssues() {
  const pages = JSON.parse(
    run("gh", [
      "api",
      "graphql",
      "--paginate",
      "--slurp",
      "-F",
      `owner=${REPO.owner}`,
      "-F",
      `name=${REPO.name}`,
      "-f",
      `query=${QUERY}`,
    ]),
  ).map((page) => page.data.repository.issues);
  return { total: pages[0].totalCount, issues: pages.flatMap((p) => p.nodes) };
}

// マージコミットから、PR の差分とコミットを読む。
function readPr(pr) {
  const oid = pr.mergeCommit.oid;
  const names = (...args) =>
    git(...args)
      .split("\n")
      .filter(Boolean);
  const commits = names("log", "--no-merges", "--format=%H", `${oid}^1..${oid}`).map((hash) => ({
    message: git("show", "-s", "--format=%B", hash),
    files: names("show", "--format=", "--name-only", hash),
  }));
  return {
    closingCount: pr.closingIssuesReferences.totalCount,
    files: names("diff", "--name-only", `${oid}^1`, oid),
    commits,
  };
}

function readCommits(since) {
  const log = git(
    "log",
    "origin/main",
    "--no-merges",
    "--numstat",
    "-M",
    "--format=%x00",
    ...(since ? [`--since=${since}T00:00:00`] : []),
    "--",
    APP_DIR,
  );
  return log
    .split("\0")
    .slice(1)
    .map((chunk) => ({
      files: chunk
        .split("\n")
        .filter(Boolean)
        .map((line) => {
          const [added, deleted, path] = line.split("\t");
          // バイナリは "-"
          return { path: renamedPath(path), added: +added || 0, deleted: +deleted || 0 };
        }),
    }));
}

function main(args) {
  const options = parseArgs(args);
  if (!options) {
    console.error(USAGE);
    return 2;
  }
  const { since, list } = options;

  const { total, issues } = fetchIssues();
  const missing = [];
  const inPeriod = issues.filter((i) => !since || localDate(i.createdAt) >= since);
  const excluded = inPeriod.filter(isNotABug).map((i) => i.number);
  const wanted = inPeriod.filter((i) => !isNotABug(i));
  const prs = new Map();
  for (const issue of wanted) {
    issue.prs = [];
    for (const ref of fixingPrs(issue)) {
      if (!prs.has(ref.number)) {
        try {
          prs.set(ref.number, readPr(ref));
        } catch {
          prs.set(ref.number, null);
          missing.push(
            `PR #${ref.number} のコミットが手元に無い（git fetch origin してから回し直す）。`,
          );
        }
      }
      if (prs.get(ref.number)) issue.prs.push(prs.get(ref.number));
    }
  }

  // 期間を指定しなければ、最初の fix の Issue を作った日から数える。
  const from = since ?? (issues[0] && localDate(issues[0].createdAt));
  const result = aggregate(wanted, readCommits(from));
  console.log(
    render(result, { fetched: issues.length, total, since, from, list, missing, excluded }),
  );
  return issues.length < total || missing.length ? 1 : 0;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  process.exitCode = main(process.argv.slice(2));
}
