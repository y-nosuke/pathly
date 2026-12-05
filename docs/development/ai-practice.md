# pathly での AI 駆動開発

pathly は開発のほとんどを Claude Code に任せている。ここには、AI 駆動開発の話題ごとに、**pathly での今の姿と、やってみて分かったこと**を書く。
話題の一覧と進め方は親 Issue #332、学習体系は ai-samples の `docs/ai-driven-development.md`。pathly に関係ない一般的な学びは ai-samples に書く。

---

## Context Engineering（#333）

Claude が判断するのに要る情報を、要るときに、要る分だけ渡すように設計すること。Claude は会話の外を知らず、毎ターン「目に入っているもの全部」を読み直して判断する。
解説は #333 のコメント（[1/2](https://github.com/y-nosuke/pathly/issues/333#issuecomment-7406002305)・[2/2](https://github.com/y-nosuke/pathly/issues/333#issuecomment-7410336198)）。

### 今の姿: 3 段の置き場所

| 段                             | 置くもの                                                 | pathly のファイル                                                      |
| ------------------------------ | -------------------------------------------------------- | ---------------------------------------------------------------------- |
| 常に入る（毎ターン払う）       | どの作業でも守らないと事故になり、自分では気づけないもの | `CLAUDE.md`・メモリの索引・スキルの 1 行説明（`description`）          |
| 要るときに読む（呼んだら払う） | 特定の作業でだけ要るもの                                 | スキルの本文、`docs/README.md`（索引）からたどる specs / designs / adr |
| 入れない（調べれば分かる）     | コード・履歴                                             | コード・git の履歴・Issue・PR（grep・`gh` で探す）                     |

- **たどれる ≠ 読まれる**: リンクを開くかは Claude の判断。開くべきときの合図を、その作業の瞬間に効く場所に書く。
  例: 用語集（[specs/glossary.md](../specs/glossary.md)）は索引からたどれたが、名前を付けるときに開く合図がどこにもなかった → `CLAUDE.md` の「守ること」に足した。
- **用語を揃える**: 用語集が日本語（会話）と英語（コード）を 1 対 1 にしているので、「立ち寄り」と言えば `Stop` を grep すれば当たる。
- **知識は見えて直せる場所に 1 つだけ**: 開発の知識は Claude のメモリに置かず、リポジトリ（`CLAUDE.md`・docs・スキル）と Issue に置く（#100）。メモリは Claude 自身への注意だけ。
- **会話を短く保つ**: Issue ごとにセッションと worktree を分ける（[parallel.md](parallel.md)）。決まったことは会話でなく Issue・docs に書き、圧縮で落ちても読み直せるようにする。
- **コードの地図**: [android/README.md](../../android/README.md) のパッケージの図と [designs/architecture.md](../designs/architecture.md)。手で直すので古くなる（#333 で `data/crash/` が抜けていたのを足した）。
- **意味の検索（RAG）は使わない**: Claude Code が grep・`gh` で自分で探す作りで、pathly の規模なら足りる。

### 測った値（基準値。#341 で比べる）

2026-12-05、Claude Desktop の #333 のセッションの途中で `/context` を打った値。モデルは claude-opus-5-5（枠 400k）。

| 区分                                 | トークン       | 中身                                                                                       |
| ------------------------------------ | -------------- | ------------------------------------------------------------------------------------------ |
| System prompt                        | 10.7k          | Claude Code・Desktop の指示                                                                |
| System tools                         | 18.6k          | Read・Bash などの組み込みのツールの定義                                                    |
| MCP tools                            | 21.4k          | 読み込み済みの MCP のツールの定義（Desktop のアプリ・ブラウザなど）                        |
| MCP server instructions              | 4.7k           | MCP サーバーの使い方の説明                                                                 |
| Memory files                         | 4.7k           | `CLAUDE.md`（直す前の 14,035 バイト）とメモリの索引                                        |
| Skills                               | 6.5k           | スキルの 1 行説明。pathly の 4 つで約 230、`anthropic-skills` で約 3.6k、組み込みで約 2.7k |
| Messages                             | 82.2k          | この会話                                                                                   |
| （合計）                             | 148.6k         | 37%                                                                                        |
| MCP tools / System tools（deferred） | 109.6k / 21.7k | **合計に入らない**。名前だけが入り、使うときに定義を読み込む                               |

- 会話の前から入っている分（固定費）は約 67k。そのうち `CLAUDE.md` とメモリは 4.7k（7%）で、**大きいのはツールの定義**（System tools と MCP tools で約 40k）。
  `CLAUDE.md` を削るより、どの MCP・コネクタを有効にするかのほうが効く（#342 Tool / MCP で扱う）。
- deferred は、ツールにかけた Progressive Disclosure。GitHub の MCP（約 18k 分の定義。pathly は `gh` を使う約束）も deferred なので、呼ばなければ枠を使わない。

### 使っている道具

- **`claude-md-management` の `claude-md-improver`**（公式・Anthropic。フックに頼らない）: `CLAUDE.md` の監査。今のコードと合っているか・リンク切れの点検に使う。
  #333 では 90/100。指摘の採り方と、`/revise-claude-md` を普段使わない理由は [ADR 0061](../adr/0061-claude-md-keeps-only-always-needed-rules.md)。
  Claude Desktop の設定から入れてある。次に使うのは `CLAUDE.md` を大きく変えたとき。
- `claude-code-setup`（公式）はまだ使っていない。提案はフック・MCP・サブエージェントで、Harness・Tool の話題なので #343 で走らせる。

### 学び

- **道具の採点より、プロジェクトの方針で選ぶ**。監査の道具は一般的な良い CLAUDE.md（足していく方向）を基準にする。pathly は「本体は最小、詳細はリンク先」なので、指摘ごとに置き場所を決め直した。
- **`CLAUDE.md` は固定費の一部でしかない**。測る前は `CLAUDE.md` を削ることばかり考えていたが、ツールの定義のほうが 8 倍ほど大きい。
- **Markdown の表は最長のマスに幅が揃う**。prettier が全行を同じ幅に揃えるため、1 マスが長いと全行に空白が入る。長い説明は表に入れずリンク先に逃がす。
- **Issue のコメントは、閉じたら読まれない**。人にも Claude にも、`CLAUDE.md` や索引からたどれないため。学ぶ途中のやり取りはコメントに、残す要点はこのファイルに書く。
- **プラグインの置き場所は入口ごとに別**。Desktop の設定から入れたものは `%APPDATA%\Claude` に、Windows の CLI は `~/.claude/plugins`、WSL の CLI は WSL の `~/.claude` に入る。セッションの途中で入れたものは、そのセッションのスキル一覧に出ず、開き直すと出た。
- **「公式のマーケットプレイス」でも作者は様々**。`claude-plugins-official` の 316 個のうち、作者が Anthropic なのは 41 個（2026-12-04）。公式かどうかはプラグインごとの作者で見る。

---

## Spec-Driven Development（#334）

実装の前に「何を作るか」を書いて合意し、出来たものをそれに照らして確かめる進め方。AI は曖昧な指示でも止まらず、空白を推測で埋めて最後まで作るので、確かめる前に決めるほど得になる。
解説は #334 のコメント（[1/2](https://github.com/y-nosuke/pathly/issues/334#issuecomment-7431431503)・[2/2](https://github.com/y-nosuke/pathly/issues/334#issuecomment-7432315271)・[質問への答え](https://github.com/y-nosuke/pathly/issues/334#issuecomment-7433037884)）。決めたことは [ADR 0062](../adr/0062-spec-scenarios-and-test-references.md)。

### 今の姿: 手作りの SDD

専用のツールは使わず、次の流れで回している。

| 段                   | 書くこと                           | pathly の置き場所                                            |
| -------------------- | ---------------------------------- | ------------------------------------------------------------ |
| 要件                 | なぜ・何をしたいか（実現方法なし） | [requirements.md](../requirements.md)                        |
| 仕様（What）         | 外から見える約束・決めた値         | [specs/](../specs/)                                          |
| 設計（How）          | コードから読めない意図             | [designs/](../designs/)                                      |
| 判断の理由           | なぜ・没案                         | [adr/](../adr/)                                              |
| 実装計画・タスク分解 | 順番と 1 つずつの作業              | [roadmap.md](../roadmap.md)・Project の並び順・Issue         |
| 受け入れ条件         | 終わりの判定と確かめ方             | Issue の「完了の条件」                                       |
| 実装・検証           | コード・テスト                     | PR・CI・スマホでの確認。完了の条件に照らしてチェックを付ける |

- **仕様を決める Issue と作る Issue を分ける**: 計画の機能は、#270（仕様を決めて実装の Issue に分ける）の PR #278 がドキュメントだけで、実装は #271 から。仕様だけの PR は、コードを読まずに文で OK を出せる関門になり、1 つの仕様を前提に実装を何本にも分けられる。
- **線引きの問い**: 「実装を全部書き直しても、この記述は残るか？」（[docs/README.md](../README.md)）。仕様にクラス名を書かないので、実装を変えても仕様は古くならず、変えてはいけない約束（「50m・3 分」）がはっきりする。
- **未定なら作らない**: `start-issue` の 3。画面は作る前に形を見せて決める（#203 の手戻りから）。作り方の分かれ道が大きいときは 2〜3 案を並べて選んでもらう（公式の `feature-dev` の設計の段から借りた）。
- **振る舞いは場面で書く**: 「〜のとき → 〜になる」（OpenSpec の Scenario の型だけを借りた）。仕様の新しく書く節・直す節と、Issue の完了の条件から使う。
- **テストは仕様の節を指す**: クラスの先頭のコメントで `→ docs/specs/plans.md の「計画の状態」`。`scripts/spec-test-map.mjs` が指し先の切れを CI の `build` と `run-build.sh` で見る（[designs/testing.md](../designs/testing.md) の「仕様とテストの対応」）。
- **Schema First は外との契約で使う**: DB（Room）は形を ADR で先に決め、機械の記録 `schemas/N.json` はコードの後に出る。作る側と使う側が同じアプリなのでこれで足りる。#207（AI に作らせた計画の読み込み）で、スキーマを先に `docs/specs/` に書き、AI への指示書と読み込みの検査に兼ねる。

### 測った値（基準値）

2026-12-05、`node scripts/spec-test-map.mjs` の結果。テストが指している節 / 節の数。

| 仕様         | 対応    |
| ------------ | ------- |
| plans.md     | 10 / 39 |
| places.md    | 2 / 18  |
| ほかの 10 本 | 0       |

- 指し先の切れは 3 つ見つかり、#334 で直した。どれもコードのコメントで、仕様の見出しを「重ねて見る」から「実際も見る」に変えた後に残っていた。

### 使っている道具・見送った道具

- **OpenSpec**（サードパーティ・有名）: ai-samples で試した（[ai-samples の openspec.md](https://github.com/y-nosuke/ai-samples/blob/main/docs/openspec.md)）。pathly には入れない。今の specs（12 本・約 36 万バイト）を要件と場面の塊に書き直すことになるわりに、機械が見るのは仕様の書式と名前の対応だけで、コードのずれは見ない。
- **Spec Kit**: 入れない。仕様が機能ごとに積み上がり、今の姿を 1 か所で読む pathly の specs と合わない。
- **`feature-dev`**（公式・Anthropic）: 入れない。`start-issue` と段が重なる。設計の案を並べて選ぶ段だけ借りた。

### 学び

- **SDD は AI と組むと効き目が大きい**。作るのは速くなったが、スマホで確かめる時間は変わらない。
- **機械が見るのは思ったより狭い**。OpenSpec の「機械で specs に入れる」は文の差し替えで、コードが仕様どおりかは見ない。名前から想像して期待しすぎない。
- **見出しは ID になる**。テストが仕様の見出しを指すと、見出しを変えたときに切れる。切れを機械で見るのは手軽で、作ってすぐ実際の切れが 3 つ見つかった。OpenSpec でも、要件・場面の名前を変えると archive が止まる。
- **約束を機械にするときは「全部」を狙わない**。「仕様が変わったら docs も直す」は、機械には振る舞いが変わったかが分からない。見られるもの（指し先の切れ）だけを機械にし、残りは場面の型・レビューで補う。
