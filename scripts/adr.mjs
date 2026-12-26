#!/usr/bin/env node
// ADR（docs/adr/）をタグで探す・Tags の行を検査する（#449）。
// タグの語彙は docs/adr/README.md の「タグ」の表が正で、ここには書かない。
//
// 使い方（Node 18 以上、追加のパッケージは要らない）:
//   node scripts/adr.mjs                # 全部の番号・題名・Status・タグ
//   node scripts/adr.mjs 計画           # 「計画」の付いたもの
//   node scripts/adr.mjs 計画 地図      # 両方が付いたもの
//   node scripts/adr.mjs --check        # Tags の行の検査（合わなければ直し方を出して終了コード 1。CI の conventions で見る）

import { readFileSync, readdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ADR_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "docs", "adr");
const MAX_TAGS = 3;

/** README の「## タグ」の表の 1 列目（`場所` など）を語彙として読む。 */
export function parseVocabulary(readme) {
  const section = readme.split(/^## タグ\s*$/m)[1]?.split(/^## /m)[0] ?? "";
  return [...section.matchAll(/^\| `([^`]+)`/gm)].map((m) => m[1]);
}

/** ADR の題名と、最初の見出し（##）より前にある Status・Tags を読む。Tags の行が無ければ tags は null。 */
export function parseAdr(file, text) {
  const head = text.split(/^## /m)[0];
  const field = (name) => head.match(new RegExp(`^- ${name}:[ \\t]*(.*?)\\s*$`, "m"))?.[1];
  const tags = field("Tags");
  return {
    file,
    title: head.match(/^# (.+?)\s*$/m)?.[1] ?? file,
    // 置き換えた先は番号だけ見えればよいので、リンクは文字にする
    status: (field("Status") ?? "?").replace(/\[([^\]]+)\]\([^)]*\)/g, "$1"),
    tags:
      tags === undefined
        ? null
        : tags
            .split(",")
            .map((t) => t.trim())
            .filter(Boolean),
  };
}

/** Tags が決まりに合えば []、合わなければ直し方の行を返す。 */
export function checkAdr({ file, tags }, vocabulary) {
  const at = `docs/adr/${file}`;
  const known = `語彙: ${vocabulary.join("・")}`;
  if (!tags?.length)
    return [
      `${at}: タグが無い。Date の下に「- Tags: 計画, 地図」の形で 1〜${MAX_TAGS} 個書く（${known}）`,
    ];
  const errors = [];
  const unknown = tags.filter((t) => !vocabulary.includes(t));
  if (unknown.length)
    errors.push(
      `${at}: 語彙に無いタグ「${unknown.join("」「")}」。語彙から選ぶ（${known}。区切りは半角のカンマ）。` +
        "要るなら docs/adr/README.md の「タグ」の表に足す",
    );
  if (new Set(tags).size < tags.length) errors.push(`${at}: 同じタグが 2 つある。1 つにする`);
  if (tags.length > MAX_TAGS)
    errors.push(
      `${at}: タグが ${tags.length} 個ある。主に決めていることに絞って ${MAX_TAGS} 個までにする`,
    );
  return errors;
}

/** 指定したタグが全部付いた ADR。タグを指定しなければ全部。 */
export const filterByTags = (adrs, wanted) =>
  adrs.filter((a) => wanted.every((t) => a.tags?.includes(t)));

function main(args) {
  const vocabulary = parseVocabulary(readFileSync(join(ADR_DIR, "README.md"), "utf8"));
  if (vocabulary.length === 0) {
    console.error("docs/adr/README.md の「## タグ」の表から語彙を読めない");
    return 2;
  }
  const adrs = readdirSync(ADR_DIR)
    .filter((f) => /^\d{4}-.+\.md$/.test(f))
    .sort()
    .map((f) => parseAdr(f, readFileSync(join(ADR_DIR, f), "utf8")));

  if (args[0] === "--check") {
    const errors = adrs.flatMap((a) => checkAdr(a, vocabulary));
    for (const e of errors) console.error(e);
    if (errors.length === 0) console.log(`ADR ${adrs.length} 枚のタグは決まりどおり`);
    return errors.length ? 1 : 0;
  }

  const unknown = args.filter((t) => !vocabulary.includes(t));
  if (unknown.length) {
    console.error(`語彙に無いタグ「${unknown.join("」「")}」。語彙: ${vocabulary.join("・")}`);
    return 2;
  }
  for (const a of filterByTags(adrs, args)) {
    console.log(
      `${a.title}\n      ${a.status} ［${(a.tags ?? []).join("・")}］ docs/adr/${a.file}`,
    );
  }
  return 0;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  process.exitCode = main(process.argv.slice(2));
}
