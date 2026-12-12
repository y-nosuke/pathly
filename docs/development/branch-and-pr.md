# ブランチ・コミット・PR の運用

main から切ったブランチで作業し、PR を経て main にマージする。種類の語彙は
[Conventional Commits](https://www.conventionalcommits.org/ja/) に揃え、**ブランチ名・コミット・PR タイトルで同じ語を使う**。

```
main から切る → コミット → 手元の確認（run-build.sh）→ push → PR → CI → マージ（マージコミット）→ ブランチは自動で消える
```

形式（ブランチ名・コミットメッセージ・PR のタイトルと本文・Issue の本文）は機械が見る（下の「形式の検査」）。
ここには規則と、機械では決められない選び方を書く。

---

## 種類（type）

| 種類       | 使うとき                                                            |
| ---------- | ------------------------------------------------------------------- |
| `feat`     | 機能の追加・変更（ユーザーから見える）                              |
| `fix`      | バグ修正                                                            |
| `perf`     | 性能の改善（見える挙動は変えない）                                  |
| `refactor` | 挙動を変えない作り替え                                              |
| `test`     | テストだけの追加・修正                                              |
| `docs`     | ドキュメントだけ（`docs/`・README・CLAUDE.md）                      |
| `build`    | ビルドの仕組み・**依存ライブラリの更新**（`build(deps)`）・署名・版 |
| `ci`       | GitHub Actions のワークフロー                                       |
| `chore`    | 上のどれにも当たらない雑務（IDE 設定・`.gitignore` など）           |

**ひとつの PR が複数にまたがるときは、主な目的で 1 つ選ぶ。** 迷ったら、ユーザーに見える変更を優先する
（`feat` > `fix` > `perf` > `refactor` > その他）。目的が 2 つあるなら PR を分ける。
PR の中のコミットは、それぞれの中身に合った種類で分けてよい（例: `feat` の PR に `docs` のコミット）。

---

## ブランチ名

`<種類>/<英語のケバブケース>`。何をするブランチか一目で分かる短い名前にする。

- 例: `feat/manual-add-stop`・`fix/stop-merge-crash`・`build/update-deps`・`docs/branch-and-pr-rules`
- `feature/`・日付・連番・PR 番号は付けない。Claude Desktop が自動で付ける `claude/…` の名前は、push の前に付け直す（`git branch -m`）。
- **小さな修正のたびにブランチを切らない。** 同じ種類の小さな変更（開発環境・Claude の設定やスキル・ドキュメントの手直しなど）は、
  開いている同じ種類のブランチ・PR にまとめる（PR のタイトルは中身に合わせて直す）。機能や修正とは混ぜない。
- **例外: 作業中に気づいた開発の決まりの書き足しは、その PR に入れてよい。** 対象は CLAUDE.md・スキル（`.claude/skills/`）・
  Claude の設定（`.claude/settings.json`・`.claude/hooks/`）・`docs/development/` だけ。
  `docs(claude): …` などの**別のコミット**にし、PR 本文の変更内容に一言書く。コード・仕様（`docs/specs/`）・設計（`docs/designs/`）の
  関係ない直しは混ぜない（その Issue の範囲の外なら、別の Issue にする）。気づくたびに Issue・PR を分けると手間で、書き忘れるため。
  - **Claude は、これに当たるものを別の Issue・別の PR にするかをユーザーに聞かない**（その PR に入れると決めて進め、コミットの確認で一緒に見せる）。
  - 開発の決まりだけの PR に、関係のない Issue の `Refs` を付けて分けない（受け持つ完了の条件が無く、Issue の中身もぼやける）。
    今の PR のマージを待たずに main に入れたいときは、その決まりの Issue を立てて別の PR にする（下の「PR は必ず Issue に結ぶ」）。
  - マージされるまでの間、決まりを Claude のメモリに置いてつながない（置き場が 2 つになり、消し忘れる。設定はメモリでは効かない）。
    書いた作業場所ではすぐ効く。並行している別のセッションにも効かせたいときは、そのセッションに伝える。
  - リリースノート（PR のタイトル）に載らなくてよい。アプリの変更ではないため。

---

## コミットメッセージ

```
<種類>(<範囲>): <日本語の要約>

<本文: なぜ変えたか・何を変えたか（箇条書き可）>
```

- **要約は日本語で、何が変わるかを書く**（「〜する」「〜にする」）。末尾に句点は付けない。
- 範囲（scope）は小文字の英数とハイフンで、省略してよい。よく使うもの:

  | 範囲                    | 対象                              |
  | ----------------------- | --------------------------------- |
  | `tracking`              | 記録画面・記録サービス            |
  | `history`               | 履歴・経路詳細                    |
  | `stops`                 | 立ち寄り                          |
  | `places`                | 場所・行きたい・Places 連携       |
  | `map`                   | 地図の描画・タップ                |
  | `settings`              | 設定                              |
  | `db`                    | Room のスキーマ・マイグレーション |
  | `deps`                  | 依存ライブラリ（`build(deps)`）   |
  | `lint` / `test` / `log` | 静的解析・テスト基盤・ログ        |

- 本文には**コードを読んでも分からない「なぜ」**を書く。
- Claude と作ったコミットは末尾に `Co-Authored-By:` を付ける。

---

## PR

- **タイトルはコミットと同じ形**（`<種類>(<範囲>): <日本語の要約>`）。
  **PR タイトルはそのままリリースノートの 1 行になる**（[release.md](../designs/release.md)）ので、
  後から読んで何が変わったか分かる書き方にする。
- 本文は [PR テンプレート](../../.github/pull_request_template.md) に沿って、概要・変更内容・検証を書く。
  **PR は必ず Issue に結ぶ**（`Closes #番号`。一部だけなら `Refs #番号` → [issues-and-adr.md](issues-and-adr.md)）。何の作業の PR かを Issue から辿れるようにするため。
  小さな直しでも、Issue の無い PR は出さない（先に Issue を立てる）。Dependabot の PR だけは例外。
- **push 前に手元の確認（`run-build.sh`。整形・ユニットテスト・androidTest のコンパイル）を通す**。通さずに push すると pre-push が止める。lint・release 版は CI の `build` に任せる（[testing.md](../designs/testing.md#ci-と-push-前のゲート)）。
- 1 つの PR は 1 つの目的に絞る（作業中に気づいた開発の決まりの書き足しは例外。→ 上の「ブランチ名」）。

---

## 形式の検査

規則は `scripts/check-conventions.mjs` の 1 か所にあり、次の 4 つから呼ぶ。どれも、合わなければ直し方を出して止める。
種類の語彙は上の表と同じで、食い違うとスクリプトのテストが落ちる。

| どこで                                                               | いつ                                                     | 見るもの                                                                                                                                                           |
| -------------------------------------------------------------------- | -------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| git の `commit-msg`（`.githooks/`）                                  | コミットするとき                                         | 1 行目の形式・要約に日本語・末尾に句点なし。マージ・リバート・`fixup!` は通す                                                                                      |
| git の `pre-push`（`.githooks/`）                                    | push するとき                                            | ブランチ名（`dependabot/` は通す）。`run-build.sh` を通した中身か（下）。タグ・main への push は見ない                                                             |
| Claude Code の PreToolUse（`.claude/hooks/check-gh-conventions.sh`） | `gh pr create`・`gh pr edit`・`gh issue create` を打つ前 | PR のタイトルと本文の `Closes`/`Refs`、Issue の見出し（背景・やること・完了の条件）と種類のラベル 1 つ。本文は `--body-file` で渡す（`--body`・`--fill` は止める） |
| CI の `conventions`（`.github/workflows/pr-conventions.yml`）        | PR を出した・直した（Web で直したときも）                | PR のタイトルと本文の `Closes`/`Refs`。Dependabot の PR は飛ばす。main の必須チェック                                                                              |

- **git のフックはクローンごとに 1 回有効にする**: 本体で `git config core.hooksPath "$PWD\.githooks"`（PowerShell。絶対パス）。worktree も
  本体の `.githooks` を使う（git が worktree の設定に写す）ので、**フックは本体の main の版で動く**。古いブランチの worktree でも
  同じ規則で見られる代わりに、フックを直したら本体を `git pull` するまで効かない。フックが呼ぶスクリプトも、フックと同じ本体のもの。
  node が見つからないとき（GUI のコミットなど）は飛ばす。
- **prettier もクローンごとに 1 回入れる**: 本体の直下で `npm ci`（版は `package.json` で固定。#394）。Markdown の整形（pre-commit・
  Claude Code の PostToolUse）は、作業中の checkout の `node_modules`、無ければ本体の `node_modules` の prettier を使うので、
  worktree ごとには要らない。`package.json` の版と入っている版が違えば（`git pull` の後の `npm ci` 忘れ）、pre-commit はコミットを止め、
  Claude Code のフックは整形せずに知らせる（どちらも `npm ci` を打つよう出す）。版は範囲でなく固定で書く（`.npmrc` の `save-exact`）。
  CI の `markdown-format`（`pr-conventions.yml`）が、PR の Markdown がその版で整形されているかを見る（Dependabot の PR も）。
- **`run-build.sh` を通した印**: 引数なしの `run-build.sh` が通ると、始めたときの作業ツリーの中身（未コミットも）を、worktree ごとの
  git ディレクトリ（`pathly-run-build-ok`）に残す。pre-push は、push するコミットと印を `run-build.sh` が読むパス（`android/`・
  `docs/specs/`・`scripts/`）だけで比べる。未コミットのまま回してからコミットしても通り、その後にドキュメント・スキル・設定だけを
  直したときも回し直さなくてよい（`run-build.sh` などの確認のスクリプトそのもの（`.claude/`）を直したときも見ないので、そのときは自分で回し直す）。main からそのパスを変えていない push（ドキュメントだけの PR など）は印が無くても通る。
- Claude の PreToolUse は早く気づくため、CI は人や Web の編集も拾う最後の関門。Issue の本文は CI では見ない
  （Web で立てるときはテンプレートの必須項目が効く）。

---

## マージ

- **マージコミットでマージする。squash / rebase マージはリポジトリの設定で無効にしている。**
  versionCode は main のコミット数から決まるため、squash するとブランチ上でビルドした版より
  マージ後の main の版が小さくなりうる（[release.md](../designs/release.md)）。
- **PR が受け持つ完了の条件が全部満たせたら、出したときに自動マージ（マージコミット）にする**。必須チェック（`build` と
  `instrumented-test`）が通ると GitHub がマージする。受け持つ項目は、Issue を 1 本で閉じる PR なら完了の条件の全部、
  何本かの PR に分けたなら、その PR に割り当てた項目（`Refs` の PR でも、割り当てた項目が全部満たせれば自動マージにする）。
  マージした後でないと確かめられない `（マージ後）` の項目は、受け持つ項目に数えない。その項目が残るなら PR は `Refs` にし、
  Issue は次に別の Issue に着手するときに一緒に確かめて閉じる（[issues-and-adr.md](issues-and-adr.md)）。
  1 つでも満たせない項目が残る PR は自動マージにせず、扱いを決めてから手でマージする（[issues-and-adr.md](issues-and-adr.md)）。
  Dependabot の PR は自動マージにしない（下の節）。
- Claude Desktop では、自動マージにした `Closes` の PR は、マージされたらセッションをアーカイブする設定（`auto_archive_on_close`）にする。
  マージに気づいて後片付けを頼む手間をなくすため。`Refs` の PR は Issue の作業が続くのでアーカイブしない
  （[start-issue](../../.claude/skills/start-issue/SKILL.md) の 9・10）。
- マージしたブランチは GitHub 上で自動で消える。手元は `git branch -d <ブランチ>` と `git fetch --prune` で消す。

### main の守り

main は **ruleset `main`** 1 つで守る（古い Branch protection rule は使わない。2 か所に分かれると全体が見えにくいため）。

| ルール           | 中身                                                                                                              |
| ---------------- | ----------------------------------------------------------------------------------------------------------------- |
| 必須チェック     | `build`・`instrumented-test`・`conventions`。最新の main に合わせてからでなくてよい（[parallel.md](parallel.md)） |
| 消すことの禁止   | main を消せない                                                                                                   |
| 強制 push の禁止 | main に強制 push できない                                                                                         |

- 飛ばしてよい人（bypass）は置かない。急ぎでどうしても要るときは、ruleset を一時的に無効にする。
- **リポジトリは公開のままにする。** 無料プランでは、非公開のリポジトリに ruleset（とブランチ保護）が効かない。
  非公開にすると必須チェックが効かず、自動マージが CI の終わりを待たずにマージする（#242 で起きた）。
  GitHub Actions も、公開なら分数の上限が無い。

---

## 依存の更新（Dependabot）

`.github/dependabot.yml` により、**月に 1 回**、新しい版が出た依存の更新 PR が自動で作られる。

| 対象                                          | PR タイトル   | まとめ方             |
| --------------------------------------------- | ------------- | -------------------- |
| Android の依存（`android/`）                  | `build(deps)` | 1 回につき 1 つの PR |
| GitHub Actions のアクション                   | `ci(deps)`    | 1 回につき 1 つの PR |
| 開発の道具（直下の `package.json`。prettier） | `build(deps)` | 1 回につき 1 つの PR |

- ブランチ名は Dependabot が決める（`dependabot/…`）。ブランチ名の規則の例外として扱う。
- **自動マージはしない。** CI が通っても、中身を見てからマージする。とくに次は連動して確かめる:
  - Kotlin（`kotlin`）を上げる → KSP・Hilt が追随しているか、その PR の CI（`build`・`instrumented-test`）で確かめる
  - `compileSdk` / `targetSdk` が上がる更新 → behavior changes を読み、実機で記録を確かめる
- **CI（GitHub Actions）が落ちたら、その Dependabot のブランチに直しをコミットする。** 直しのためだけの
  PR を別に作らない（更新とそれに要る直しを 1 つの PR に収める）。コミットのタイトルは `<種類>(<範囲>): <日本語の要約>` の規則に従う。
  - Dependabot は、人のコミットが乗ったブランチを自動では rebase しない。main が進んで衝突したら、
    手で main を取り込んで直す。
- **prettier の更新で `markdown-format` が落ちたら**（整形の仕方が変わった）、そのブランチで `npm ci` のあと
  `git ls-files -z '*.md' '*.mdx' | xargs -0 npx --no-install prettier --write` を打ち、整形し直した分をコミットする。
- 見送る更新は、PR に理由を書いて閉じる（Dependabot はその版をもう提案しない）。
