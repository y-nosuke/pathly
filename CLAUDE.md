# CLAUDE.md

Claude Code がこのリポジトリで作業するときの前提と約束。**詳細はリンク先が正**で、ここには守ること・落とし穴・確かめ方だけを書く。

## プロジェクト

**Pathly** — お出掛けの記録・振り返り・計画をする Android アプリ。一人開発で、Claude Code に開発を進めてもらっている。

- 何をしたいか: [docs/requirements.md](docs/requirements.md)（要望）
- どの順でやるか: [docs/roadmap.md](docs/roadmap.md) と [Project](https://github.com/users/y-nosuke/projects/3)（やる順番）・[Issues](https://github.com/y-nosuke/pathly/issues)（個々の作業）
- 何が起きるか・どう作るか: [docs/README.md](docs/README.md) の索引（specs / designs / adr / development）
- 実装済みの機能の一覧: [README.md](README.md)

## いまの構成（実在するもの）

- **Android アプリだけ**（`android/`）。Kotlin・Jetpack Compose・MVVM + Clean Architecture・Hilt・Room・Coroutines + StateFlow・Navigation-Compose・WorkManager・Google Maps / Places。
- **データは端末の中だけ**（Room の SQLite。暗号化なし）。設定は SharedPreferences。持ち出しはアプリの書き出し・読み込み（[specs/backup.md](docs/specs/backup.md)）。
- **まだ無いもの**: クラウド（Supabase）・認証・同期・Web（Next.js）・iPhone 版。Phase 3 の構想で、[roadmap](docs/roadmap.md) の「温めている案」にある。**あるものとして扱わない**。

## コードの構成

パッケージ構成の図は [android/README.md](android/README.md)、レイヤーと「なぜこの構成か」は [designs/architecture.md](docs/designs/architecture.md)。ここには図から読めない約束だけを書く。

- 依存の向き: Screen ← StateFlow ← ViewModel → Repository interface（重複する手順は UseCase）→ 実装 → Room。詳細は [designs/architecture.md](docs/designs/architecture.md)。
- 端末の状態（権限・位置情報 ON/OFF）と記録サービスの起動・バインドは `data/tracking/TrackingController` を通す（テストが見るのは Service の import だけ）。

## 守ること

### コード

- 機械が止める約束（LiveData・`android.util.Log`・Material Icons を使わない、層の向き、`@HiltViewModel`、マイグレーションのつながり、`schemas/N.json` の上書き、`PREFS_NAMES`）は、`run-build.sh` と CI が落ちて直し方を出す。その文に従う（[ADR-0071](docs/adr/0071-architecture-tests-with-konsist.md)）。
- 非同期は Coroutines。テーマは `PathlyAndroidTheme`。
- **座標・住所・施設名はログに出さない**（リリース版でも `i`/`w`/`e` は残る。[designs/logging.md](docs/designs/logging.md)）。
- クラス・変数・テーブルの名前は [specs/glossary.md](docs/specs/glossary.md)（用語集）に合わせる。新しい用語は用語集に足す。
- **DB のスキーマを変えるときは、`PathlyDatabase.VERSION` を上げてからコンパイルする**（先にコンパイルすると今の版の `schemas/N.json` が上書きされ、検査で落ちて戻すことになる）。変更の経緯は各 ADR と `schemas/*.json`。
- WorkManager は Hilt でワーカーを組み立てるため自動初期化を止めてあり、`PathlyApplication`（`Configuration.Provider`）が担う。

### ビルド・依存

- AGP・Gradle・Kotlin（AGP 内蔵）・KSP。版は `android/gradle/libs.versions.toml` と `gradle-wrapper.properties` が正。
- Kotlin の版は `libs.versions.toml` の `kotlin`（`kotlin.plugin.compose` が引く KGP）で決まる。上げるときは KSP・Hilt の追随を PR の CI（`build`・`instrumented-test`）で確かめる。
- minSdk 34 / compileSdk 37.1 / targetSdk 37。ビルド用の JDK は 25（`gradle-daemon-jvm.properties`）、アプリのバイトコードは 17。
- 依存の更新は Dependabot が月 1 回 PR を作る。中身を見てからマージする。CI が落ちたら、直しはその Dependabot のブランチにコミットする（別の PR にしない。[development/branch-and-pr.md](docs/development/branch-and-pr.md)）。

### 進め方

- 作業は **Issue** から。「#12 をやって」と言われたら `gh issue view 12` で読み、[Project](https://github.com/users/y-nosuke/projects/3) で In Progress に移してから着手する。やる順番は Project の並び順。未決の案は Claude のメモリに置かず Issue にする（[development/issues-and-adr.md](docs/development/issues-and-adr.md)）。
- **Claude Desktop では、頼まれた Issue が 1 つならそのセッションで worktree（`EnterWorktree`）を切って進め、2 つ以上なら Issue ごとに子のセッション（worktree）を立てる**。子が仕様を決めて報告し、親が並べ方・順番を計画してから、子が実装に進む。ユーザーは仕様の相談・コードの確認・承認を子のチャットで直接出す（`start-issue` の 2）。
- ブランチ名・コミット・PR のタイトルと本文・Issue の本文の形式は、git のフック・Claude Code のフック・CI が見て、合わなければ直し方を出す。その文に従う（規則は [development/branch-and-pr.md](docs/development/branch-and-pr.md)）。PR タイトルはリリースノートになる。
- 設計の判断（なぜ・没案）は ADR、今の姿は specs / designs に書く。終わった作業の記録は設計書に残さない（[docs/README.md](docs/README.md) の運用ルール）。
- **案は次の 2 つの観点で評価する**。ユーザーが「こうしたい」と案を出したら、実装の前に評価し、結論（同意 / 条件つき同意 / 反対）を先に述べ、理由と対案を添える。案に合わせるために評価を甘くしない。**Claude が案を出すときも**、推す案と別の選択肢をこの 2 つの観点で比べて示す。
  1. **一般的な設計方針・実装の慣習と比べて**：違うなら、その代償（保守性・性能・テストのしやすさなど）
  2. **AI（Claude）が開発を進めるうえで**：読みやすさ・直しやすさ・間違えやすさ（よく使われる書き方か、暗黙の動きがないか、決まりが文書になっているか、テストで確かめられるか）
- 課題だけを伝えられたときは、Claude の案を先に出す（ユーザーは自分の案を後から出して比べることがある）。
- **Claude が案を出すときは、今の設計・実装を前提にせず、あるべき姿を推す**。今の形や移行の途中の都合に合わせた案は、あるべき姿との差と、それを選ぶ理由（つなぎ・費用など）を添えて別の選択肢として示す。
- **GitHub の操作は `gh` コマンドで行う**（GitHub MCP は使わない）。Project の操作は `gh` にしかなく、入口を 1 つにすると許可の設定も揃う。
- **Issue を並行して進めるとき**は、セッションごとに worktree を切り、実装だけを並行にして確認（build・instrumented test・画面・スマホ）は 1 つずつ回す。2 本まで・DB を変える Issue は同時に 1 つだけ（[development/parallel.md](docs/development/parallel.md)）。
- 繰り返す手順はスキル（`.claude/skills/`）にある: `start-issue`（Issue の着手〜PR）・`emulator-check`（エミュレータでのテスト・確認）・`phone-check`（スマホに開発版を入れて動作確認してもらう）・`release`（リリースとスマホの更新）。
- 実装の後は、**ユーザーにコードを確認してもらう → OK ならコミット → スマホに開発版を入れて動作確認の手順を示す → ユーザーが確かめてから push・PR** の順（`start-issue` の 8・9）。
- **commit・push・タグ・マージ・GitHub の設定変更は、ユーザーの確認を取ってから**行う。自動マージは push・PR の確認で一緒に取り、その PR が受け持つ完了の条件が全部付いたときだけ有効にする（マージした後でないと確かめられない `（マージ後）` の項目は除く。それが残るなら PR は `Refs` にし、次の Issue に着手するときに一緒に確かめて閉じる）。Issue を閉じる PR なら、マージされたらセッションをアーカイブする設定も一緒にする（`start-issue` の 9）。
  - 機械（`.claude/settings.json`）が止めるのは、取り返しのつかないものだけ: リリースのタグと main への push・マージ（`gh pr merge`・`set_auto_merge`）は `ask`。commit と作業ブランチへの push はチャットの承認だけで、Auto-fix の直しは聞かずに出る。理由は [ai-practice.md](docs/development/ai-practice.md) の「`ask` の規則」。
- ユーザーへの返答は**日本語**で書く（途中経過の一言も）。

## 確かめ方

| いつ                     | 何をする                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| push 前                  | `.claude/skills/emulator-check/run-build.sh`（整形・コンパイル・ユニットテスト・Room のスキーマの上書き。1〜2 分）。通さずに push すると git の pre-push が止める。lint・release 版は CI の `build` に任せる（手元の `./gradlew build` は 30 分近くかかり、`deny` で拒まれる）。Kotlin を触ったら `spotlessCheck --rerun-tasks`（増分ビルドで検査が飛ばされることがある）。詳しくは [designs/testing.md](docs/designs/testing.md#ci-と-push-前のゲート) |
| UI・DB を変えたとき      | `.claude/skills/emulator-check/run-instrumented.sh` で、変えた画面のクラスだけ（DB を変えたら `com.pathly.data` のパッケージ）。素の `connectedDebugAndroidTest` は Wi-Fi のスマホを巻き込むので使わない。全部は PR の CI に任せる。UI はスマホに入れる前にエミュレータで画面も見る。詳しくは `emulator-check` スキル                                                                                                                                   |
| PR を出す前              | コードを変えたら `code-review` スキルで自分の変更をレビューし、指摘を直す（ドキュメントだけなら省く）                                                                                                                                                                                                                                                                                                                                                   |
| PR を出した後            | Claude Desktop では CI を自分でポーリングしない。アプリの CI 監視（Auto-fix）を有効にし、失敗したら起こしてもらう。通っても知らせは来ない。自動マージにした Issue を閉じる PR は、マージでアプリがセッションをアーカイブする                                                                                                                                                                                                                            |
| マージ前                 | CI の `build`・`instrumented-test`・`conventions`（どれも必須）。マージはマージコミットのみ                                                                                                                                                                                                                                                                                                                                                             |
| リリース前               | R8 はリリース版にしかかからない。`./gradlew assembleRelease` をエミュレータに入れて一通り触る（[designs/release.md](docs/designs/release.md)）                                                                                                                                                                                                                                                                                                          |
| 実機でしか見られないもの | GPS の長時間記録など。ユーザーに頼む（Issue の完了の条件に書く）                                                                                                                                                                                                                                                                                                                                                                                        |

## 手元の環境（Windows + Git Bash）の落とし穴

- **シェルの使い分け**: コマンドとスキルのスクリプト（`.sh`）は Git Bash で回す（Android Studio・エミュレータ・adb が Windows 側にあるため）。PowerShell はユーザーが自分で打つ用で、示すコマンドは PowerShell で書く。WSL は Windows で動かない道具（`scripts/skill-trigger-eval.sh`）だけに使う。WSL の `claude` は Windows と別に入っていて、ログインと版を別に保つ。WSL の git は worktree の `.git`（Windows のパス）を読めず、`/mnt` 越しの CRLF と実行権を「変更」と見る。
- worktree で gradle が「SDK location not found」で落ちたら、`android/local.properties`（git に入らない）が無い。worktree を作ったときに git の post-checkout が本体からコピーするので、漏れたときだけ `.claude/skills/start-issue/setup-worktree.sh` を打つ。
- adb に端末側のパス（`/data/local/tmp/...`）を渡すときは `MSYS_NO_PATHCONV=1` を付ける。付けないと Git Bash が Windows のパスに書き換える。
- `adb` が PATH に無いシェルでは `C:/Users/yoichi/AppData/Local/Android/Sdk/platform-tools/adb` を使う。Wi-Fi の接続が切れたら `adb mdns services` で見つけ直す。
- `sed -i` は CRLF を LF に変えて spotless を落とすことがある。使ったら `./gradlew spotlessApply`。
- エミュレータの UI を adb で操作するときは、1 操作ごとに画面を待つ（メニューが開き切る前に次を押すと空振りする）。

## よく使うコマンド（`android/` で実行）

```bash
./gradlew spotlessCheck testDebugUnitTest compileDebugAndroidTestKotlin   # push 前の確認（run-build.sh の既定）
./gradlew build                      # CI と同じ全部入り（lint・release・R8。手元だと 30 分近く。Claude からは deny、要るならユーザーが打つ）
./gradlew installDebug               # 開発版 com.pathly.debug を入れる（リリース版 com.pathly とは別アプリ・別データ）
./gradlew spotlessApply              # 整形の崩れを直す
./gradlew assembleRelease            # リリース版（リリース鍵は `$GRADLE_USER_HOME/gradle.properties` から。無ければ未署名）
```

## 方針

- 通知で知らせる機能は作らない（自動で動くことを優先。記録中の常駐通知は Android の要件なので例外）。
- 位置情報の削除は本人に委ね、自動削除はしない。
- 無料枠を最大限使い、段階的に広げる。詳細な仕様・設計は着手時に決める。
