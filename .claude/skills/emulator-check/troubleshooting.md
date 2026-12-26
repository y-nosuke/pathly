# エミュレータで困ったとき・環境を作るとき

`emulator-check` の「困ったとき・環境を作るとき」から開く。`$ADB`・`$SDK` は [SKILL.md](SKILL.md) の「準備（毎回）」のもの。

## 固まる・「応答していません」が続くとき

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

### 「No response to onStartJob」

「応答していません（No response to onStartJob）」は、PC で gradle（別の worktree のビルド・テスト、VS Code の同期）が
同時に動き、エミュレータが CPU を取り合いで負けたときに出る（#252）。開発版は事前コンパイルされないので起動が重く、最初の画面（地図）の
描画で主スレッドが数秒ふさがり、WorkManager のジョブの開始が 8 秒の期限を過ぎる。アプリの不具合ではないので「待つ」でよい。
gradle が動いていなければ、入れ直した直後でも出ない。`logcat` で別の原因でないかだけ見る。
何度も続くなら、上の電源調整を疑う。

## Play 開発者サービスの版の差

- **Play 開発者サービス（GMS）は古いまま更新されない**（Play ストアが無い。rev 7 は 25.26.35、スマホは毎月更新される）。
  古い地図の部品はネットに出るときに Apache HTTP を使うので、アプリの manifest で `org.apache.http.legacy` を宣言してある
  （宣言を外すと、ネットにつないだまま起動して 30 秒ほどで `NoClassDefFoundError: org/apache/http/ProtocolVersion` で落ちる。#382）。暫定策で、イメージを替えて外すのは #404。
  ネットにつないだまま触り、地図のタイルや Places の候補も見られる。
- スマホでは起きず、エミュレータでだけ落ちるもの（`dynamite_mapsdynamite` などの GMS の部品の中）は、まず GMS の版の差を疑う
  （`$ADB -s <シリアル> shell dumpsys package com.google.android.gms | grep versionName` を両方で見比べる）。

## AVD とスナップショットを作る・作り直す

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

## 順番待ちのロック

- ロックは本体の `.git/pathly-check.lock`（全 worktree で共通）。中の `owner` に持ち主（pid・何を・ブランチ・worktree・始めた時刻）。
- 別のものが走っていれば「順番待ち: 別の確認が走っている（…）」と出して待つ。順番が来たら「順番が来た（N 分待った）」。
  15 分（`LOCK_WAIT_MIN`）待っても来なければ、何を待っているか（どのブランチの何が・いつから）と「ユーザーに聞く」を出して終了コード 123。
- 持ち主のシェルが死んでいれば（強制終了されて片付けられなかったとき）取り上げる。スクリプトが終われば（止まって終えたときも）手放す。
- 走っていないのにロックが残って待たされるなら、`owner` を見て、ユーザーの OK を取ってから `.git/pathly-check.lock` を消す
  （ロックの削除・`./gradlew --stop`・java を止めるコマンドは、フックが許可を聞く）。
