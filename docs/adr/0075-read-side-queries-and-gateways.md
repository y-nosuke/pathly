# 0075. 画面の読み出しは `domain/query` のクエリ、外への通信は `domain/gateway` に置き、`〜Repository` は集約の Repository だけにする

- Status: Accepted
- Date: 2026-12-16
- Tags: アーキテクチャ

関連: DDD と読み書きの分離 [0067](0067-domain-driven-design-with-cqrs-and-events.md)、集約 [0068](0068-aggregates-place-track-plan-recording.md)、
場所の窓口の分け方 [0049](0049-split-place-repository-by-responsibility.md)、アーキテクチャのテスト [0071](0071-architecture-tests-with-konsist.md)、
アウトボックス [0074](0074-place-resolution-outbox.md)。「結果」に残した `domain/model` の仕分けとクエリのメソッド名は [0076](0076-sort-domain-types-by-concept.md) で片付けた。今の姿は [designs/domain-model.md](../designs/domain-model.md) の「domain のパッケージ構成」。

## Context（背景）

書き込みを集約と Unit of Work に移した（#363〜#369）後も、`domain/repository` に前の窓口（`GpsTrackRepository`・`StopRepository`・
`WishlistRepository`・`PlaceRepository`）が残っていた（#402）。

- 画面は前の窓口と `domain/query` の両方を読み、新しい画面でどちらを使うかが決まっていなかった。
- `PlaceRepository` という名前が 2 つあり（集約の Repository と前の窓口）、両方を使うファイルは `import ... as` で使い分けていた。
- 前の窓口には、読み出しのほかに Places への問い合わせ（`nearbyPois`・`fetchPlaceDetails`）と、起動時の作り直し（総移動距離・補正の点）が混ざっていた。
  補正の点の作り直しは、書き込みのロックの外で補正の点を書いていた。
- 設定（`SettingsRepository`）と場所の検索（`PlaceSearchRepository`）も `〜Repository` と呼んでいたが、どちらも集約ではない。

## Decision（決定）

- **`domain/repository` を無くす**。`〜Repository` は集約の Repository（load・save だけ）の名前にし、集約のパッケージにだけ置く。
- **画面の読み出しは `domain/query` の `〜Queries`**（`TrackQueries`・`StopQueries`・`PlaceQueries` など。実装は data の `Room〜Queries`）。
  行きたいは場所の集約の一部なので `PlaceQueries` に入れる。アプリケーションサービスが判断に読むもの（近くの場所など）も同じクエリを使う。
- **外への通信の窓口は `domain/gateway`**（場所の検索 `PlaceSearch`・最寄りの施設 `PlaceNameLookup`・地域 `PlaceRegionLookup`）。
  ヘキサゴナルの「出口のポート」と同じ形。集約とポリシーは使わない（Unit of Work の中で通信しない）。
- **設定は `domain/settings/AppSettings`**（集約でも通信でもない、端末に残す値）。トランザクションの部品 `TransactionRunner` は `domain/shared`。
- 書き込みが混ざっていたものはアプリケーションサービスにする。
  - 起動時の作り直しは `TrackMaintenanceUseCase`。経路 1 本ごとに Unit of Work を通し、補正の点の差し替えは経路の集約の `Track.resmooth` が出す
    `TrackResmoothed` を投影（`SmoothedPointsProjection`）が書く。総移動距離の焼き直しと同じトランザクションになる。
  - 再解析の候補は `DetectMissingStopsUseCase`。Unit of Work の中で読んで候補を出し、名前は抜けた後に `PlaceNameLookup` で引く。
- 決まりは Konsist のテスト（`ArchitectureTest`）が止める: `Repository` という interface は集約のパッケージ（と土台の `domain/shared`）にだけ置く・
  presentation は集約の Repository を使わない・集約とポリシーは `domain/gateway` を使わない。

## Alternatives（検討した没案）

- **設定と検索は `domain/repository` に残し、残す理由を書く** → 却下。`〜Repository` が「集約のもの」と「そうでないもの」の 2 つの意味を持ち続け、
  取り違えやすい。テストでも「この 2 つは例外」と覚えさせることになる。
- **通信の窓口を `domain/place` に置く**（DDD の「概念ごとのモジュール」） → 却下。Places を使うのはアプリケーションサービスと画面で、
  集約は判断に使わない（集約は窓口を持たない → 0068）。集約の置き場に通信が混ざると、どれが通信かがファイルを開かないと分からず、
  「Unit of Work の中で通信しない」をパッケージで止められない。
- **`PlaceSearchRepository` の名前のまま残す**（Android の公式の推奨の、通信も含めて Repository と呼ぶ形） → 却下。このプロジェクトでは
  Repository を DDD の意味で使うと決めた（0067）ので、名前がぶつかる。
- **行きたいの読み出しを `WishlistQueries` に分ける**（画面のタブに合わせる） → 却下。行きたいは場所の集約の一部で、集約とずれる。
- **`domain/model` の読み出しのモデルも同じ変更で `domain/query` へ移す** → この決定では見送り。47 ファイルを読み出しのモデル・
  ドメインサービス・値に仕分ける判断が要り、窓口の付け替えと混ぜると確かめにくい。別の Issue で行う。

## Consequences（結果・トレードオフ）

- 「読むならクエリ、書くならアプリケーションサービス、通信は gateway」がパッケージで見分けられ、テストが止める。
- 起動時の作り直しも Unit of Work を通るので、「集約の表に書くのは Unit of Work を通る道だけ」が例外なく守られる。
- クエリのメソッド名は前の窓口のもの（`getAllTracks` など）を引き継いだ。今のクエリ（`observe〜`・`load〜`）と名付けがそろっていない。
- `domain/model` にはまだ、読み出しのモデル・ドメインサービス・値が混ざっている（別の Issue で仕分ける）。
