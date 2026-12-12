# Issue を並行して進める

複数の Issue を、Claude の別々のセッションに並行して実装してもらうときの決まり。
手順の正は [start-issue](../../.claude/skills/start-issue/SKILL.md)・[emulator-check](../../.claude/skills/emulator-check/SKILL.md)・
[phone-check](../../.claude/skills/phone-check/SKILL.md) のスキル。ここには「なぜそうするか」と並べ方の決まりを書く。

---

## 考え方: 実装は並行、確認は 1 つずつ

エミュレータは 1 台、スマホに入る開発版（`com.pathly.debug`）は 1 つ、確かめる人も 1 人。
台数を増やすより、**実装（コードの編集・コンパイル・ユニットテスト）だけを並行にし、確認は順番に回す**。

| 段                                                 | 並行にできるか | 仕組み                                                                       |
| -------------------------------------------------- | -------------- | ---------------------------------------------------------------------------- |
| 実装・コンパイル・ユニットテスト（1 パッケージ）   | できる         | セッションごとに **worktree**（別のフォルダ・別のブランチ）                  |
| push 前の確認（`run-build.sh`）・instrumented test | 1 つずつ       | `run-build.sh`・`run-instrumented.sh` が worktree をまたいで**順番待ち**する |
| エミュレータで画面を触る                           | 1 つずつ       | `hold-check-lock.sh` で同じ順番待ちに並ぶ                                    |
| スマホで確かめてもらう                             | 1 つずつ       | 確認待ちの列（ユーザーに 1 つずつ確かめてもらう）                            |
| コードの確認・push の承認                          | 1 つずつ       | ユーザー                                                                     |

順番待ちを入れたのは、エミュレータが 1 台しかないことに加えて、次のためでもある。

- instrumented test は開発版を入れ直し、終わると消す。別のセッションが画面を触っている最中に走ると、その画面が消える。
- ビルドが止まったときの後始末（`./gradlew --stop`）は、この PC の gradle のデーモンを**すべて**止める。
  重いビルドが並んでいると、関係ない方も落ちる。2 つ並べると PC も重くなる。
- エミュレータは PC の CPU を gradle と取り合う。ビルド中に画面を触ると起動が数倍遅くなり、「応答していません」が出る（#252）。
  順番待ちに並ぶのは `run-build.sh`・`run-instrumented.sh`・`hold-check-lock.sh` だけで、**素の `./gradlew`（コンパイル・
  ユニットテスト）や VS Code の同期は並ばない**。エミュレータで速さや ANR を見るときは、別の worktree の gradle が動いていないことも確かめる。
- **待ちが 15 分を超えたら、黙って待ち続けずにユーザーに聞く**（順番待ちのロックも、別の worktree の gradle が止むのを待つのも）。
  何を待っているか（どのブランチの何が・いつから）を伝え、待ち続ける・相手のセッションに区切りを頼む・速さは見ずに先へ進む、のどれにするかを決めてもらう。
  順番待ちのスクリプトは 15 分（`LOCK_WAIT_MIN`）で、待っているものを出して終わる（終了コード 123）。15 分で知らせだけ出して
  待ち続けないのは、Claude は裏で回したスクリプトの途中の出力を見ないため。
  別のセッションの gradle やロックを、ユーザーに聞かずに止めたり消したりしない（`./gradlew --stop`・java を止める・ロックを消す
  コマンドは、Claude Code のフック `.claude/hooks/guard-shared-processes.sh` が許可を聞く）。

## 並べ方の決まり

- **同時に進めるのは 2 本まで**から始める。確認（コード・スマホ）が溜まるので、増やすのは詰まり具合を見てから。
  引数なしの `run-build.sh` が始めに `parallel-check.sh` で、動いている worktree（`origin/main` より先のコミットか未コミットの変更がある。
  本体を除く）が 2 つを超えたら警告する（手つかずで残った worktree は数えない）。
- **DB のスキーマを変える Issue は同時に 1 つだけ**。端末の DB は入れ替えのたびにまっさらにする（下）ので困らないが、
  コードでは 2 つのブランチが同じ版の `MIGRATION_N_N+1` と `schemas/N+1.json` を作ってしまう。後からマージする方で版を
  付け直してマイグレーションと schema を作り直すことになり、「version を上げる前にコンパイルしない」の落とし穴もある。
  この worktree と別の worktree の両方が DB を変えている（`PathlyDatabase.VERSION` か `android/app/schemas/` が分かれ目から変わっている。
  未コミットも見る）と、`parallel-check.sh` が警告する。止めはしない（どちらを先にするかはユーザーと決める）。
- 並べる Issue は**触る画面・層が離れたもの**を選ぶ。`strings.xml`・ナビゲーション・`README.md` の機能一覧・docs は
  どの Issue でも触りがちで、衝突しやすい。
- **後からマージする側は、main を取り込み直してから**確かめる（build・スマホ）。instrumented test は全部を PR の CI が回すので、
  ローカルではやり直さない（[start-issue](../../.claude/skills/start-issue/SKILL.md) の 9）。
- Project の In Progress は複数になってよい。

## worktree

- Claude Desktop では、Issue を 2 つ以上頼まれたら、頼まれたセッション（親）が Issue ごとに**子のセッションを worktree 付きで立て**、
  子が作業する（[start-issue](../../.claude/skills/start-issue/SKILL.md) の 2）。子はまず仕様をユーザーと決め、触る画面・層・
  DB を変えるかを Issue のコメントに残して報告し、待つ。親はその報告から上の「並べ方の決まり」でどれを並べ・どの順にするかを
  計画してユーザーの OK を取り、子に「進めて」と送る。並べ方を子の報告の後に決めるのは、どこを触るかは仕様を決めて初めて
  はっきりするため。仕様の相談・作業・確認・承認は子のチャットで行い、親は並べ方だけを受け持つ。
  1 つだけなら子は立てず、頼まれたセッションが `EnterWorktree` で worktree を切って作業する。本体はいつも main のままにしておき、
  途中で別の Issue を頼まれたら、そちらを子のセッションに出す。
  worktree は `.claude/worktrees/` に作られる（`.git/info/exclude` で git の対象外）。
- git に入らない `android/local.properties`（Google Maps のキー）は、worktree を作ったときに git の **post-checkout**
  （`.githooks/`。`git worktree add` の直後だけ）が `setup-worktree.sh` で本体からコピーする。無いとビルドは通るが、開発版の地図が出ない。
  Desktop・`EnterWorktree`・手で作る、のどれでも効く。漏れたら `setup-worktree.sh` を打つ（`run-build.sh`・`run-instrumented.sh` も、無ければ呼ぶ）。
  没案: gradle の設定で本体を探す（ビルドの設定に git の探索が入り、暗黙の動きが増える）、Claude Code の SessionStart フック
  （途中の `EnterWorktree` に効かない）。
- main は本体で checkout されているので、worktree では `git checkout main` できない。ブランチは `origin/main` から切る
  （[start-issue](../../.claude/skills/start-issue/SKILL.md) の 5）。
- gradle のビルド結果（`android/build`・`android/app/build`）は worktree ごとに別。最初のビルドは時間がかかる。

## 開発版の入れ替え（スマホ・エミュレータ）

ブランチごとに DB の版や形が違う。別のブランチの開発版を上書きで入れると、DB の版を下げられずに落ちたり、
同じ版で形が違って落ちたりする。versionCode もコミット数なので、コミットの少ないブランチの開発版は上書きでは入らない。

- **入っている開発版のコミットが、今のブランチの祖先のときだけ上書きで入れる**（同じブランチの前のコミット、
  または分岐元の main）。DB の版は一本道で上がるだけなので、マイグレーションで移せる。
- **祖先でなくても、DB の版と形が同じなら上書きで入れる**（`android/app/schemas` に差が無いとき。取り消したコミット・DB を
  触らない別のブランチなど）。入っている DB をそのまま読めるので、データも残せる。versionCode が下がるときは
  `adb install -r -d`（版の巻き戻しを許す）で入れる（#254）。
- **それ以外（DB が違う・見分けられない）は、アンインストールしてまっさらな状態から入れる**。
  データは**リリース版から書き出したファイルを読み込んで**使う（古い版の書き出しは、読み込んだあとに今の形へ移し替えられる。
  [specs/backup.md](../specs/backup.md)）。読み込むたびに、リリース版の版からのマイグレーションを実データで確かめることにもなる。
- アンインストールで開発版のデータは消える。残したいものがあれば、先に開発版から書き出してもらう。
- 入っている開発版のコミットは、版名（`0.5.0+dev.3.abc1234` の `abc1234`）で分かる。どれに当たるかは
  `installed-dev.sh` が見分け、`install-dev.sh` がそれに従って入れる。スマホでアンインストールが要るときは止まり、
  ユーザーの OK を取ってから `--uninstall` で入れ直す（[phone-check](../../.claude/skills/phone-check/SKILL.md) の 2）。
- エミュレータのデータはテスト用なので、DB が同じでも祖先でなければアンインストールして入れる（分かれ道を増やさないため）。

## 採らなかった案（今は）

- **ブランチごとに `applicationIdSuffix` を変え、開発版を並べて入れる**: Google Maps の API キーをパッケージ名で
  制限していれば足す必要があり、データもアプリごとに別になって準備の手間が増える。確かめる人が 1 人なので、
  並べても確認は速くならない。
- **エミュレータを 2 台立てる**: メモリを食い、スクリプト（`emulator-5554` 決め打ち・固まったときに名前で止める）も
  作り直しが要る。ビルドと instrumented test を合わせても 1 周 7 分ほどで、順番待ちで足りる。
- **gradle の優先度を下げて（`org.gradle.priority=low`）エミュレータに CPU を譲る**: ビルド中の起動を交互に測っても差が出ず、
  VS Code が起こすデーモンには効かない（#252）。

順番待ちが辛くなったら、別の Issue で考え直す。
