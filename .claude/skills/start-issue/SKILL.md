---
name: start-issue
description: GitHub Issue を読んで着手し、実装・コード確認・コミット・スマホでの動作確認を経て PR で閉じるまでの手順。Claude Desktop では、1 つならそのセッションで worktree を切って進め、2 つ以上なら親が順番を計画して図で見せ、順番が来た Issue から子のセッションを立てる。「#12 をやって」「Issue 12 に着手」「Project の次をやって」「着手できるもののいちばん上をやって」と頼まれたときに使う。
---

# Issue に着手して PR で閉じる

運用ルールの正は `docs/development/issues-and-adr.md` と `docs/development/branch-and-pr.md`。ここはその手順書。
ほかの Issue と並行して（worktree で）進めるときの決まりは `docs/development/parallel.md`。手順の違いは各段に「並行のとき」と書く。
ユーザーへの返答は日本語。**commit・push・マージ・タグ・GitHub の設定変更は、ユーザーの確認を取ってから**
（自動マージとマージ後のアーカイブは 9 の push の確認で一緒に取る）。

Claude Desktop では、**頼まれた Issue が 1 つならそのセッションで worktree を切って進める。2 つ以上なら、頼まれたセッション（親）が
順番を計画して図で見せ、順番が来た Issue から子のセッションを立て、子が PR まで進める**（2）。

## 1. どの Issue をやるか決める

番号を言われたらそれ。「次をやって」なら Project の「着手できるもの」ビューの先頭（＝Status が Todo のものの並び順の先頭。`idea` は Status が Idea なので入らない）:

```bash
gh project item-list 3 --owner y-nosuke --format json --limit 100 --query 'status:Todo' \
  --jq 'if .totalCount > (.items|length) then "※ \(.totalCount) 件中 \(.items|length) 件しか取れていない。--limit を上げて引き直す" else empty end,
        (.items[] | "\(.content.number) \(.labels // [] | join(",")) \(.title)")'
```

並び順は API の返す順（絞り込んでも Project の並び順のまま）で、先頭がいちばん上。念のため `idea` ラベルのものが混じっていたら飛ばす。

- **Project の項目を全部引いてから手元で絞らない**。`--limit` を超えた分が黙って落ちる（Project が 148 件になり、`--limit 100` で
  #336 が見つからなかった。2026-12-08）。絞り込みは `--query` で GitHub 側にさせ、`totalCount` と取れた件数を比べて取りこぼしを知らせる。

**並行のとき**: In Progress の Issue（`--query 'status:"In Progress"'`）と見比べ、次のものは飛ばしてユーザーに伝える
（`docs/development/parallel.md` の「並べ方の決まり」）。

- In Progress がもう 2 本ある。
- In Progress の Issue と同じ画面・層を触りそう。
- DB のスキーマを変えそうで、In Progress にも DB を変えるものがある。

## 2. どこで進めるか決める（Claude Desktop）

**頼まれた Issue が 1 つなら、子のセッションを立てずにそのセッションで進める**。分けても往復が増えるだけなので。

- ただし本体では作業しない。`EnterWorktree` で worktree を切り、**すぐに 4 で Project を In Progress に移して**から 3 に進む
  （5 は「worktree の中」の手順）。
  本体はいつも main のままにしておき、途中で別の Issue を頼まれても、そちらだけ子のセッションに出せるようにするため。
- 作業の途中で別の Issue を頼まれたら、急ぐかを聞き、急ぐなら 1 の「並行のとき」を見てから、急がないなら今の PR を出してから、下のとおり子のセッションを立てる。

**2 つ以上を頼まれたら、親が Issue を全部読んで順番の計画を図で見せ、OK をもらったら、順番が来た Issue だけ子のセッションを立てる**。
ふだんは 1 件ずつ、ユーザーが急ぐと言ったときだけ 2 件まで並べる。親は「どの順に進め、どれを並べるか」だけを受け持ち、
Issue ごとの仕様決め・作業・確認・承認は子のチャットで行う。子を先に全部立てないのは、待つだけの子も読み込みで使用量を使い、
待つ間に進んだ main とも食い違うため（`docs/development/parallel.md` の「採らなかった案」）。

1. **順番を計画する（親）**: 頼まれた Issue を `gh issue view <番号> --comments` で読み、触りそうな画面・層、DB のスキーマを
   変えそうか、Issue どうしの依存（先に無いと作れないもの）、未定の仕様があるかを見積もる。コードは深く読まない（子が読む）。
   **順番を図で見せ**（Issue の番号と要約・進める順・並べる組・依存）、順番の理由と、次の子を立てる時（下の 4）を添えて
   ユーザーの OK をもらう。仕様を決める前の見積もりなので、後で順番が変わりうることも伝える。
2. **順番が来た子を立てる（親）**: `start_session` で `initiation: "user_asked"`・`use_worktree: true`・`context: "fresh"`。
   タイトルは `#<番号> <Issue の要約>`。まだ順番の来ていない Issue の子は立てない。
   依頼文（子は親の会話を読めないので、これだけで動けるように書く）:

   > #<番号> をやって。あなたは作業をする子のセッションなので、子のセッションは立てない。`start-issue` スキルの 4 で
   > In Progress に移してから 3 をして、決めたことを Issue に「着手時の計画」のコメントで残し、そのまま 5 から進める。
   > 親の見積もり: 触る画面・層は <…>、DB のスキーマは <変えない / 変える>。並んで進んでいる Issue は <無し / #番号 と触るところ>。
   > 並んでいる Issue があり、決めた内容がこの見積もりから外れたら、5 に進まず、何が外れたかを報告して待つ。

   親でユーザーと決めた前提（やらないことなど）があれば、それも書く。立てたら、子へのリンクを伝える。

3. **読んで決め、進める（子）**: 3 のとおり、未定の仕様・画面の形・作り方の分かれ道を**子のチャットでユーザーと**決める。
   決まったら Issue に「着手時の計画」をコメントで残す（`gh issue comment <番号> --body-file ...`）。中身は、決めたこと・
   **触る画面・層・ファイル**・**DB のスキーマを変えるか**。アーカイブした後も残り、親もここを読む。
   残したら、親を待たずに 5 から進める。依頼文の見積もりから外れて待つときは、親がユーザーと並べ方を決め直し、`SendMessage` で
   「進めて」か「待って」を送る。親から届くのはこの合図だけにし、仕様の変更などはユーザーが子のチャットで直接伝える。
4. **次の子を立てる（親）**: 前の子が **PR を出した**知らせが来たら、次の Issue の子を立てる。ただし、次の Issue が前の Issue の
   変更を要る・同じところを触る・どちらも DB を変えるなら、**マージされてから**立てる（`gh pr view <番号> --json state` で確かめる。
   マージの知らせは親に来ないので、マージされたら声をかけてもらうよう、ユーザーに伝えておく）。
   - 立てる前に、前の子の「着手時の計画」を読み、残りの順番を見直す。順番が変わるときだけ、図を直してユーザーの OK をもらう。
   - 子の知らせで起きた番では、アプリが `start_session` を断ることがある。そのときは同じ依頼文を `initiation: "own_initiative"` で
     カードにし、「押すと次が始まる」と伝える。

- **コードの確認・コミット・push の OK は、ユーザーが子のチャットで直接出す**（親が取り次ぐと、ユーザーの言葉かどうかが子に分からない）。
- 子が止まった（確認待ちなど）・終わった知らせが来たら、親は一言で伝える。親が子の作業を引き取らない。
- **子のセッションでは 2 を飛ばす**（依頼文に「子のセッション」とある）。孫は立てない。
- ユーザーが「ここでやって」と言ったときは、子を立てずにそのセッションで、4 で In Progress に移してから 3 から進める。Claude Desktop 以外（ターミナルの `claude` など）でも、
  子は立てずにそのセッションで進める。

## 3. 読む

```bash
gh issue view <番号> --repo y-nosuke/pathly --comments
```

- 背景・やること・完了の条件・関連（仕様・設計・ADR）を読み、関連の文書も開く。
- `idea` ラベル、または「やること」に**未定**がある → いきなり実装しない。仕様の案を出してユーザーと決め、
  docs/specs（必要なら ADR）に落としてから実装する。決まったら `idea` ラベルを外す（`gh issue edit <番号> --remove-label idea`）。
  - 振る舞いは「〜のとき → 〜になる」の場面で書く（[docs/README.md](../../../docs/README.md) の「書くときの原則」）。場面がテストになる。
  - **作り方の分かれ道が大きいとき**（データの形・画面の型・どの層に置くか）は、案を 1 つに絞らず **2〜3 案**（小さく作る・
    きれいに作る・その間 など）を並べ、それぞれの得失と推す案を添えて選んでもらう。1 案だけだと、ほかの道を考えたかが見えない。
    分かれ道が小さければ 1 案でよい。
- 完了の条件に**実機でしか確かめられないもの**があれば、ユーザーに頼む前提で進める。
- **画面が変わるなら、作る前に画面の形を見せて決める。** スマホで見てから並べ方を変えると、実装・build・テスト・
  スマホでの確認を丸ごとやり直すことになる（#203 では 2 回やり直した）。案と一緒に、`docs/specs/screens.md` と同じ
  文字の図（必要ならエミュレータの今の画面のスクリーンショット）で次を見せ、ユーザーと決めてから実装する。
  - どこに置くか（画面の型の区画 → [designs/ui-direction.md](../../../docs/designs/ui-direction.md)）・縦か横か
  - **あふれたとき**（数が多い・名前が長い・記録中のピルや案内の帯と並んだとき）にどうなるか。上限で止めるか、まとめるか、送るか
  - いつ出るか・いつ消えるか、まとめて操作するもの（すべて外す・すべて見る など）が要るか
- **PR を何本かに分ける**と決めたら（仕様決め → 実装、DB → 画面 など）、その時点で Issue の完了の条件を PR ごとの項目に分けて
  書き直す（見出しか項目の頭に、どの PR が受け持つかを添える）。9 の自動マージは「その PR が受け持つ項目」で決めるため。
  並行に進めたい・間に別の作業を挟みうる・Project で別に順番を付けたいものは、PR に分けずに別の Issue に切り出す
  （[issues-and-adr.md](../../../docs/development/issues-and-adr.md) の「Issue の書き方」）。
- **子のセッションなら**、決め終えたら 2 の「読んで決め、進める（子）」のとおり計画をコメントに残し、5 に進む
  （並んでいる Issue があり、親の見積もりから外れたときだけ、報告して待つ）。

## 4. Project で In Progress に移す

```bash
N=<番号>
ID=$(gh api graphql -F n=$N -f query='query($n:Int!){repository(owner:"y-nosuke",name:"pathly"){issue(number:$n){projectItems(first:10){nodes{id project{number}}}}}}' \
  --jq '.data.repository.issue.projectItems.nodes[] | select(.project.number==3) | .id')
gh project item-edit --project-id PVT_kwHOAqZ51M4BAMaO --id "$ID" \
  --field-id PVTSSF_lAHOAqZ51M4BAMaOzgzEies --single-select-option-id 47fc9ee4   # In Progress
```

- **いつ移すか**: 1 つをそのセッションで進めるときは、2 で worktree を切った直後（3 の前）。解説や仕様決めから始まる Issue も、
  着手した時点で In Progress にする。子のセッションも、順番が来てから立つので、始めにすぐ移す（3 の前）。
- Issue から、それが載っている Project の項目の id を読む（何も書き換えない）。Project の項目を一覧で引いて探すと、
  `--limit` を超えた分が黙って落ちる（1 の注意）。`gh project item-add` でも id は返るが、名前が「足す」で、載っていない
  Issue を黙って足してしまうので使わない。`gh issue view --json projectItems` は Status だけで id を返さない。
- `ID` が空なら、その Issue は Project に載っていない。ユーザーに伝える。

Status の選択肢 id: Idea `533a6515` / Todo `f75ad846` / In Progress `47fc9ee4` / Done `98236657`（Issue を閉じれば自動で Done になる）。

## 5. ブランチを切る

種類は Issue のラベル（`feat` / `fix` / `test` / `docs` / `build` / `ci` / `chore` …）に合わせる。日付・番号は入れない。

**worktree の中（子のセッション・`EnterWorktree` で切ったとき）**: main は本体で checkout されているので `git checkout main` できない。

```bash
.claude/skills/start-issue/setup-worktree.sh   # android/local.properties（Maps のキー）。作ったときに post-checkout がコピー済みなら何もしない
git fetch origin
git switch -c <種類>/<英語のケバブケース> origin/main   # worktree を作ったときのブランチ（claude/… など）にいるなら、
                                                     # 代わりに git branch -m <種類>/<英語のケバブケース>（origin/main から作られていれば）
```

worktree でないとき（Claude Desktop 以外で、本体で進めるとき）:

```bash
git checkout main && git pull --ff-only
git checkout -b <種類>/<英語のケバブケース>
```

## 6. 作る・確かめる

- CLAUDE.md の「守ること」に従う。DB を変えるなら version を上げてからコンパイル（schemas の上書きの罠）。
- 確かめ方は CLAUDE.md の「確かめ方」の表。**ローカルで回すのは変えたところだけ**にする（直すたびに全部回すと積み上がる）。
  - 直している途中: `./gradlew compileDebugKotlin compileDebugAndroidTestKotlin` と、変えたパッケージのユニットテスト
    （`testDebugUnitTest --tests "com.pathly.xxx.*"`）、変えた画面の instrumented test を 1 クラスだけ
    （`run-instrumented.sh -Pandroid.testInstrumentationRunnerArguments.class=...`）。
  - DB を変えたとき: instrumented test はデータ層をまとめて回す
    （`run-instrumented.sh -Pandroid.testInstrumentationRunnerArguments.package=com.pathly.data`。マイグレーション・DAO・
    書き出し・リポジトリのテストが入る。マイグレーションのテストは変えたクラスとは別にあるため）。
  - 8 のコード確認の前: `run-build.sh`（整形・全部のユニットテスト・androidTest のコンパイル。コミットに崩れを入れないため）。
    lint・release 版は PR の CI（必須チェック `build`）に任せる。CI の lint で落ちたら、直して push し直す。
  - **全部の instrumented test はローカルでは回さない**。PR の CI（必須チェック `instrumented-test`）が全部回す。
    ローカルで落ちることはほとんどなく、変えたところは上で回しているため。CI で落ちたら、落ちたクラスをローカルで回して直す。
- UI を変えたら、スマホに入れる前に**エミュレータで自分で画面を触って見る**（`emulator-check` の「APK を入れて触る」）。
  あふれたとき（数を多く・名前を長く）・記録中・シートを畳んだときなど、3 で決めた形どおりかをスクリーンショットで確かめる。
  押せない・はみ出すといった見た目の問題は、ユーザーの確認の前に見つける。
- **不具合を見つけたら**、[branch-and-pr.md](../../../docs/development/branch-and-pr.md) の「作業中に不具合を見つけたとき」の表で、
  その場で直す・Issue を立てて同じブランチで直す・Issue だけ立てる、のどれかに決めて進める（1 件ごとには聞かない）。
  前からあったものは必ず Issue を立て、`## 不具合の記録` の 3 行（きっかけ・入った時期・漏れた理由）を書く。頼まれた `fix` の Issue にも、
  無ければ足し、「不明」の行は直して分かったことに書き直す
  （[issues-and-adr.md](../../../docs/development/issues-and-adr.md) の「不具合の Issue に足すこと」）。
  一緒に直すなら、できるだけ再発を止めるテストも足し、4 のとおりその Issue も In Progress に移す。
- 仕様・設計が変わったら docs も同じ PR で直す。判断の理由が要るなら ADR を書く。
  - テストを足したら、クラスの先頭のコメントで確かめている仕様の節を指す（`→ docs/specs/plans.md の「計画の状態」`）。
  - 仕様の節を直したら `node scripts/spec-test-map.mjs --untested <名前>` で、その節を指すテストがあるかを見る。
    見出しを変えたら、指しているコメントも直す（`run-build.sh` と CI が切れを見つける。[designs/testing.md](../../../docs/designs/testing.md) の「仕様とテストの対応」）。
- `feat` の Issue で、もとの要望が `docs/requirements.md` に無ければ、同じ PR で該当セクションの末尾に足す
  （`（YYYY-MM-DD 追加・#Issue番号）`。日付は Issue を作った日）。既にある行と同じ要望ならその行に番号を添える。
  要望ではない（画面の作り・実現方法・制約）なら `no-requirement` ラベルを付ける（[issues-and-adr.md](../../../docs/development/issues-and-adr.md) の「要望書との突き合わせ」）。
  この PR で要望が叶ったら、その行を `- [x]` にする。一部だけなら `- [ ]` のまま `（〜はまだ）` を添える（同じ節の「叶ったかのチェック」）。
- スキルの `description` を変えたら、`evals/trigger.json` のあるスキルは `scripts/skill-trigger-eval.sh` で起動を測り、
  前の値より下がっていないかを見る（WSL で回す。使い方はスクリプトの先頭、値は [ai-practice.md](../../../docs/development/ai-practice.md) の「Skill（#335）」）。

**並行のとき**:

- `run-build.sh`・`run-instrumented.sh` は、別の worktree で走っていれば終わるまで待つ（「順番待ち: …」と出る）。
  待っている間に止めない。15 分で順番が来なければ、何を待っているかを出して終わる（終了コード 123）。その内容をユーザーに伝え、
  待ち続ける（`LOCK_WAIT_MIN=<分>` を付けて再実行）・相手に区切りを頼む・先へ進む、のどれにするかを決めてもらう。
  引数なしの `run-build.sh` は始めに、別の worktree も DB を変えている・動いている worktree が 2 つを超える、を警告する。push 前の確認は順番待ちのスクリプトで回す（素の `./gradlew build` は CI に任せ、`deny` で拒まれる）。
- エミュレータで画面を触る間は `hold-check-lock.sh` でロックを持つ（`emulator-check` の「APK を入れて触る」）。
- エミュレータに別のブランチの開発版が入っていたら、アンインストールしてから入れる（`emulator-check` の「APK を入れて触る」）。

## 7. 自分の変更をレビューする

コードを変えたら、PR を出す前に組み込みの `code-review` スキル（`/code-review`）を変更にかける。
書いた本人とは別の目で、不具合・取りこぼし・無駄を探すため。

- 指摘は、直すもの・直さないもの（理由つき）に分けてユーザーに見せる。直したら `run-build.sh` をやり直す。
- ドキュメントだけの変更なら省いてよい。
- レビューで見つからないもの（実機の挙動・見た目）は、確かめ方の表のとおり別に確かめる。

## 8. コードを確認してもらい、コミットしてスマホで確かめてもらう

PR を出す前に、ユーザーにコードと実機の動きを見てもらう。PR を出してから直すと、CI とレビューをやり直すことになるため。

1. **変更の要点を示す**: 何を変えたか（画面・データ・仕様）、確かめたこと（build・テスト・エミュレータ・レビューの指摘と直したもの）、
   直さなかったこと（理由つき）。ユーザーはここでコードを見る（差分ペインなど）。
   作業中に不具合を見つけていれば、**一緒に直したもの**と **Issue だけにしたもの**（外れた条件を添える）を分けて並べる。
2. **OK が出たらコミット**: `<種類>(<範囲>): <日本語の要約>`。本文に「なぜ」と `Closes #<番号>`。末尾に `Co-Authored-By:` の行。
   直しが要ると言われたら直して 1 に戻る。一緒に直した不具合は別のコミットにし、`Closes` はその不具合の番号にする。
3. **スマホに開発版を入れて、動作確認の手順を示す**: `phone-check` スキル。ユーザーが確かめる。
   - アプリの動きが変わらない変更（ドキュメント・ビルド・CI・スキルだけ）は 3 を省く。
   - **気づいたこと（不具合も、足したい・変えたいことも）は、手順を最後まで試してからまとめて送ってもらう**よう頼む。
     1 つずつ直して入れ直すと、確認の往復が増える。
   - 問題があれば直してコミットし、3 をやり直す。直しが仕様の変更なら、作る前に 3（読む）と同じく形を見せて決める。
   - **並行のとき**: スマホには 1 つずつ入れる。別のブランチの開発版が入っていれば、DB が同じなら上書きで、違えばアンインストールして
     リリース版の書き出しを読み込んでもらう（`phone-check` の 2）。別のセッションの確認がまだ終わっていなければ、終わるまで待つ。

## 9. push して PR・完了の条件のチェック・自動マージ（ユーザーの確認を取ってから）

確認は「push して PR を出し、受け持つ完了の条件が全部満たせていれば自動マージにし、Issue が閉じるならマージ後にこのセッションを
アーカイブしてよいか」を 1 回で聞く。この確認の OK が、自動マージとアーカイブの OK を兼ねる（マージの後に改めて聞かない）。

**PR が受け持つ項目**: Issue を 1 本の PR で閉じるなら、完了の条件の全部。何本かに分けたなら（3 で PR ごとに分けて書いたもの）、
その PR に添えた項目。最後の `Closes` の PR は、残りの全部。ただし **`（マージ後）` を添えた項目**（マージした後でないと
確かめられないもの）は除く。手でマージしても、マージ前に確かめられることが無いため。Issue に `（マージ後）` が無くても、
マージ後でないと確かめられない項目があれば、PR を出すときに添える。

**`（マージ後）` の項目が残るなら、PR は `Refs #<番号>` にして Issue を開けておく**。未チェックのまま Issue を閉じると、
「閉じた Issue は全部確かめて終えた」が崩れるため。わざわざ確かめる用の Issue は立てず、**次に別の Issue に着手するとき、
ユーザーが「#<番号> も一緒に確かめて」と頼む**。頼まれたセッションは、その Issue を進める中で `（マージ後）` の項目を確かめ、
チェックを付けて、全部付いたら Issue を閉じる（`gh issue close <番号> --comment "..."`。確かめた Issue・PR を添える）。
自分からは閉じに行かない。

- PR: タイトルはコミットと同じ形（**リリースノートの 1 行になる**）。本文は `.github/pull_request_template.md` に沿って、
  概要・`Closes #<番号>`（Issue の一部だけなら `Refs #<番号>`。一緒に直した不具合があれば `Closes #12, closes #13` と並べ、
  その Issue の完了の条件も受け持つ項目に数える）・変更内容・検証。確かめていないことは「未確認」と書く。スマホで確かめたなら「スマホ（開発版）で確かめた（ユーザー）」。
- **並行のとき（main が進んでいたら）**: push の前に `git fetch origin && git merge origin/main` で取り込み、
  `run-build.sh` をやり直す（instrumented test は PR の CI に任せる。取り込んだ変更でアプリの動きが変わるなら、スマホの確認もやり直す）。
  DB の版がぶつかったら、こちらの版を付け直してマイグレーションと schema を作り直す（`docs/development/parallel.md`）。
- `git push -u origin <ブランチ>` → `gh pr create --base main --head <ブランチ> --title ... --body-file ...`
- Claude Desktop では、出したら Auto-fix を有効にする（CI を自分でポーリングしない。CLAUDE.md の「確かめ方」）。
  Auto-fix で直したときの push は聞かずに出る（作業ブランチへの push は `ask` で止めない）。自動マージの PR なら、CI が通ればその直しも入る。
- **PR を出したら、Issue の完了の条件にチェックを付ける**（GitHub は自動では付けない）。確かめられた項目だけ `- [x]` にし、
  満たせなかった項目・`（マージ後）` の項目は `- [ ]` のまま、理由と次の手（`（マージ後）` なら「次の Issue に着手するときに一緒に確かめる」）をコメントに書く。

  ```bash
  gh issue view <番号> --json body --jq .body > <scratchpad>/body.md   # 確かめた項目を - [x] に書き換える
  gh issue edit <番号> --body-file <scratchpad>/body.md
  ```

- **PR が受け持つ項目にチェックが全部付いたら、自動マージ（マージコミット）を有効にする**。`Refs` の PR でも同じ。
  必須チェック（`build` と `instrumented-test`）が通ると GitHub がマージする。Claude Desktop では `ccd_pr` の
  `set_auto_merge`（`merge_method: "merge"`）、それ以外では `gh pr merge <PR> --auto --merge`。
  - `set_auto_merge` は `.claude/settings.json` では `allow` だが、**Claude Desktop のアプリが自分で確認のダイアログを出す**
    （設定では消せない。auto モードではアプリが会話から判断して出さないこともある）。`gh pr merge` は `ask` なので、
    Desktop 以外ではもう一度許可を聞かれる。どちらも許可待ちで止まってもよいよう、push・PR・Auto-fix・
    完了の条件のチェックを先に済ませ、自動マージと下のアーカイブの設定を最後にする。許可を断られたら自動マージにせず、10 の手でのマージに回す。
  - **受け持つ項目に 1 つでも `- [ ]` が残るなら自動マージにしない**。残った項目と理由をユーザーに伝え、10 の手でのマージに回す。
    マージ前に確かめられるのに確かめていない項目（スマホでの確認など）は `（マージ後）` にしない。
- **自動マージにした `Closes` の PR は、マージされたらセッションをアーカイブする設定にする**（Claude Desktop）。
  `ccd_pr` の `set_monitor` で `auto_archive_on_close: true`。PR がマージされると、アプリがこのセッションをアーカイブし、
  worktree も片付ける。マージに気づく・後片付けを頼まれるのを待つ必要がなくなる。
  - **`Refs` の PR（Issue が閉じない）ではオンにしない**。残りの作業がこのセッションに続くため。
  - 自動マージにしなかった PR でもオンにしない（10 で手でマージしてからアーカイブする）。
  - マージせずに PR を閉じたときもアーカイブされる。アーカイブは Archived の一覧から開き直せる。
  - CI がもう通っていてマージできる状態（clean）だと、GitHub は自動マージを受け付けない。そのときはユーザーに確かめてから
    `gh pr merge <PR> --merge` でマージする。
  - CI が落ちて直す push をしても、自動マージの予約は残る。
  - **並行のとき**: main の ruleset の必須チェックは「最新の main と合わせてから」を求めていない（strict でない）。PR の CI が通った後に
    別の PR がマージされると、合わせた姿は CI を通らないままマージされる。自動マージを有効にする前・手でマージする前に、
    PR の CI の後に main が進んでいないか見る（`gh pr view <PR> --json mergeStateStatus` が `BEHIND`、または
    `git fetch && git log HEAD..origin/main`）。進んでいれば `gh pr update-branch <PR>` で main を取り込み、CI を回し直す。

## 10. マージの後（自動マージにしなかったときは、マージもユーザーの確認を取ってから）

- **自動マージにした `Closes` の PR**: 9 の設定で、マージされるとアプリがセッションをアーカイブする。Claude がすることはない
  （Issue は閉じて Project で Done になり、GitHub のブランチは自動で消え、worktree はアーカイブが片付ける。本体の main は、
  次に本体で作業するときに `git pull --ff-only` すればよい。ブランチはいつも `origin/main` から切るため）。
- 自動マージにしなかった PR: 必須チェック（`build` と `instrumented-test`）が通り、残った項目の扱いをユーザーと決めてから
  `gh pr merge <PR> --merge`（マージコミットのみ）。マージの後、
  `Closes` の PR で Issue が閉じたら、そのまま自分をアーカイブする（Claude Desktop では `archive_session` の `session_id: "self"`。
  OK は 9 とマージの確認で取ってある）。
- **`Refs` の PR**: Issue は閉じないのでアーカイブしない。`git fetch --prune` をして、Issue の残りの作業に戻るかをユーザーに伝える。
  続けるなら、次の PR のブランチは 5 のとおり `origin/main` から切り直す。残りが `（マージ後）` の項目だけなら、
  「次の Issue に着手するとき、#<番号> も一緒に確かめるよう頼んでほしい」と伝える。
- Claude Desktop 以外・worktree でないとき: `git checkout main && git pull --ff-only && git branch -d <ブランチ> && git fetch --prune`。
