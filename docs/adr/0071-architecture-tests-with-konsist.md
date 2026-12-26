# 0071. コードの約束は Konsist のアーキテクチャテストで止め、Room のスキーマの上書きは identityHash で見る

- Status: Accepted
- Date: 2026-12-12
- Tags: アーキテクチャ, 開発

## Context（背景）

`CLAUDE.md` の「守ること」のうち、LiveData を使わない・`android.util.Log` を直に使わない・ViewModel は Service を触らない・
層の依存の向き・`@HiltViewModel`・マイグレーションを足す・版を上げてからコンパイルする・`PREFS_NAMES` に足す、は文章で頼むだけで、
機械は見ていなかった（[ai-practice.md](../development/ai-practice.md) の「止める段」）。開発は Claude が進めるので、
破っても気づくのはレビューか、ユーザーの手元で起動が落ちたとき。テストで止めれば `run-build.sh` で手元で落ち、
落ちたときの文が直し方を伝える（#386）。

## Decision（決定）

- **アーキテクチャテストは [Konsist](https://docs.konsist.lemonappdev.com/) で書く**（`app/src/test/.../architecture/ArchitectureTest.kt`）。
  Kotlin のソースを構文で読み、import・継承・注釈を見る。JVM のユニットテストなので `run-build.sh` と CI の `build` でそのまま回る。
  落ちたときの文（`additionalMessage`）に、直し方と理由の書いてある docs を必ず添える。
- 層の向きは、Konsist の `assertArchitecture` ではなく **import で見る**。presentation が data を使ってよい 3 つ（[ADR-0048](0048-screens-use-domain-except-device-features.md)）
  のように、パッケージ単位の層の決まりから外れる例外をそのまま書けるため。
- **マイグレーションのつながり**は、`ALL_MIGRATIONS` を JVM で並べて 1 から `VERSION` まで途切れないかを見る（中身は androidTest の `MigrationTest`）。
- **`PREFS_NAMES`** は「`getSharedPreferences` に渡すのは `PREFS_NAME` という名前の定数だけ」という決まりにし、その決まりと、
  `PREFS_NAME` の値がすべて `PREFS_NAMES` にあることをテストする。
- **Room のスキーマの上書き**は `scripts/check-room-schemas.sh` で、`origin/main` にある `N.json` の **`identityHash` が変わった・消えた**ら落とす。
  gradle の後（`run-build.sh` の既定と CI の `build`）に呼ぶ。

## Alternatives（検討した没案）

- **ArchUnit** … コンパイル後のバイトコードを読む Java の定番 → **却下**。Kotlin の書き方（インライン関数・合成クラス）でずれが出やすく、
  使わない import は見えない。Android のユニットテストのクラスパスにアプリのクラスを読ませる手当ても要る。
- **自前のテスト（ソースを正規表現で読む）** … 依存が増えない → **却下**。継承（`ViewModel` を継承するか）や複数行の宣言は
  正規表現だと漏れやすく、書き方の決まりを自分で保つことになる。Konsist が新しい Kotlin を読めなくなったときの逃げ道として残す。
- **スキーマの検査を「既存の N.json が変わったら落とす」にする** … 素直 → **却下**。Room を上げて JSON の書き方だけが変わると、
  正しい変更でも落ちる（Dependabot の PR が止まる）。`identityHash` はテーブル・列・索引から作られるので、スキーマが変わったときだけ変わる。

## Consequences（結果・トレードオフ）

- `CLAUDE.md` の「守ること」から、テストと検査で止まる行を消せる。破れば `run-build.sh` で落ち、文が直し方を伝える。
- テストの依存が 1 つ増える。Konsist の中の Kotlin のパーサー（`kotlin-compiler-embeddable`）は、使う Kotlin と同じ版がよい
  （0.18.1 は 2.4.21）。Kotlin を上げるときは Konsist の追随も見る。読めない書き方が出たら、自前のテストに切り替える。
- 検査はソースの import と名前の決まりを見るので、完全修飾名で直に書くと漏れる。そこまでは見ない（レビューで拾う）。
