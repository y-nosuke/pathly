// scripts/bug-trend.mjs のテスト（node --test scripts/bug-trend.test.mjs）。
// → docs/development/issues-and-adr.md の「不具合の Issue に足すこと」

import assert from "node:assert/strict";
import { test } from "node:test";
import {
  NO_PR,
  NO_RECORD,
  NOT_APP,
  OPEN,
  aggregate,
  classifyTrigger,
  closes,
  fixingPrs,
  isNotABug,
  localDate,
  parseArgs,
  packageOf,
  parseRecord,
  render,
  renamedPath,
} from "./bug-trend.mjs";

const app = (path) => `android/app/src/main/java/com/pathly/${path}`;
const BODY = [
  "## 背景",
  "",
  "## 不具合の記録",
  "",
  "- きっかけ: #380 のエミュレータでの確認中",
  "- 入った時期: PR #352",
  "- 漏れた理由: テストが無かった",
  "",
  "## 関連",
  "- きっかけ: これは読まない",
].join("\r\n");

const issue = (number, over = {}) => ({
  number,
  title: `t${number}`,
  state: "CLOSED",
  createdAt: "2026-11-01T00:00:00Z",
  body: "",
  prs: [],
  ...over,
});
const pr = (files, over = {}) => ({ closingCount: 1, files, commits: [], ...over });

test("不具合の記録の 3 行を、その節からだけ読む", () => {
  assert.deepEqual(parseRecord(BODY), {
    trigger: "#380 のエミュレータでの確認中",
    since: "PR #352",
    reason: "テストが無かった",
  });
  assert.deepEqual(parseRecord("## 背景\n- きっかけ: x"), {
    trigger: null,
    since: null,
    reason: null,
  });
  assert.equal(parseRecord("## 不具合の記録\n- きっかけ:\n- 入った時期: 不明").trigger, null);
});

test("きっかけを分類する", () => {
  for (const [text, category] of [
    [null, NO_RECORD],
    ["不明", "不明"],
    ["#1 のエミュレータでのテスト中", "エミュレータ"],
    ["ふだん使っていて", "スマホ・ふだん使い"],
    ["#1 のスマホでの確認中", "スマホ・ふだん使い"],
    ["#1 でコードを読んで", "コードを読んで・レビュー"],
    ["#1 のテストを足していて", "テスト・CI"],
    ["#1 の仕様を決めていて", "その他"],
  ]) {
    assert.equal(classifyTrigger(text), category, String(text));
  }
});

test("パッケージはアプリ本体の 2 段目まで", () => {
  assert.equal(packageOf(app("presentation/plans/A.kt")), "presentation/plans");
  assert.equal(packageOf(app("data/local/dao/A.kt")), "data/local");
  assert.equal(packageOf(app("MainActivity.kt")), "（直下）");
  assert.equal(packageOf("android/app/src/test/java/com/pathly/domain/A.kt"), null);
  assert.equal(packageOf("docs/specs/plans.md"), null);
});

test("名前の変更は移った先にする", () => {
  assert.equal(renamedPath("a/{x => y}/f.kt"), "a/y/f.kt");
  assert.equal(renamedPath("a/{ => y}/f.kt"), "a/y/f.kt");
  assert.equal(renamedPath("a/{x => }/f.kt"), "a/f.kt");
  assert.equal(renamedPath("a/f.kt => b/g.kt"), "b/g.kt");
});

test("Closes の番号は、前方が同じ別の番号と取り違えない", () => {
  assert.ok(closes("fix: x\n\nCloses #43", 43));
  assert.ok(closes("Closes #1, closes #43", 43));
  assert.ok(!closes("Closes #437", 43));
  assert.ok(!closes("#43 の続き", 43));
});

test("記録が無い・PR が無い・未修正の Issue も落とさず数える", () => {
  const result = aggregate(
    [
      issue(1, { body: BODY, prs: [pr([app("domain/plan/A.kt"), "docs/x.md"])] }),
      issue(2, { prs: [pr(["scripts/x.mjs"])], createdAt: "2026-12-01T00:00:00Z" }),
      issue(3),
      issue(4, { state: "OPEN" }),
    ],
    [],
  );
  assert.deepEqual(
    result.rows.map((r) => r.packages),
    [["domain/plan"], [NOT_APP], [NO_PR], [OPEN]],
  );
  assert.deepEqual(result.months, [
    ["2026-11", 3],
    ["2026-12", 1],
  ]);
  assert.deepEqual(result.triggers, [
    [NO_RECORD, 3],
    ["エミュレータ", 1],
  ]);
});

test("複数の Issue を閉じた PR は、自分のコミットのファイルで分ける", () => {
  const shared = pr([app("domain/plan/A.kt"), app("domain/place/B.kt")], {
    closingCount: 2,
    commits: [
      { message: "Closes #1", files: [app("domain/plan/A.kt")] },
      { message: "直し", files: [app("domain/place/B.kt")] },
    ],
  });
  const [one, two] = aggregate([issue(1, { prs: [shared] }), issue(2, { prs: [shared] })], []).rows;
  assert.deepEqual([one.packages, one.shared], [["domain/plan"], false]);
  assert.deepEqual([two.packages, two.shared], [["domain/place", "domain/plan"], true]);
});

test("件数の横に、コミット数と変更行数を並べる。fix の無いパッケージも出す", () => {
  const file = (path, added, deleted) => ({ path: app(path), added, deleted });
  const result = aggregate(
    [issue(1, { prs: [pr([app("domain/plan/A.kt")])] })],
    [
      { files: [file("domain/plan/A.kt", 3, 1), file("domain/plan/B.kt", 2, 0)] },
      { files: [file("domain/plan/A.kt", 1, 1), file("ui/theme/C.kt", 5, 0)] },
    ],
  );
  assert.deepEqual(result.packages, [
    { name: "domain/plan", fixes: 1, commits: 2, lines: 8 },
    { name: "ui/theme", fixes: 0, commits: 1, lines: 5 },
  ]);
});

test("取れた件数が全体より少ないと知らせる", () => {
  const result = aggregate([issue(1)], []);
  const text = (fetched, total) => render(result, { fetched, total, missing: [] });
  assert.match(text(1, 3), /警告: 2 件を取れていない/);
  assert.doesNotMatch(text(1, 1), /警告/);
});

test("打ち間違えた引数は受け付けない", () => {
  assert.deepEqual(parseArgs(["--list", "--since", "2026-12-01"]), {
    since: "2026-12-01",
    list: true,
  });
  for (const args of [["--since=2026-12-01"], ["--lsit"], ["--help"], ["--since"], ["x"]]) {
    assert.equal(parseArgs(args), null, args.join(" "));
  }
});

test("Refs の fix の PR も、直した PR に数える", () => {
  const source = (number, title, body, merged = true) => ({
    source: { number, title, body, merged },
  });
  const found = fixingPrs({
    number: 28,
    closedByPullRequestsReferences: { nodes: [{ number: 1, merged: true }] },
    timelineItems: {
      nodes: [
        source(2, "fix(plans): x", "Refs #28"),
        source(3, "docs: x", "Refs #28"),
        source(4, "fix: x", "Refs #288"),
        source(5, "fix: x", "Refs #28", false),
        source(1, "fix: x", "Refs #28"),
        { source: {} },
      ],
    },
  });
  assert.deepEqual(
    found.map((p) => p.number),
    [1, 2],
  );
});

test("重複・対応しないで閉じたものは数えない", () => {
  assert.ok(isNotABug({ stateReason: "NOT_PLANNED" }));
  assert.ok(isNotABug({ stateReason: "DUPLICATE" }));
  assert.ok(!isNotABug({ stateReason: "COMPLETED" }));
  assert.ok(!isNotABug({ stateReason: null }));
});

test("日付は UTC ではなく、この PC の日付にする", () => {
  const local = new Date(2026, 11, 1, 0, 30);
  assert.equal(localDate(local.toISOString()), "2026-12-01");
});
