# 0076. domain の型は誰が使うかで置き場を決め、寄せ集めの `domain/model` を置かない

- Status: Accepted
- Date: 2026-12-17
- Tags: アーキテクチャ

関連: 読み出しのクエリと通信の窓口 [0075](0075-read-side-queries-and-gateways.md)、集約 [0068](0068-aggregates-place-track-plan-recording.md)、
アーキテクチャのテスト [0071](0071-architecture-tests-with-konsist.md)、場所の確保 [0073](0073-place-allocation-and-id-before-save.md)。
今の姿は [designs/domain-model.md](../designs/domain-model.md) の「domain のパッケージ構成」と「名付け」。

## Context（背景）

0075 で `domain/repository` を無くしたあとも、`domain/model`（47 ファイル）には性質の違う型が混ざっていた。混ざっていたのは、読み出しの形（`PlaceListItem` など）、ドメインサービス（`StopDetector`・`TrackSmoother`）、値（`Priority`・`ThemeMode`）、画面でしか使わない型（`NearbyStopPrompt`）。

困っていたこと:

- 新しい型をどこに置くかが決まっていなかった。
- 読み出しの `Place`・`Plan`・`PlanItem`・`Stop`・`WishFulfillment` が、集約のパッケージの型と同じ名前で、import を取り違えやすかった。
- 計画の集約が、読み出しの型を受ける `PlanStatusRules` を使っていた。
- クエリのメソッド名が、前の窓口の名前（`getAllTracks` など）のままだった。

## Decision（決定）

- 型の置き場は、**誰が使うか**で 1 つに決める。
  - 読み出しの形とその上の計算 → `query`
  - 1 つの集約だけが使うもの → その集約
  - 集約をまたぐもの → `shared`
  - 通信の戻り値 → `gateway`
  - 設定の値 → `settings`
  - アプリケーションサービスの入出力 → `usecase`
  - 画面でしか使わないもの → `presentation`
- 寄せ集めの `domain/model` は置かない。
- 集約と同じ概念の読み出しの形は **`〜View`** にする（`PlaceView`・`PlanView`・`PlanItemView`・`StopView`・`TrackView`）。名前が重なっていなかった `GpsTrack` も、同じ決まりで `TrackView` にした。場所の集約の `WishFulfillment` と重なる読み出しの型は `WishHistoryEntry` にした。
- 集約は、ほかの集約のパッケージと読み出しの形を使わない（補正の `TrackSmoother` は経路と記録中の両方が使うので `shared`）。計画の自動の状態は `PlanStatus.auto` として集約側に置き、読み出しの上の判定（`PlanStatusRules`）は `query` に置く。
- クエリのメソッド名は、`Flow` を返すものを `observe〜`、1 回引くものを `load〜`（真偽は `has〜`・`is〜`）にする。判断の材料のクエリも例外にしない。
- 次の 5 つを `ArchitectureTest`（Konsist）で止める。
  - `domain.model` が無いこと
  - 集約がほかの集約のパッケージを使わないこと
  - 集約と同じ名前の型がほかのパッケージに無いこと
  - 集約が読み出しの形を使わないこと（`〜Queries` の interface で引くのはよい）
  - クエリのメソッド名の形

## Alternatives（検討した没案）

- **種類ごとに置く**（`query`・`service`・`value`）→ 却下。決まりは短いが、`Priority` のような集約の値が集約から離れる。値か計算かで迷う型も出る（`PlaceRegion` は値と数え上げの両方を持つ）。
- **読み出しの型だけを `query` へ移し、残りを `shared` に寄せる** → 却下。約 30 の型が `shared` に集まり、「集約をまたぐもの」という意味が無くなる。置き場が曖昧なままになる。
- **型ごとに `〜Row`・`〜Detail` などを付ける** → 却下。意味は伝わりやすいが、決まりが 1 つにならない。新しい型でどれを付けるか迷い、テストでも止められない。

## Consequences（結果・トレードオフ）

- 置き場と名前が決まりとテストで決まるので、新しい型の置き場で迷わない。import の取り違えもテストが止める。
- 1 度だけ、domain・data・presentation のほぼ全部のファイルで import と名前が変わった（画面の振る舞いは変えていない）。
- `PlaceCategoryGroup`（地図のアイコンの分類）と `WishlistFlag`（旗の見た目）は、読み出しの形と業種の選択肢が使うので、それぞれ `place`・`query` に置いた。domain の型が使うものは `presentation` に置けない。
