# リリースとバージョン管理

いつ出すか・版の付け方・開発版とリリース版の分け方・リリース鍵・リリースの手順。
決定の背景と没案は [ADR-0026](../adr/0026-release-versioning-and-signing.md)。

---

## いつ出すか

利用者に見える変更（`feat`・`fix` の PR）を、溜めすぎず・置きすぎずに出す
（背景と没案は [ADR-0084](../adr/0084-release-by-count-or-age.md)）。

| 場合                                                                                                    | 出すか                                                     |
| ------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------- |
| 未リリースの `feat`・`fix` が **10 件**になった、または最初の 1 件のマージから **7 日**たった（早い方） | 出す                                                       |
| 普段使いで困る不具合を直した                                                                            | 件数・日数を待たずに出す                                   |
| DB の移行・大きな作り直し                                                                               | 機能と混ぜずに単独の版で出す（壊れたときに原因を絞るため） |
| ドキュメント・テスト・CI だけ                                                                           | 出さない                                                   |

件数と日数は `.claude/skills/release/unreleased.sh` が数える。PR を出すときに Claude が回し、基準に当たればリリースを提案する
（`start-issue` の 9）。

---

## 版の付け方

**正は git のタグ `vX.Y.Z`**（[SemVer](https://semver.org/lang/ja/)）。`app/build.gradle.kts` がビルドのたびに git から決める。

| 値            | 決め方                | 例                                                     |
| ------------- | --------------------- | ------------------------------------------------------ |
| `versionName` | 直近の `vX.Y.Z` タグ  | タグの上 `0.3.0`／タグの後 `0.3.0+dev.5.abc1234`       |
| `versionCode` | HEAD までのコミット数 | `358`（main はマージで増える一方なので常に上書き可能） |

- タグの後の `+dev.5.abc1234` は「0.3.0 から 5 コミット先の abc1234」。SemVer のビルドメタデータ。
- `v1.0.0-rc.1` のようなプレリリースのタグも使える（GitHub Release もプレリリース扱いになる）。
- **浅い clone ではコミット数を数え間違う。** CI は `fetch-depth: 0` で全履歴を取る。
- **squash マージはしない。** ブランチ上のコミット数がマージ後の main を上回り、versionCode が戻りうる。

### どの数字を上げるか

| 上げる所 | いつ                                                                    |
| -------- | ----------------------------------------------------------------------- |
| パッチ   | 機能の追加が無い（不具合の修正・作り直しだけ）                          |
| マイナー | 機能の追加（ロードマップの区切りごとが目安）                            |
| メジャー | 大きな節目（Phase 2 を終えて普段使いできる＝`1.0.0`、クラウド同期など） |

`0.x` の間は開発中の扱い。DB のバージョン（Room）とは独立で、連動させない。

---

## 開発版とリリース版

同じ端末に**別アプリとして**両方入る。データも別。

|            | リリース版            | 開発版                                                                                                                      |
| ---------- | --------------------- | --------------------------------------------------------------------------------------------------------------------------- |
| ID         | `com.pathly`          | `com.pathly.debug`（`applicationIdSuffix`）                                                                                 |
| 表示名     | Pathly                | Pathly 開発版（`src/debug/res`）                                                                                            |
| アイコン   | 藍の地に橙の経路      | 黄の地に藍の経路とピン（地の色 `launcher_icon_background` と前景を `src/debug/res` で差し替え。起動時のスプラッシュも同じ） |
| 開いた画面 | 印なし                | 上端（ステータスバーの地）が黄（`MainActivity` の `DevBuildStatusBar`）                                                     |
| 署名       | リリース鍵            | リポジトリのデバッグ鍵                                                                                                      |
| 入れ方     | GitHub Release の APK | `./gradlew installDebug`・CI の debug APK                                                                                   |
| 用途       | 普段使い（実データ）  | 自由に試す・データをいじる                                                                                                  |

Google Maps / Places の API キーは Cloud Console で**パッケージ名＋署名の SHA-1** に制限している
（[security.md](security.md)）。**両方の組を登録すること**。登録が無い方は地図と場所検索が動かない。

| パッケージ名       | SHA-1                                                                       |
| ------------------ | --------------------------------------------------------------------------- |
| `com.pathly.debug` | `F2:6E:E8:EF:B3:AA:D7:D3:00:B3:53:1E:B9:64:0A:C9:BB:10:39:CF`（デバッグ鍵） |
| `com.pathly`       | リリース鍵の SHA-1（`keytool -list -v -keystore <鍵> -alias pathly`）       |

---

## リリース鍵

**リポジトリに含めない**（`*.jks` は `.gitignore` 済み）。Gradle プロパティで渡す。

| プロパティ                   | 中身                 | CI の Secret                                                |
| ---------------------------- | -------------------- | ----------------------------------------------------------- |
| `pathlyReleaseStoreFile`     | 鍵ファイルのパス     | `RELEASE_KEYSTORE_BASE64`（鍵ファイルを base64 にしたもの） |
| `pathlyReleaseStorePassword` | 鍵ストアのパスワード | `RELEASE_STORE_PASSWORD`                                    |
| `pathlyReleaseKeyAlias`      | 鍵の別名（`pathly`） | `RELEASE_KEY_ALIAS`                                         |
| `pathlyReleaseKeyPassword`   | 鍵のパスワード       | `RELEASE_KEY_PASSWORD`                                      |

- ローカルでは `$GRADLE_USER_HOME/gradle.properties`（既定は `~/.gradle/gradle.properties`）に書く。
  リポジトリの `gradle.properties` には**書かない**。
- 渡されていなければリリース版は**未署名**で出る。手元の build や PR の CI はそれでよい。
- **鍵をなくすと、以後リリース版を上書きインストールできない**（入れ直し＝端末のデータが消える）。
  鍵ファイルとパスワードは PC とは別の場所（パスワードマネージャー等）にも控える。

### 鍵の作り方（一度だけ）

```bash
keytool -genkeypair -v -keystore <保管場所>/pathly-release.jks -storetype PKCS12 -alias pathly -keyalg RSA -keysize 4096 -validity 36500
```

パスワードと名前（CN など）を聞かれる。PKCS12 では鍵ストアと鍵のパスワードは同じになる。

Secret に登録する base64 は Git Bash で作ってクリップボードへ送る（`-w 0` で改行を入れず 1 行にする。
`clip` は Windows のクリップボード）:

```bash
base64 -w 0 <保管場所>/pathly-release.jks | clip
```

base64 にした文字列は鍵そのものと同じ扱い。貼り付けたらクリップボードを別の内容で上書きする。

---

## リリースの手順

1. main が CI でグリーンなことを確かめる。
2. [testing.md の「実機でしか確かめられないもの」](testing.md#実機でしか確かめられないもの)を開発版で確認する。
   **R8 はリリース版にしかかからない**（開発版・instrumented test では見つからない）ので、依存を上げたあとなどは
   `./gradlew assembleRelease` した APK をエミュレータに入れ、記録・履歴・場所の検索と登録・書き出しと読み込みを一通り触る。
3. main の先頭にタグを付けて push する。

   ```bash
   git tag -a v0.3.0 -m "v0.3.0"
   git push origin v0.3.0
   ```

4. `.github/workflows/release.yml` が、リリース鍵で署名した `pathly-v0.3.0.apk` を作り、
   前のリリースからの PR のタイトルを変更点にして GitHub Release を作る。
   署名が無い・versionName がタグと合わないときは配らずに止まる。
   R8 で名前を短くしているので、リリース版のスタックトレースを読み解く `mapping-v0.3.0.txt` も一緒に載せる
   （`retrace` で元の名前に戻せる）。
5. 端末に APK を上書きインストールする（スマホで Release から入れても、PC から adb で入れてもよい）。

   ```bash
   gh release download v0.3.0 -p "*.apk"
   adb install -r pathly-v0.3.0.apk
   ```

---

## リリース版のエラー情報を読む

リリース版は R8 で名前が短くなっているので、異常終了の記録（[../specs/crash-reports.md](../specs/crash-reports.md)）の
スタックトレースは `a.b.c(SourceFile:1)` のようになって読めない。**記録にある版と同じ** `mapping-vX.Y.Z.txt` で元の名前に戻す。

1. 記録の「版」を見る（例: `0.5.0`）。開発版（`+dev` が付く・「（開発版）」）は R8 がかかっていないので戻す必要はない。
2. その版の mapping を取ってくる。

   ```bash
   gh release download v0.5.0 --repo y-nosuke/pathly -p "mapping-*.txt" -D <作業場所>
   ```

3. 貼られたスタックトレースをファイル（`crash.txt`）に保存し、Android SDK の `retrace` にかける。

   ```bash
   CT=$(ls -d /c/Users/yoichi/AppData/Local/Android/Sdk/cmdline-tools/* | sort -V | tail -1)
   "$CT/bin/retrace.bat" <作業場所>/mapping-v0.5.0.txt <作業場所>/crash.txt
   ```

   `retrace` は Android SDK の Command-line Tools に入っている（無ければ SDK Manager で入れる）。
   版が違う mapping で戻すと、もっともらしい別の名前になるので必ず版を合わせる。

- OS の記録（ANR・OS による停止）は OS の言葉で書かれているので、そのまま読める。ANR のスレッドの様子にある
  アプリのクラス名は、同じように `retrace` で戻せる。
- mapping は Release ごとに残っているので、古い版の記録も後から戻せる。

---

## データの持ち出し

リリース版は debuggable でないため、**adb からデータを読み書きできない**（`run-as` が使えない）。
実データの持ち出しは、アプリの**書き出し・読み込み**で行う（→ [../specs/backup.md](../specs/backup.md)）。

- **開発版に実データの写しを入れる**: リリース版で書き出し、開発版で読み込む。
- **鍵を替え直す**: リリース版で書き出し → 入れ直し → 新しい鍵の版で読み込む。
  2026-09 に adb で行った移行（[ADR-0026 の付録](../adr/0026-release-versioning-and-signing.md#付録-鍵の切り替えで行ったデータ移行2026-09-27)）は、
  旧アプリが debuggable だったから使えた手順で、今は要らない。
