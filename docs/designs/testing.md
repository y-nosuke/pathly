# テスト戦略

**Pathly で何をどう守るか**を書く。JUnit・MockK・Compose Testing の一般的な書き方は
公式ドキュメントに譲り、ここには**このプロジェクト固有の判断と、実際に踏んだ落とし穴**だけ残す。

## 置き場所と使い分け

| 種類                     | 場所                   | 実行                | 対象                                                   |
| ------------------------ | ---------------------- | ------------------- | ------------------------------------------------------ |
| ユニットテスト           | `app/src/test/`        | JVM（数秒）         | ドメイン・UseCase・Repository・ViewModel・コードの約束 |
| インストルメンテーション | `app/src/androidTest/` | 実機/エミュ（数分） | DAO・マイグレーション・取り消しのある変更・Compose UI  |

**判断基準は「実際の Android が要るか」だけ**。Room の SQL・マイグレーション・外部キーの挙動は実際の SQLite が要るので
androidTest、それ以外はモックで JVM に寄せる。

## 仕様とテストの対応

テストは、確かめている仕様の節を**クラスの先頭のコメントで指す**。仕様を直すときに、どのテストが関係するかを引けるようにするため
（→ [ADR-0062](../adr/0062-spec-scenarios-and-test-references.md)）。

```kotlin
/** 計画の状態の求め直しと変更の履歴を Room の実 DB で通す（→ docs/specs/plans.md の「計画の状態」「変更の履歴」・adr/0054）。 */
```

- 指し先は `docs/specs/<名前>.md の「<見出し>」`。見出しの末尾の（…）は省いてよく、仕様の中の太字の語（`**並べ替え**` など）も指せる
  （その語がある節を指したことになる）。アプリのコードのコメントも同じ書き方で指してよい。
- `node scripts/spec-test-map.mjs` が、指し先が仕様に無いもの（見出しを変えた・消したときに起きる）を見つけて**終了コード 1** を返す。
  CI の `build` の最初と、`run-build.sh`（引数なし）で回る。仕様の見出しを変えたら、指しているコメントも直す。
- `--list` で節ごとに指しているテストを、`--untested <名前>` でテストが指していない節を出す。テストの無い節があっても落とさない
  （画面の並びや「現状しないこと」のように、テストにしない節もある）。仕様を直す Issue では、直した節にテストがあるかをここで見る。

## コードの約束を確かめるテスト

`CLAUDE.md` の約束のうち機械で見られるものは、ユニットテストと検査で止める（→ [ADR-0071](../adr/0071-architecture-tests-with-konsist.md)）。
落ちたときの文に直し方と理由の docs を書く（読むのは Claude）。

- `architecture/ArchitectureTest`（[Konsist](https://docs.konsist.lemonappdev.com/)。`src/main` のソースを読む）: LiveData・`android.util.Log` の import
  （例外は `Logger.kt`・`PathlyApplication.kt`）、層の向き（[architecture.md](architecture.md) の「レイヤーと依存の向き」）、`@HiltViewModel`。
  ソースが読めず対象が空のまま素通りしないよう、対象の数も見る。
- `data/local/migration/MigrationChainTest`: `ALL_MIGRATIONS` が 1 から `PathlyDatabase.VERSION` まで途切れずにつながる。
- `data/backup/PrefsNamesTest`: `getSharedPreferences` に渡すのは `PREFS_NAME` という名前の定数だけで、その値がすべて
  `DataBackupManager.PREFS_NAMES`（書き出しの対象）にある。
- `scripts/check-room-schemas.sh`: `origin/main` にある `schemas/N.json` の `identityHash` が変わった・ファイルが消えたら落ちる
  （版を上げずにコンパイルして上書きした）。JSON の書き方だけの変更は通す。gradle の後に見るので、`run-build.sh`（引数なし）と
  CI の `build` の `./gradlew build` の後で回る。

## 層ごとの方針

### ドメイン・UseCase（ここを厚く守る）

ドメインサービス・値（`Geo` / `TrackSmoother` / `StopDetector` / `TrackView`）は依存が無いので素直に書ける。

**`domain/usecase/` は特に厚く守る。** `PlaceEditUseCase` / `AddManualStopUseCase` は記録画面・経路詳細・
場所タブの 3 画面で共有していて、切り出す前は**近接確認の分岐が Composable 側にあってテストできなかった**。
Repository をモックすれば 3 画面ぶんの挙動をまとめて検証できるので、**画面から UseCase へ移したロジックには
必ずテストを付ける**。

経路詳細の「画面に見せる姿」と「保存した結果」は、同じ操作の列を両方に当てて比べる（`TrackEditPreviewMatchesSaveTest`）。
場所の決め方が表示と保存で別の実装なので、`TrackEdit` に操作を足したら、ここにも場面を足す。比べない場合はテストの先頭に書いてある。

### Repository

DAO をモックして JVM で回す。守りたいのは SQL ではなく**書き込み先の判断**で、たとえば
「Google の名前を `places.name` に書いていないか」「取得済みの施設情報があるとき Places を叩き直さないか」
といった、間違えても動いてしまう種類のバグを狙う。

読み出しのクエリの実装（`RoomTrackQueries`・`RoomPlaceQueries` など）は、DAO の行を組み立て直すところ（距離で絞る・並べる・変換）を
ユニットテストで、結合を instrumented test で確かめる。再解析の候補・起動時の作り直しのようなアプリケーションサービスは、
集約の Repository と点の列をメモリの偽物にして確かめる（`DetectMissingStopsUseCaseTest`・`TrackMaintenanceUseCaseTest`）。記録中の立ち寄りの判断は記録中の集約のテスト（`RecordingTest`）、
つなぎは `RecordingUseCaseTest`（偽物の Repository）と `RecordingRoomTest`（本物の Room）で確かめる。

**例外は「取り消しのある変更」**（立ち寄りの統合・削除・付け替え、場所の削除）。変更前の行を控えて消し、
子は CASCADE に任せ、取り消しでは外部キーの順に元の ID で入れ直す、という作りなので、
モックでは外部キー・CASCADE・再挿入の挙動が見えない。これらは Repository をインメモリの実 DB で組み立てて
androidTest で通す（`StopAndPlaceChangeIntegrationTest`）。同じ仕組みの操作を足したら、ここにもテストを足す。

### ViewModel

Repository をモックし、`StateFlow` の遷移を見る。**Android framework に触る部分は ViewModel に置かない**
（`data/tracking/TrackingController` に寄せてある）。そうしないとテストが書けないので、
書きにくいと感じたら設計側を疑う。

### DAO・マイグレーション（androidTest）

- DAO はインメモリ DB（`Room.inMemoryDatabaseBuilder`）。`@After` で必ず `close()`。
- **マイグレーションは `MigrationTest` で全バージョン連鎖を検証する**（`room-testing` の `MigrationTestHelper`）。
  破壊的フォールバックを無効にしているので、これが落ちるとユーザーの手元でアプリが起動しなくなる。
  `ALL_MIGRATIONS` に抜けが無いかはユニットテストの `MigrationChainTest`、版を上げずにコンパイルして `schemas/N.json` を
  上書きしていないかは `scripts/check-room-schemas.sh` が見る（上の「コードの約束を確かめるテスト」）。

### Compose UI（androidTest）

画面が壊れていないかの薄い確認に留める。地図は差し替え可能なスロットにしてあり、テストでは実地図を出さない
（実機の Google Play services に依存させないため）。

## CI と push 前のゲート

`.github/workflows/android-build.yml` が main への push / PR で動き、**`./gradlew build` 一発**で
ユニットテスト・lint・spotless（ktlint）・assemble(debug/release) をまとめて実行する。
debug APK（開発版 `com.pathly.debug`）と lint/test レポートをアーティファクトに残す（同一ブランチの新 push で進行中の実行はキャンセル）。
版を git から決めるため全履歴を取得する。リリース（タグの push）は別のワークフローで、[release.md](release.md) を参照。

> **push 前は手元で `spotlessCheck testDebugUnitTest compileDebugAndroidTestKotlin` を通すこと**
> （見張り付きの `.claude/skills/emulator-check/run-build.sh` の既定）。整形・コンパイル（本体・ユニットテスト・androidTest）・
> ユニットテストを見て、通ったら Room のスキーマの上書き（`scripts/check-room-schemas.sh`）も見る。`test` だけでは整形（`spotlessKotlinCheck`）を、本体のコンパイルだけではテストのコンパイルを見逃して
> CI で落ちる（どちらも実際に落としたことがある）。整形の崩れは `./gradlew spotlessApply` で直る。
> 通さずに push すると git の pre-push が止める（通した中身の印と比べる。[branch-and-pr.md](../development/branch-and-pr.md) の「形式の検査」）。
>
> **lint・release 版（コンパイル・`lintVitalRelease`・R8）・APK の組み立ては手元で回さず、CI の `build` に任せる**（#280）。
> 手元（Windows のノート）で `./gradlew build` を回すと 30 分近くかかり、手元の確認は 1〜2 分で済む。Claude が打たないよう、`.claude/settings.json` の `deny` で拒む。CI の `build` は 9〜13 分で、
> マージの必須チェックなので、手元で外したものも main に入る前に必ず見られる。lint の指摘は PR の CI で初めて分かる
> （直して push し直す）。debug APK はスマホに入れる（`installDebug`）ときに組み立てる。
> 重いのは lint（4 本）と R8 で、手元では CPU を取り合う。Gradle のヒープを上げても速くならない（測った結果は #280）。

インストルメンテーションテストは、同じワークフローの別ジョブ（`instrumented-test-shard`）が **CI のエミュレータ（API 36）で回す**。
`build` と並行で走る。**2 台に分けて並列に流し**（`numShards` / `shardIndex`。#477）、結果を `instrumented-test` ジョブがまとめる。
どれかの分割が失敗・中止なら `instrumented-test` が失敗する（必須チェックの名前を分ける前のまま保つため）。レポートはアーティファクト
（`instrumented-test-reports-0`・`-1`）に残る。

**アプリを変えていない PR では飛ばす**（#476。`build` より長く、待ち時間の分だけ延びるため）。`changes` ジョブが PR の差分を見て、
`android/` と `.github/workflows/android-build.yml` のどちらも変わっていなければテストを飛ばす（`instrumented-test` は何も流さずに
成功する）。調べる段が失敗したときは流す。main への push では必ず流す。アプリのビルドが `android/` の外のファイルを読むようにしたら、
`changes` の対象に足す。
main の ruleset で **`build` と `instrumented-test` の両方が必須**（PR の形式の `conventions` も必須）（どちらかが落ちている・終わっていないとマージできない →
[branch-and-pr.md](../development/branch-and-pr.md) の「main の守り」）。
手元で回すときは、Wi-Fi でつないだスマホを巻き込まないよう `ANDROID_SERIAL=emulator-5554` を付けて
`./gradlew connectedDebugAndroidTest` を実行する（付けないと、Claude Code のフック `guard-shared-processes.sh` が拒む）。手元では変えた画面のクラス（DB を変えたら `com.pathly.data` のパッケージ）だけを回し、
全部は CI に任せる（[start-issue](../../.claude/skills/start-issue/SKILL.md) の 6）。

## 実機でしか確かめられないもの

エミュレータのグリーンでは足りない項目。リリース前に手で確認する。

- **DB マイグレーションの実データ移行**（`MigrationTest` は空に近いデータでしか回らない）
- **位置情報サービスが OFF の状態での記録開始**（開始されず、「位置情報の設定を開く」が出る）
- **サービスの異常終了からの復帰**（START_STICKY での再開）。プロセスを落とすと数秒で
  `restoreTrackingIfNeeded()` が同じトラックに続けて記録を再開する
- バックグラウンドでの長時間記録・電池の最適化の影響

## 踏んだ落とし穴

- **ライセンスファイルの重複**（`6 files found with path 'META-INF/LICENSE.md'`）
  → `build.gradle.kts` の `packaging { resources { excludes += ... } }` で回避済み。
- **依存の版ずれ**（kotlinx-serialization の BOM 不整合）で androidTest だけが落ちた。
  ユニットテストが通っても androidTest が通るとは限らない。
- **腐ったテスト**は落ちるまで気づけない。UI を作り替えたら、そのテストも同時に直す
  （`TrackDetailScreen` の分割時に実際に取り残した）。
- **Room のスキーマの上書き**: エンティティを変えたあと **version を上げる前にコンパイルすると**、KSP が
  「今の version」の `schemas/<N>.json` を新しい内容で上書きする。実行時の Room は最新のスキーマとしか照らし合わせないので
  アプリは動き、ユニットテストでも `./gradlew build` でも気づけない（`MigrationTest` でだけ落ちる）。
  → 順番は「エンティティを変える → version を上げる → コンパイル」。先にコンパイルしたら
  `git checkout <前のコミット> -- app/schemas/.../<前の版>.json` で戻す。コミット前に **過去の版の `schemas/*.json` が変わっていないか** `git status` で見る。
- **整形の検査が増分ビルドで飛ばされる**: 手元の確認が通っても、spotless が up-to-date で飛ばされ、
  CI（毎回まっさらに動く）で初めて落ちることがある。Kotlin を触ったら `./gradlew spotlessCheck --rerun-tasks` で強制的に検査する。
  部分タスク（compile だけ・test だけ）もそれぞれ別のゲートを見逃す（コンストラクタを変えてテストのコンパイルが落ちた例あり）。
- **地図を描く UI テストはクラッシュする**（Play 開発者サービスの地図が、テスト環境で必要なクラスを欠く）。地図は
  `mapContent` のスロットにしてあり、テストでは空を渡す。本番の見た目は変わらない。
- **CI のエミュレータの既定は画面が小さい**: 下のほうの要素が画面外になり、UI テストが「表示されていない」「タップできない」で落ちた。
  CI は `profile: pixel_10a`（使っているスマホ。手元の AVD も同じ）にしている。
  ランナーに入っている cmdline-tools は古く `pixel_10a` を知らないので、エミュレータの前の段で `cmdline-tools/latest` を手元と同じ版（23.0）に置き換えている（emulator-runner の v2 には版を選ぶ入力が無い）。
  新しい端末に変えるときは、その端末定義がある版か（手元で `avdmanager list device -c`）を見て、版を上げる。

## エミュレータの準備（Windows）

- SDK は `C:\Users\yoichi\AppData\Local\Android\Sdk`、AVD は `D:\dev\avd`（`ANDROID_AVD_HOME`）。
- 手元の AVD はテスト用の `Pathly_Test_API36` の 1 台で、画面を触って見るのにも使う。**CI と同じ構成**（Play なしの
  `google_apis`・API 36・x86_64・`pixel_10a`（使っているスマホ）・アニメーションなし）にして、手元と CI で結果がずれないようにしている。
  メモリ 6GB・6 コア、カメラと使わないセンサーは切る。
- **起動の直後は重い**ので、落ち着いた状態をスナップショット（`pathly_test`）に保存し、テストは毎回そこから起動する。
  Play ストア入り・4GB・4 コアの AVD を冷えた状態から使っていた頃は、起動の直後に load が 35 まで上がり、ランチャーや
  systemui の「応答なし」が画面テストのフォーカスを奪って落ち、時間の測定も回ごとに数倍ぶれた（#364・#374）。
- 作り方・作り直すときは、スクリプト `create-test-avd.sh` とスキル `emulator-check` の [troubleshooting.md](../../.claude/skills/emulator-check/troubleshooting.md)。
- `avdmanager` / `sdkmanager` は JDK 25 だと「Java 17 以上が必要」と誤って止まる。`JAVA_HOME` を Android Studio の JBR
  （`C:\Program Files\Android\Android Studio\jbr`）に向けると動く。Gradle は自前の JDK で動くので影響しない。
  Git Bash から `sdkmanager.bat` に `system-images;android-36;…` を渡すと `;` で別々の引数に分かれる。`/` 区切り
  （`system-images/android-36/google_apis/x86_64`）で渡す。`avdmanager` の `-k` は `;` 区切りでないと読まない。
- 起動・テスト・APK を入れて触る手順は、Claude のスキル `.claude/skills/emulator-check/` にまとめてある。

## テスト実行

```bash
./gradlew spotlessCheck testDebugUnitTest compileDebugAndroidTestKotlin   # push 前の確認
./gradlew build                                                           # CI と同じ全部入り（手元だと 30 分ほど。Claude からは deny）
```

```bash
./gradlew connectedAndroidTest
```

```bash
./gradlew test --tests "com.pathly.domain.usecase.PlaceEditUseCaseTest"
```

レポート: `app/build/reports/tests/testDebugUnitTest/index.html`
