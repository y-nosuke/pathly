// scripts/adr.mjs のテスト（node --test scripts/adr.test.mjs）。→ docs/adr/README.md の「タグ」

import assert from "node:assert/strict";
import { test } from "node:test";
import { checkAdr, filterByTags, parseAdr, parseVocabulary } from "./adr.mjs";

const VOCABULARY = ["場所", "計画", "地図", "画面"];
const adr = (tagsLine, status = "Accepted") =>
  parseAdr(
    "0001-x.md",
    `# 0001. 題名\n\n- Status: ${status}\n- Date: 2026-12-26\n${tagsLine}\n\n## Context（背景）\n\n- Tags: 本文の例\n`,
  );
const check = (tagsLine) => checkAdr(adr(tagsLine), VOCABULARY);

test("語彙は README の「タグ」の表だけから読む", () => {
  const readme =
    "## 使い方\n\n| `違う` | x |\n\n## タグ\n\n| タグ | 意味 |\n| --- | --- |\n| `場所` | a |\n| `計画` | `b` |\n\n## 次\n\n| `これも違う` | x |\n";
  assert.deepEqual(parseVocabulary(readme), ["場所", "計画"]);
});

test("題名・Status・Tags を読み、Status のリンクは番号にする", () => {
  const a = adr("- Tags: 計画, 地図", "Superseded by [0075](0075-y.md)");
  assert.equal(a.title, "0001. 題名");
  assert.equal(a.status, "Superseded by 0075");
  assert.deepEqual(a.tags, ["計画", "地図"]);
});

test("CRLF のファイルも読める", () => {
  const a = parseAdr("0001-x.md", "# 0001. 題名\r\n\r\n- Status: Accepted\r\n- Tags: 計画\r\n");
  assert.deepEqual([a.title, a.status, a.tags], ["0001. 題名", "Accepted", ["計画"]]);
});

test("語彙にあるタグが 1〜3 個なら通す", () => {
  assert.deepEqual(check("- Tags: 計画"), []);
  assert.deepEqual(check("- Tags: 計画, 地図, 画面"), []);
});

test("タグが無い・語彙に無い・多い・重なると、ファイルと直し方を出す", () => {
  for (const [line, pattern] of [
    ["", /0001-x\.md: タグが無い.*Tags:/],
    ["- Tags:", /タグが無い/],
    ["- Tags: 旅程", /0001-x\.md: 語彙に無いタグ「旅程」.*場所・計画・地図・画面/],
    ["- Tags: 計画、地図", /語彙に無いタグ「計画、地図」.*半角のカンマ/],
    ["- Tags: 場所, 計画, 地図, 画面", /0001-x\.md: タグが 4 個ある.*3 個まで/],
    ["- Tags: 計画, 計画", /同じタグ/],
  ]) {
    const errors = check(line);
    assert.equal(errors.length, 1, line);
    assert.match(errors[0], pattern);
  }
});

test("タグを複数指定すると、全部付いたものだけ残る", () => {
  const both = adr("- Tags: 計画, 地図");
  const one = adr("- Tags: 計画");
  assert.deepEqual(filterByTags([both, one], ["計画"]), [both, one]);
  assert.deepEqual(filterByTags([both, one], ["計画", "地図"]), [both]);
  assert.deepEqual(filterByTags([both, one], []), [both, one]);
});
