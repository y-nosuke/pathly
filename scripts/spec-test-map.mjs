#!/usr/bin/env node
// 仕様（docs/specs）の節と、それを指すテストを突き合わせる。
//
// テストは先頭のコメントで仕様の節を指す（例: `→ docs/specs/plans.md の「計画の状態」「変更の履歴」`）。
// 指し先は見出し（末尾の（…）は省いてよい）か、仕様の中の太字の語（`**並べ替え**` など。その語がある節を指したことにする）。
// このスクリプトは、その指し先を仕様と照らして次を出す。
//
// - 指し先が仕様に無いテスト・アプリのコード（見出しを変えた・消したときに起きる。**これがあると終了コード 1**）
// - 仕様ごとの、テストが指している節の数（参考。テストの無い節があってもよい）
//
// 使い方（リポジトリの直下で。Node 18 以上、追加のパッケージは要らない）:
//   node scripts/spec-test-map.mjs                    # 指し先の切れと、仕様ごとの数
//   node scripts/spec-test-map.mjs --list             # 仕様の節ごとに、指しているテストも出す
//   node scripts/spec-test-map.mjs --untested plans   # plans.md でテストが指していない節

import { readFileSync, readdirSync } from "node:fs";
import { basename, dirname, join, relative } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const SPECS = join(ROOT, "docs", "specs");
const SRC = join(ROOT, "android", "app", "src");
const TEST_DIRS = [join(SRC, "test"), join(SRC, "androidTest")];
const MAIN_DIRS = [join(SRC, "main")];

// docs/specs/plans.md の「計画の状態」「変更の履歴」 / docs/specs/plans.md の「並べ替え」・#288
const CITE = /docs\/specs\/([\w-]+)\.md(?:\s*の\s*((?:「[^」\n]+」[・、]?)+))?/g;
const QUOTED = /「([^」\n]+)」/g;
const HEADING = /^#{2,6}\s+(.+?)\s*$/;
const BOLD = /\*\*([^*\n]+)\*\*/g;

// 見出しと指し先を比べられる形にする（強調・コードの記号と前後の空白を落とす）。
const normalize = (text) => text.replace(/[*`]/g, "").trim();

// 仕様ごとの見出しの並び（headings）と、別名 → その節の見出し（terms）。
// 別名は、太字の語と、末尾の（…）を省いた見出し（「地図の検索窓（記録画面）」→「地図の検索窓」）。
function readSpecs() {
  const headings = new Map();
  const terms = new Map();
  for (const file of readdirSync(SPECS)
    .filter((f) => f.endsWith(".md"))
    .sort()) {
    const found = [];
    const alias = new Map();
    let inCode = false;
    for (const line of readFileSync(join(SPECS, file), "utf8").split(/\r?\n/)) {
      if (line.startsWith("```")) {
        inCode = !inCode;
        continue;
      }
      if (inCode) continue;
      const m = line.match(HEADING);
      if (m) {
        const h = normalize(m[1]);
        found.push(h);
        const short = h.replace(/（[^）]*）$/, "");
        if (short !== h && !alias.has(short)) alias.set(short, h);
      } else if (found.length > 0) {
        for (const b of line.matchAll(BOLD)) {
          const term = normalize(b[1]);
          if (!alias.has(term)) alias.set(term, found.at(-1));
        }
      }
    }
    const name = basename(file, ".md");
    headings.set(name, found);
    terms.set(name, alias);
  }
  return { headings, terms };
}

function* kotlinFiles(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) yield* kotlinFiles(path);
    else if (entry.name.endsWith(".kt")) yield path;
  }
}

// { file, line, spec, section } の並び。見出しを書かずに仕様だけ指したものは section が null。
function readCitations(dirs) {
  const cites = [];
  for (const dir of dirs) {
    for (const path of kotlinFiles(dir)) {
      const file = relative(ROOT, path).replaceAll("\\", "/");
      readFileSync(path, "utf8")
        .split(/\r?\n/)
        .forEach((text, i) => {
          for (const m of text.matchAll(CITE)) {
            const quoted = [...(m[2] ?? "").matchAll(QUOTED)].map((q) => normalize(q[1]));
            if (quoted.length === 0) cites.push({ file, line: i + 1, spec: m[1], section: null });
            for (const section of quoted) cites.push({ file, line: i + 1, spec: m[1], section });
          }
        });
    }
  }
  return cites;
}

// 指し先の節の見出しを返す。仕様だけを指したものは ""、見つからなければ undefined。
function resolve({ spec, section }, headings, terms) {
  if (!headings.has(spec)) return undefined;
  if (section === null) return "";
  if (headings.get(spec).includes(section)) return section;
  return terms.get(spec).get(section);
}

function main(argv) {
  const list = argv.includes("--list");
  const untestedAt = argv.indexOf("--untested");
  const untested = untestedAt >= 0 ? argv[untestedAt + 1]?.replace(/\.md$/, "") : null;

  const { headings, terms } = readSpecs();
  const broken = [];
  const bySection = new Map(); // "spec\0見出し" → Set(テストのファイル)
  const wholeSpec = new Map(); // spec → Set(テストのファイル)

  const brokenMessage = (c) =>
    headings.has(c.spec)
      ? `${c.file}:${c.line}: docs/specs/${c.spec}.md に見出しも太字の語も「${c.section}」が無い`
      : `${c.file}:${c.line}: docs/specs/${c.spec}.md が無い`;

  for (const c of readCitations(TEST_DIRS)) {
    const section = resolve(c, headings, terms);
    if (section === undefined) broken.push(brokenMessage(c));
    else if (section === "")
      (wholeSpec.get(c.spec) ?? wholeSpec.set(c.spec, new Set()).get(c.spec)).add(c.file);
    else {
      const key = `${c.spec}\0${section}`;
      (bySection.get(key) ?? bySection.set(key, new Set()).get(key)).add(c.file);
    }
  }
  // アプリのコードのコメントも仕様を指す。対応の数には入れず、切れだけを見る。
  for (const c of readCitations(MAIN_DIRS)) {
    if (resolve(c, headings, terms) === undefined) broken.push(brokenMessage(c));
  }

  if (untestedAt >= 0) {
    if (!untested || !headings.has(untested)) {
      console.error(`docs/specs/${untested ?? "?"}.md が無い`);
      return 2;
    }
    for (const h of headings.get(untested)) if (!bySection.has(`${untested}\0${h}`)) console.log(h);
    return 0;
  }

  console.log("仕様の節とテストの対応（テストが指している節 / 節の数・仕様だけを指すテスト）");
  for (const [spec, hs] of headings) {
    const covered = hs.filter((h) => bySection.has(`${spec}\0${h}`)).length;
    const whole = wholeSpec.get(spec)?.size ?? 0;
    console.log(`  ${spec}.md: ${covered} / ${hs.length}` + (whole ? `・仕様だけ ${whole}` : ""));
    if (list) {
      for (const h of hs) {
        const tests = [...(bySection.get(`${spec}\0${h}`) ?? [])]
          .map((t) => basename(t, ".kt"))
          .sort();
        console.log(
          `    ${tests.length ? "  " : "－"} ${h}` +
            (tests.length ? `  ← ${tests.join(", ")}` : ""),
        );
      }
    }
  }

  if (broken.length > 0) {
    console.log("\n指し先が仕様に無いもの（仕様の見出し・語を変えたら、テストのコメントも直す）:");
    for (const b of broken) console.log(`  ${b}`);
    return 1;
  }
  return 0;
}

process.exitCode = main(process.argv.slice(2));
