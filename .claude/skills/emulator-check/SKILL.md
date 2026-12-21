---
name: emulator-check
description: エミュレータを起動して instrumented test を回す、または APK（開発版・リリース版）を入れて画面を触って確かめる手順。UI や DB を変えたとき、スマホに開発版を入れる前に自分で画面を確かめるとき、リリース前に R8 をかけたリリース版を確かめるとき、画面を見て確認したいときに使う。
---

# エミュレータで確かめる

Windows + Git Bash 前提。ユーザーへの報告は日本語。**Wi-Fi でつないだユーザーのスマホを巻き込まない**のが最重要。

## 準備（毎回）

```bash
SDK=/c/Users/yoichi/AppData/Local/Android/Sdk
ADB=$SDK/platform-tools/adb
export MSYS_NO_PATHCONV=1   # 端末側のパス（/data/local/tmp 等）を Git Bash に書き換えさせない
```

- `adb devices` にスマホ（`adb-…._adb-tls-connect._tcp`）が居ても、以下はすべて **`-s emulator-5554` / `ANDROID_SERIAL=emulator-5554`** で打つ。
- PC 側のパスを adb.exe に渡すときは `D:/root/...` の形（`/d/root/...` は adb.exe が読めない）。逆に `tar` など Git Bash のコマンドには `/d/...`。

## テスト用の AVD とスナップショット

エミュレータは **テスト用の AVD `Pathly_Test_API36`**（1 台）を、画面を触って見るのにも使う。
CI（`android-build.yml`）と同じ Play なしの `google_apis`・API 36・x86_64・`pixel_10a`（使っているスマホ）。メモリ 6GB・6 コア、
カメラ・音・使わないセンサーは切ってある（GPS と加速度センサーは残す）。地図に要る Play 開発者サービスは入っている。
名前・イメージは `emulator-lib.sh`、設定は `create-test-avd.sh` が正。

- **Play 開発者サービス（GMS）は古いまま更新されない**（Play ストアが無い。rev 7 は 25.26.35、スマホは毎月更新される）。
  古い地図の部品はネットに出るときに Apache HTTP を使うので、アプリの manifest で `org.apache.http.legacy` を宣言してある
  （宣言を外すと、ネットにつないだまま起動して 30 秒ほどで `NoClassDefFoundError: org/apache/http/ProtocolVersion` で落ちる。#382）。暫定策で、イメージを替えて外すのは #404。
  ネットにつないだまま触り、地図のタイルや Places の候補も見られる。
- スマホでは起きず、エミュレータでだけ落ちるもの（`dynamite_mapsdynamite` などの GMS の部品の中）は、まず GMS の版の差を疑う
  （`$ADB -s <シリアル> shell dumpsys package com.google.android.gms | grep versionName` を両方で見比べる）。

起動の直後は重い（load が数十まで上がり、ランチャーや systemui の「応答なし」がテストのフォーカスを奪う。#364）。
このため、**冷えた状態から起動して落ち着くまで待った状態を、スナップショット `pathly_test` に保存してあり**、
`run-instrumented.sh` は毎回そこから起動する（`-snapshot pathly_test -no-snapshot-save`。動いていればそこに戻す）。
アニメーションは切ってあり、裏のコンパイル（bg-dexopt）も済ませてある。

作る・作り直すときは、段ごとに回す（**手元の環境を変えるので、Claude は 1 つずつユーザーに確かめてから**）:

```bash
.claude/skills/emulator-check/create-test-avd.sh image      # システムイメージを入れる（C: の SDK に 4GB ほど）
.claude/skills/emulator-check/create-test-avd.sh avd        # AVD を作る（あれば消して作り直す）
.claude/skills/emulator-check/create-test-avd.sh snapshot   # エミュレータを止めてから。冷えた起動 → 落ち着いたら保存（run_in_background で）
```

スナップショットを作り直すのは:

- `run-instrumented.sh` が「スナップショットから起動できなかった（冷えた起動）」と出したとき。エミュレータを更新すると
  前のスナップショットが読めなくなる。そのまま回すと、落ち着くまで待ってから始める（遅いが落ちはしない）。
- AVD の設定やシステムイメージを変えたとき（`avd` から）。

## 起動

画面を触って見るときも、スナップショットから起動する（落ち着いた状態から始まり、閉じれば元に戻る）。

```bash
"$SDK/emulator/emulator" -avd Pathly_Test_API36 -snapshot pathly_test -no-snapshot-save -no-audio -no-boot-anim > /dev/null 2>&1 &
for i in $(seq 1 60); do
  [ "$($ADB -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 5
done
```

Bash ツールで起動するときは、起動と待ちを 1 回の呼び出しにまとめる（`&` で残したまま次の呼び出しに進める）。

### 固まる・「応答していません」が続くとき

起動に 2 分近くかかる、System UI・電話・Pathly などが次々「応答していません」になる、`system_server` が
再起動する、といった症状は、**Windows の電源調整（効率モード）でエミュレータに CPU が回っていない**のが
原因だった（2026-09-27）。ウィンドウが前面に無いと効率モードにされ、混成 CPU（P＋E コア）では特に効く。
メモリ不足に見えるが、メモリを増やしても直らない。

- 確かめ方: PC の CPU 使用率は低いのに、エミュレータの中の負荷（`$ADB -s emulator-5554 shell cat /proc/loadavg`）が
  コア数（6）を大きく超え、`qemu-system-x86_64` の CPU 時間がほとんど増えない
  （PowerShell で `(Get-Process qemu-system-x86_64).TotalProcessorTime` を 10 秒あけて 2 回見る）。
- 直し方: **ユーザーに**管理者の PowerShell で次を実行してもらう（システムの設定なので Claude は実行しない）。
  設定済み（2026-09-27）。戻すときは `disable` を `reset` に。

  ```powershell
  powercfg /powerthrottling disable /path "C:\Users\yoichi\AppData\Local\Android\Sdk\emulator\qemu\windows-x86_64\qemu-system-x86_64.exe"
  ```

- AVD は `hw.gpu.enabled=yes`・`hw.gpu.mode=host`。メモリ 2G・GPU なしだった頃はスクリーンショットが真っ白になることがあった。
- 効いていれば、起動（`boot_completed` まで）は 30 秒前後、落ち着いた後の負荷は 2 前後。
- **起動したままのエミュレータは、PC のスリープ明けに固まっていることがある**（qemu の CPU 時間が 0 のまま、
  `adb shell` も戻らない。2026-11-18）。`run-instrumented.sh` は始める前にこれを見て、起動し直す。

## instrumented test

**見張り付きのスクリプトで回す**（リポジトリのルートで）。エミュレータが固まっても待ち続けないため。

```bash
.claude/skills/emulator-check/run-instrumented.sh
# 1 クラスだけ: .claude/skills/emulator-check/run-instrumented.sh -Pandroid.testInstrumentationRunnerArguments.class=com.pathly.xxx.YyyTest
```

- テスト用の AVD をスナップショット `pathly_test` から起動する。動いていればスナップショットに戻す（前のテストの名残を残さない）。
  応答しない・別の AVD が動いているなら止めて起動し直す。冷えた起動になったら警告を出し、落ち着くまで待ってから始める。
- 別のブランチの開発版が入っていれば、アンインストールしてから始める（versionCode が下がって入らないことがあるため）。
- テスト中は 1 分ごとに、adb が応答するかと、終わったテストの数（logcat の `TestRunner` の `finished:`）が
  増えているかを見る。どちらかが 3 回続けて駄目なら、gradle とエミュレータを止めて
  「エミュレータが固まった（最後に確かめたときは N 件まで終わっていた）」と出し、終了コード 125 で終える。
- テストが始まる前（コンパイル・インストール中）は、ログが 10 分増えなければ止まったとみなす（`WATCH_STALL_MIN` で変えられる）。
- 終わったら `tests= failures= errors=` の 1 行と `exit=` を出す。前の結果は始める前に消すので、古い結果を読むことはない。
- adb はすべて `timeout` 付き・`-s emulator-5554`（gradle にも `ANDROID_SERIAL=emulator-5554` を渡す）。
- **Claude Desktop では `run_in_background` で回す**。終わったとき（固まって止めたときも）に知らせが来る。
- 1 件で 3 分を超えるテストは、エミュレータが正常でも固まったとみなされる（今のテストは 1 件数秒）。そういうテストを足すなら見張りの回数を見直す。
- 全部（200 件余り）で 3 分半ほどかかる。**ローカルでは変えた画面のクラスだけ**を回し、全部は PR の CI（`instrumented-test`）に任せる
  （`start-issue` の 6）。DB を変えたときはデータ層をまとめて回す:
  `run-instrumented.sh -Pandroid.testInstrumentationRunnerArguments.package=com.pathly.data`。
  引数なしの `run-instrumented.sh`（全部）は、CI で落ちたのにどのクラスか絞れないときなどに使う。

失敗したら `android/app/build/reports/androidTests/connected/debug/` の HTML を読む。

## ビルドを見張り付きで回す

エミュレータを使わないビルドでも止まることがある（ユニットテストの段でログが 2 時間進まなかった。2026-11-18）。

```bash
.claude/skills/emulator-check/run-build.sh                         # push 前の確認（spotlessCheck testDebugUnitTest compileDebugAndroidTestKotlin）
.claude/skills/emulator-check/run-build.sh spotlessCheck --rerun-tasks
.claude/skills/emulator-check/run-build.sh build                   # CI と同じ全部入り（手元だと 30 分ほど。ふだんは CI に任せる）
```

- ログ（`--console=plain` の出力）が 10 分（`WATCH_STALL_MIN`）増えなければ止まったとみなし、`./gradlew --stop` で
  止めて「ビルドが止まった（最後のタスク: …）」と出し、終了コード 124 で終える。それ以外は gradle の終了コードのまま。
- 見張りの仕組みは `watch-lib.sh` を 2 つのスクリプトで使い回している。
- 2 つとも `ANDROID_SERIAL` をエミュレータ（`emulator-5554`）に固定する。`run-build.sh installDebug` もエミュレータだけに入り、
  Wi-Fi のスマホには入らない（エミュレータが動いていなければ失敗する）。スマホに入れるのは `phone-check/install-dev.sh` だけ。
- 止めるときの `./gradlew --stop` は、この PC の同じ版の gradle のデーモンを**すべて**止める。別のセッション（別のワークツリー）で
  ビルドしている最中だと、そちらも落ちる。このため重いビルドは下の順番待ちに並べる。

## 順番待ち（worktree をまたいだロック）

`run-build.sh`・`run-instrumented.sh`・`hold-check-lock.sh` は、どの worktree から呼ばれても 1 つずつ走る
（`docs/development/parallel.md`）。

- ロックは本体の `.git/pathly-check.lock`（全 worktree で共通）。中の `owner` に持ち主（pid・何を・ブランチ・worktree・始めた時刻）。
- 別のものが走っていれば「順番待ち: 別の確認が走っている（…）」と出して待つ。順番が来たら「順番が来た（N 分待った）」。
  15 分（`LOCK_WAIT_MIN`）待っても来なければ、何を待っているか（どのブランチの何が・いつから）と「ユーザーに聞く」を出して終了コード 123。
- 持ち主のシェルが死んでいれば（強制終了されて片付けられなかったとき）取り上げる。スクリプトが終われば（止まって終えたときも）手放す。
- 走っていないのにロックが残って待たされるなら、`owner` を見て、ユーザーの OK を取ってから `.git/pathly-check.lock` を消す
  （ロックの削除・`./gradlew --stop`・java を止めるコマンドは、フックが許可を聞く）。
- `run_in_background` で回していれば、待っている間もほかの作業を続けられる。
- **123 で終わったら、ユーザーに聞く**。出た内容（何を待っているか）を伝え、待ち続ける（`LOCK_WAIT_MIN=<分>` を付けて再実行）・
  相手のセッションに区切りを頼む・先へ進む、のどれにするかを決めてもらう（`docs/development/parallel.md`）。
  エミュレータで速さや ANR を見る前に、別の worktree の gradle が止むのを 15 分を超えて待つときも同じ。

## APK を入れて触る

**別の worktree と並行しているときは、触る間ロックを持つ**（`docs/development/parallel.md`）。instrumented test は開発版を
入れ直して消すので、触っている最中に別の worktree で走ると画面が消える。

```bash
.claude/skills/emulator-check/hold-check-lock.sh          # run_in_background で起動し、出力に「ロックを持った」が出てから触る
# … 入れて触る …
.claude/skills/emulator-check/hold-check-lock.sh release  # 触り終わったら手放す（忘れても 30 分で手放す）
```

開発版は `install-dev.sh` で入れる。入っている開発版を見分け、上書き・版の巻き戻し・アンインストールして入れる、を選ぶ
（エミュレータのデータはテスト用なので、DB が違えば聞かずに消して入れる。`docs/development/parallel.md` の「開発版の入れ替え」）。

```bash
.claude/skills/phone-check/install-dev.sh emulator-5554        # 開発版 com.pathly.debug
./gradlew assembleRelease && $ADB -s emulator-5554 install -r 'D:/root/opt/pathly/android/app/build/outputs/apk/release/app-release.apk'   # リリース版 com.pathly
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do
  $ADB -s emulator-5554 shell pm grant <パッケージ> android.permission.$p
done
$ADB -s emulator-5554 shell dumpsys deviceidle whitelist +<パッケージ>   # 電池の最適化を外す
$ADB -s emulator-5554 shell am start -n <パッケージ>/com.pathly.MainActivity
```

**画面を見る前に、記録画面の案内を消しておく**。「位置情報の権限が必要です」のカードや「電池の最適化で記録が止まることがあります」の帯が
地図の真ん中・上を隠し、見たいものが見えなくなる（#157）。上の `pm grant` と `deviceidle whitelist` を**起動の前に**打てば出ない。

- 入れ直す（アンインストール・instrumented test の後）と、許可も電池の最適化の除外も消える。入れ直したら打ち直す。
- アプリが前に出ている間に打っても、案内は残る（アプリは画面に戻ったとき＝`ON_RESUME` に見直す）。ホームに戻ってから開き直すと消える:
  `$ADB -s emulator-5554 shell input keyevent HOME` → `am start`。
- 案内そのものを確かめたいときは、`pm revoke <パッケージ> android.permission.ACCESS_FINE_LOCATION`・
  `dumpsys deviceidle whitelist -<パッケージ>` で戻す。

- 位置を動かす: `$ADB -s emulator-5554 emu geo fix <経度> <緯度>`（`bc` は無い。計算は `awk "BEGIN{printf \"%.6f\", 139.7671 + $i*0.0006}"`）。
- 画面を見る: `$ADB -s emulator-5554 exec-out screencap -p > <scratchpad>/x.png` を Read する（画像は 1080x2424、表示は縮小されるので座標は元の大きさに直す）。
- 要素をタップする: 1 操作ごとに dump して位置を取る。**メニューやダイアログが開き切る前に次を押すと空振りする**（不具合と取り違えやすい）。

  ```bash
  tap() { $ADB -s emulator-5554 shell uiautomator dump /sdcard/ui.xml >/dev/null
    b=$($ADB -s emulator-5554 shell cat /sdcard/ui.xml | grep -oE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | head -1 | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
    set -- $b; $ADB -s emulator-5554 shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); }
  ```

  `text="…"` は完全一致で探す（前方一致にすると「再起動します」と「再起動」のように取り違える）。

- 落ちていないか: `$ADB -s emulator-5554 logcat -d | grep -E "FATAL|AndroidRuntime: [^>US]|ClassNotFound|NoSuchMethod| [EW] Pathly-"`

## スマホに入れる前に画面を確かめる

UI を変えたら、ユーザーのスマホに入れる前に開発版をエミュレータに入れ、変えた画面をスクリーンショットで見る（`start-issue` の 6）。

- 作る前に決めた形（置き場所・縦か横か）どおりか。
- **あふれたとき**: 数を多く（チップ・行を上限の先まで）・名前を長く・記録中のピルや案内の帯と並べる・シートを畳む。
  はみ出す・重なる・画面の外に押し出されて押せない、が無いか。
- 消す・戻す・まとめて操作するボタンが、その状態で押せるか（押して画面が変わることまで見る）。
- Places の候補など、ネットや API キーが要るものは開発版のエミュレータでも出る。地図の上のものは画面テストでは地図を
  差し替えるので確かめられない。ここで見る。

## リリース版（R8）の確認で触る範囲

R8 はリリース版にしかかからない。記録の開始・移動・停止 → 履歴 → 経路詳細、場所のキーワード検索（Places）→ 登録、
設定の書き出し → 読み込み → 再起動 → 「読み込む前の状態に戻す」。クラッシュとアプリのエラーログが無いこと。

## 後片付け

```bash
$ADB -s emulator-5554 emu kill
```

「応答していません（No response to onStartJob）」は、PC で gradle（別の worktree のビルド・テスト、VS Code の同期）が
同時に動き、エミュレータが CPU を取り合いで負けたときに出る（#252）。開発版は事前コンパイルされないので起動が重く、最初の画面（地図）の
描画で主スレッドが数秒ふさがり、WorkManager のジョブの開始が 8 秒の期限を過ぎる。アプリの不具合ではないので「待つ」でよい。
gradle が動いていなければ、入れ直した直後でも出ない。`logcat` で別の原因でないかだけ見る。
何度も続くなら、「起動」の「固まる・「応答していません」が続くとき」を見る。
