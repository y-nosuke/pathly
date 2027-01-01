# ドメインモデルの設計

Pathly の domain 層を、集約・エンティティ・値オブジェクト・ドメインサービス・ドメインイベントでどう組むか。
**決めた理由と没案は ADR にある**（[ADR-0067](../adr/0067-domain-driven-design-with-cqrs-and-events.md)・
[ADR-0068](../adr/0068-aggregates-place-track-plan-recording.md)・[ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)・
[ADR-0075](../adr/0075-read-side-queries-and-gateways.md)）。
本書は「どこに何を置くか」と「何と何をそろえるか」を書く。決まりそのもの（何が起きるか）は specs が正で、本書には写さない。

---

## 層と依存の向き

矢印は依存の向き（矢印の元が先を知っている）。domain はほかの層を知らない。

```mermaid
flowchart LR
  presentation --> domain
  data --> domain
```

| 層           | 置くもの                                                                                                       |
| ------------ | -------------------------------------------------------------------------------------------------------------- |
| presentation | 画面（Compose）・ViewModel                                                                                     |
| domain       | アプリケーションサービス・集約・ポリシー・ドメインサービス・集約の Repository とクエリの interface（下の構成） |
| data         | 集約の Repository とクエリの実装（Room）・Places・Geocoder・WorkManager（アウトボックスの処理）                |

## domain のパッケージ構成

パッケージごとの中身の一覧は [android/README.md](../../android/README.md) が正。ここは置き場の決まりを書く。

```text
com/pathly/domain/
├── usecase/      アプリケーションサービス（書き込みの入口。読む・通信する・Unit of Work を通す順番を持つ）とその入出力
├── place/        集約ごとに 1 つ: 集約・エンティティ・値オブジェクト・イベント・集約の Repository の interface・その集約だけの計算
├── track/
├── plan/
├── recording/
├── weather/      立ち寄りの天気と、その置き場の interface（集約ではない）
├── photo/        経路の写真の画像の置き場の interface（写真の情報は経路の集約が持つ）
├── policy/       ポリシー（イベントを受けて別の集約を直す）・投影
├── query/        読み出しの interface（`〜Queries`。画面と、アプリケーションサービス・ポリシーの判断の材料）・読み出しの形・その上の計算
├── gateway/      外への通信の interface（Places・Geocoder・天気予報。集約とポリシーは使わない）とその戻り値
├── settings/     設定（端末に残す値。集約でも通信でもない）とその値の型
└── shared/       集約をまたぐ値オブジェクト・id の型・イベントと集約の土台・Unit of Work とトランザクションの部品
```

- **`〜Repository` は集約の Repository だけ**で、集約のパッケージに置く（土台の `AggregateRepository` は `shared`）。
  `domain/repository` というパッケージは置かない。読み出し・通信・設定を「Repository」と呼ぶと、集約の Repository と取り違えるため
  （→ [ADR-0075](../adr/0075-read-side-queries-and-gateways.md)）。
- **型の置き場は「誰が使うか」で 1 つに決める**（寄せ集めの `model/` は置かない → [ADR-0076](../adr/0076-sort-domain-types-by-concept.md)）。

  | 型                                                                                 | 置き場                               | 例                                               |
  | ---------------------------------------------------------------------------------- | ------------------------------------ | ------------------------------------------------ |
  | 読み出しの形（クエリが返す型）と、それを材料にした計算・判定                       | `query/`                             | `PlaceView`・`PlaceListItem`・`PlanActuals`      |
  | 1 つの集約だけが使う値・計算                                                       | その集約のパッケージ                 | `Priority`・`PlanStatus`・`StopDetector`         |
  | 集約をまたぐ値・計算                                                               | `shared/`                            | `Coordinate`・`GpsPoint`・`Geo`・`TrackSmoother` |
  | 外への通信の戻り値（集約が使う値は集約か `shared/`。集約は `gateway/` を使えない） | `gateway/`                           | `PlacePrediction`・`MapRegion`                   |
  | 設定の値                                                                           | `settings/`                          | `ThemeMode`・`MapPlaceFilter`                    |
  | アプリケーションサービスの入出力                                                   | `usecase/`                           | `StopCandidate`・`StopMergeResult`               |
  | 画面でしか使わないもの                                                             | `presentation/`（domain に置かない） | `NearbyStopPrompt`                               |

- 集約のパッケージはほかの集約のパッケージを使わない（2 つの集約が使う型は `shared/` へ）。読み出しの形（`query/` の `〜View` など）を使わない。集約が判断に使う値・決まりは集約か `shared/` に置く
  （計画の自動の状態 `PlanStatus.auto` は `plan/`、読み出しの上の判定 `PlanStatusRules` は `query/`）。`〜Queries` の interface で引くのはよい（`PlaceAllocation`）。
- 決まりは `ArchitectureTest`（Konsist）が止める: `Repository` という interface の置き場・presentation が集約の Repository を使わない・
  集約とポリシーが `gateway` を使わない・`model` を置かない・集約がほかの集約を使わない・集約と同じ名前の型をほかに置かない・集約が読み出しの形を使わない・クエリのメソッド名。

### 名付け

集約・値オブジェクトの名前は [glossary.md](../specs/glossary.md) の言葉に合わせる。種類ごとの名付けは次のとおり。

| 種類                           | 名付け                                                                 | 例                                               |
| ------------------------------ | ---------------------------------------------------------------------- | ------------------------------------------------ |
| 集約（ルート）                 | 概念の名前そのまま                                                     | `Place`・`Track`・`Plan`・`Recording`            |
| 集約の Repository              | `〜Repository`（`load`・`save` だけ）                                  | `PlaceRepository`                                |
| ドメインイベント               | 過去形                                                                 | `StopsChanged`・`WishFulfilled`                  |
| ポリシー                       | `〜Policy`（何をするかで名付ける）                                     | `ReconcileWishesPolicy`                          |
| アプリケーションサービス       | `〜UseCase`（Google の推奨の名前に合わせる）                           | `PlaceEditUseCase`                               |
| クエリ                         | `〜Queries`（読み出しの interface）                                    | `PlaceQueries`                                   |
| クエリのメソッド               | `Flow` は `observe〜`、1 回引くのは `load〜`（真偽は `has〜`・`is〜`） | `observePlaces`・`loadTrack`                     |
| 読み出しの形（集約と同じ概念） | `〜View`（集約と同じ名前にしない）                                     | `PlaceView`・`PlanView`・`StopView`・`TrackView` |
| 外への通信の窓口               | 何をするかで名付ける（`〜Lookup`・`〜Search`）                         | `PlaceNameLookup`・`PlaceSearch`                 |
| id                             | `〜Id`                                                                 | `PlaceId`・`StopId`                              |

## 書き込みと読み出しの流れ

### 書き込みの流れ

```mermaid
sequenceDiagram
  participant VM as ViewModel
  participant UC as アプリケーションサービス
  participant UoW as Unit of Work
  participant Repo as 集約の Repository
  participant Agg as 集約
  participant Pol as ポリシー
  participant Out as アウトボックス
  VM->>UC: 書き込みを頼む
  UC->>UoW: ロックを取り、トランザクションを始める
  rect rgba(255, 224, 138, 0.25)
    UC->>Repo: load
    Repo-->>UC: 集約
    UC->>Agg: メソッドを呼ぶ（決まりを守り、イベントを溜める）
    UC->>Repo: save（scope を通す）
    loop 新しいイベントが無くなるまで
      UoW->>Pol: 溜まったイベント（先入れ先出し・同じトランザクション）
    end
    UoW->>Repo: 登録された削除
    UoW->>Out: 後で処理するイベントを書く
  end
  UoW-->>UC: コミットし、afterCommit を行い、ロックを放す
  UC-->>VM: 結果（画面に出す一言・取り消しの手がかり）
```

色の付いた範囲が 1 つのロックと 1 つのトランザクション。

- **ViewModel は集約の Repository を呼ばない**。書き込みは必ずアプリケーションサービスを通す。
- **アプリケーションサービスは決まりを持たない**。決まりは集約のメソッドとポリシーとドメインサービスに置く。
  アプリケーションサービスがするのは、読む・呼ぶ・保存する・結果を返すことと、順番（経路を閉じる前に確定する など）だけ。
- **アプリケーションサービスは読み出しの形を引数に取らない**（→ [ADR-0094](../adr/0094-writes-take-plan-content-and-place-changes.md)。`ArchitectureTest` が止める）。
  計画の保存・下書きは計画の id と中身（`PlanContent`）、場所の編集は場所の id と変えたこと（`PlaceChanges`・`WishEdit`。null は触っていない項目）、
  経路の編集は操作の列（`TrackEdit`）を受け取る。
- 画面に返す結果（「まとめました」・紐付けが断られた・取り消しの手がかり）は、イベントではなくアプリケーションサービスの戻り値で返す。

### Unit of Work

`domain/shared/UnitOfWork`。**1 つのロックと 1 つのトランザクション**を 1 組にした書き込みの単位
（ロックは `WriteLock`。実装は data の `SessionWriteLock`）。

- **集約の読み書きは `UnitOfWorkScope`（`load`・`loadAll`・`save`・`delete`）を通す**。`loadAll` は多くの集約をまとめて読む（ポリシーが変わった場所を読むときなど。問い合わせの回数を集約の数に比例させない）。集約の Repository のメソッドは `UnitOfWork.Access` を取り、
  これは Unit of Work の中でしか作れないので、`repo.save(aggregate)` を直接書くとコンパイルが通らない。
  scope を通すと、保存・削除のときに集約のイベントがポリシーへ回り、書く集約の前の姿が取り消しの控えに入る。
- **保存は DB を読み直さない**。Unit of Work は読んだ集約の写し（`AggregateRepository.copyOf`）を DB の今の姿として持ち、`save(aggregate, stored)` に渡す。
  Repository はそれと比べて変わった行だけ書く（行は id で突き合わせる）。読まずに保存する集約と、同じ書き込みで 2 回目に保存する集約だけ、
  Unit of Work が DB から読んで渡す。DB に無ければ `stored` は null で、Repository は同じ id で行を足す。
- **id はアプリが作るときに振る**（UUIDv7 → [ADR-0077](../adr/0077-uuid-ids-issued-by-the-app.md)）。集約は `Place.create`・`Track.start`・`Plan.create` などで
  `PlaceId.new()` のように id を持って生まれ、id が null の集約は無い。集約の中の行（立ち寄り・行きたいの行・計画の行）も足すときに振る。
  保存の前に id が分かるので、作ったことを id 入りのイベントで出せ、保存してから読み直す必要もない。
  id の順に意味は持たせない（並べるのは日時の列。同じ日時どうしの順を決めるのにだけ id を使う）。
- **イベントは先入れ先出しで処理し、新しいイベントが無くなるまで回す**。回す数に上限があり、超えたら（ポリシーが輪になったら）全部戻す。
- **集約を消すのは登録だけ**（`scope.delete`）。行を消すのはポリシーを回し終えた後・コミットの前なので、ポリシーは消える集約とそれへの参照をまだ読める。
- **ポリシーやブロックが失敗したら、ブロックで保存した集約も含めて何も書かれない**。
- `afterCommit`・`afterRollback` は、コミット・ロールバックの後に 1 回だけ行う（ロックはまだ持っている）。画面への知らせなど、DB に書かない後始末に使う。`afterCommit` の中の失敗はコミットを戻さない（`com.pathly.util.Logger` でログに残す。
  domain が使う Android の道具はこれだけで、ログの決まり（[logging.md](logging.md)）を 1 か所に保つために使う）。
- `afterUndo` は、その書き込みを取り消したとき、取り消しのトランザクションの後に行う（集約でないものを戻すため）。
- **後で処理するイベントは `scope.defer` で積む**。登録された削除の後・コミットの前にアウトボックスの表に書き、コミットの後に処理を予約する
  （ロールバックすれば残らない）。処理が済んだら、結果を書く Unit of Work で `scope.completeDeferred` で消す（→ 下の「後で処理するイベント」）。

決まり:

- **ロックは再入できない**。Unit of Work の中から別のアプリケーションサービスを呼ばない
  （ポリシーは Unit of Work の中で直接動く）。
- **Unit of Work の中でネットワークを呼ばない**。トランザクションを持ったまま待つと、記録サービスの点の保存（ロックの外）まで止まる。
  要るものは Unit of Work に入る前に引いておく。後で処理するものはアウトボックスへ。
- **集約の表に書くのは Unit of Work を通る道だけ**にする。ロックの外で列ごとに書くと、集約を丸ごと保存したときにその値を上書きで消すため。
  起動時の作り直し（総移動距離・補正の点 → `TrackMaintenanceUseCase`）も経路 1 本ごとに Unit of Work を通す。

### 読み出しの流れ

```mermaid
sequenceDiagram
  participant VM as ViewModel
  participant Q as クエリ（interface は domain/query・実装は data）
  participant DB as Room（SQLite）
  VM->>Q: 購読する
  Q->>DB: 結合クエリ
  loop 表が変わるたび
    DB-->>Q: 行
    Q-->>VM: 読み出しのモデル（Flow）
  end
```

集約も Repository も通らない。アプリケーションサービスとポリシーも、判断の材料はクエリで読む（集約はクエリを持たない → ADR-0068）。

- 読み出しのモデルは画面の都合で作ってよく、集約の形にそろえない。表示が変わったら、ここだけ直す。
- 集約から画面の値を組み立てない。集約の Repository に Flow を足さない。

---

## 値オブジェクト

決まりを持つ値は値オブジェクトにする。作れた時点で正しい（作るときに決まりを確かめ、だめなら作れない）。

| 値                                             | 決まり（例）                                                         | 型                                      |
| ---------------------------------------------- | -------------------------------------------------------------------- | --------------------------------------- |
| id（`PlaceId`・`StopId`・`TrackId`・`PlanId`） | 種類ごとに別の型（`@JvmInline value class`）。取り違えると型で落ちる | `shared/Ids.kt`                         |
| 座標                                           | 緯度・経度の範囲。距離の計算（`Geo` に任せる）                       | `Coordinate`                            |
| 場所の名前                                     | 前後の空白を落とす。空なら名前なし                                   | `PlaceName`                             |
| メモ                                           | 前後の空白を落とす。空ならメモなし                                   | `Note`                                  |
| 行きたいの優先度                               | 3 段                                                                 | `Priority`                              |
| 行った日                                       | 今日以前。分からないこともある（`VisitDate?` の null）               | `VisitDate`                             |
| 期間（到着・出発）                             | 到着 ≤ 出発（到着 = 出発もありうる）。決まりはここだけに置く         | `StayPeriod`                            |
| 施設の紐付け                                   | Google の place ID・施設名・住所・業種・施設の座標の組               | `FacilityLink`                          |
| 地域                                           | 国・都道府県・市区町村の組                                           | `PlaceRegion`                           |
| 計画の日付・日数                               | 日数は 1 以上。何日目が日付になる                                    | 型は分けず、`Plan` の集約が決まりを持つ |
| 着く時刻・滞在                                 | 0 時からの分。範囲                                                   | 型は分けず `Int?`                       |

値オブジェクトは domain の中だけで使い、Room の Entity は今の列の型のまま（変換は data の境界で行う）。

---

## 集約

切り方と理由は [ADR-0068](../adr/0068-aggregates-place-track-plan-recording.md)。元にした概念は [specs/model.md](../specs/model.md)、テーブルの関係は [database.md](database.md)。ここでは、それぞれの集約が受けるコマンドと出すイベントの見取り図を置く。
名前は [glossary.md](../specs/glossary.md) に合わせる。

```mermaid
classDiagram
  namespace 場所の集約 {
    class Place
    class WishFulfillment
  }
  namespace 経路の集約 {
    class Track
    class Stop
    class Photo
  }
  namespace 計画の集約 {
    class Plan
    class PlanItem
  }
  namespace 計画の下書きの集約 {
    class PlanDraft
  }
  namespace 記録の集約 {
    class Recording
  }
  <<AggregateRoot>> Place
  <<AggregateRoot>> Track
  <<AggregateRoot>> Plan
  <<AggregateRoot>> PlanDraft
  <<AggregateRoot>> Recording
  Place *-- WishFulfillment
  Track *-- Stop
  Track *-- Photo
  Plan *-- PlanItem
  Stop ..> Place : placeId
  PlanItem ..> Place : placeId
  WishFulfillment ..> Stop : stopId
  Plan ..> Track : trackId
  PlanDraft ..> Plan : planId
  Recording ..> Track : trackId
  Recording ..> Place : placeId
```

- 囲みが集約の境界で、`<<AggregateRoot>>` が集約ルート（記録の集約は記録中の間だけある）。`*--` は集約の中にあり、集約と一緒に読み書きするもの。
- 点線の矢印は集約をまたぐ id での参照（ラベルがどの id で指すか）。集約は相手を id でしか持たない。
- 行きたい・訪問済みの印のような値は箱にしない（[specs/model.md](../specs/model.md) と同じく、場所が持つもの）。

### 場所（`Place`）

| 持つもの                                                                 | テーブル                             |
| ------------------------------------------------------------------------ | ------------------------------------ |
| 名前・メモ・アンカー座標・由来・地域                                     | `places`                             |
| 施設の紐付けと解決の状態（同じ施設の相手・別の場所として残すと決めたか） | `google_places`・`place_resolutions` |
| 地図のアイコンの ID（複数）                                              | `google_map_pois`                    |
| 行きたいの状態（行きたい：優先度・入れた日時／行きたいでない）           | `wishlist`                           |
| 手動の訪問済みの印                                                       | `visited_places`                     |
| 行きたいの履歴（回ごと。立ち寄りで終わった／記録なしで行った）           | `wishlist_fulfillments`              |

| コマンド（例）                           | 出すイベント                    |
| ---------------------------------------- | ------------------------------- |
| 作る（場所の確保から）                   | `PlaceCreated`                  |
| 名前・メモを直す                         | `PlaceEdited`                   |
| 行きたいに入れる・外す・優先度を変える   | `WishChanged`                   |
| 記録なしで行った                         | `WishFulfilled`                 |
| 立ち寄りの事実に合わせる（ポリシーから） | `WishFulfilled`・`WishRestored` |
| 施設に紐付ける                           | `PlaceLinked`                   |
| まとめる（相手に吸い込まれる）           | `PlaceMerged`                   |
| 消す                                     | `PlaceDeleted`                  |

- 「立ち寄りの事実」（`PlaceStops`）は、その場所の立ち寄りの id と到着時刻の一覧。集約は経路を知らず、ポリシー・アプリケーションサービスが
  `PlaceStopsQueries` で引いて引数で渡す。
- 編集を溜めて保存するとき、行きたいを変えるメソッド（優先度・外す・行った）には、編集部が見せていた回の id を渡す。もう今の回でなければ何もしない
  （その間に立ち寄りで終わった回・ほかで入れ直した回を書き換えない）。「行った」が先に終わっていたら、訪問済みの印だけ付ける。
- 手動の訪問済みの印を付け外しできるのは、立ち寄りが無いときだけ。これも「立ち寄りの事実」で決める。
- 地域の書き込み（`ResolvePlaceRegionUseCase`）も Unit of Work を通す。地域は引いた時刻と一緒に持ち、入れても更新日時は変えない。
- 名前・メモ・行きたい・訪問済み・施設の紐付け・地域は、アプリケーションサービス（`PlaceEditUseCase`・`ResolvePlaceNameUseCase`・`ResolvePlaceRegionUseCase`）から集約で書く。
  まとめる・消すは `MergePlacesUseCase`・`DeletePlaceUseCase`。
- **場所を作るのはドメインサービスの場所の確保（`PlaceAllocation`）だけ**（[ADR-0073](../adr/0073-place-allocation-and-id-before-save.md)）。
  施設が分かっていれば施設の同一性で、必ず新しくと言われたら寄せず、それ以外は 30m 以内（作った日時の早いもの。同じなら id）で既存の場所に寄せ、無ければ `Place.create` で作る
  （寄せ先は `PlaceAllocationQueries` で 1 回ずつ引く）。画面で選んだ施設（`PickedFacility`）は、Unit of Work に入る前に `PickedFacilityResolver` が
  API で確かめて `FacilityToLink` にする（通信するため → [ADR-0083](../adr/0083-keep-map-poi-id-apart-from-places-id.md)）。今ここを立ち寄りだけは待たずに始め、後で確かめる
  （`withoutLookup`）。使い手は記録中の検出（ポリシー）・今ここを立ち寄り・手で足す・再解析・選び直し・場所の登録。
  自分で選んだ場所は DETECTED から USER に上げ（`Place.claimByUser`）、手で決めた場所には解決の記録を付ける（`Place.markFacilityResolved`）。
  結果（`AllocatedPlace`）は作ったかを持つ（今ここを立ち寄りで、やめたときに片付けるか）。
- 新しい場所の id は `Place.create` が振る（[ADR-0077](../adr/0077-uuid-ids-issued-by-the-app.md)）。`Place.create` が id 入りの `PlaceCreated` を出す。
- まとめるとき、残る場所が消える場所を吸い込む（`Place.absorb`。名前・メモ・行きたい・訪問済みの印・行きたいの履歴・施設の紐付け。決まりは ADR-0037）。
  施設は 1 つの場所にしか付かないので、消える場所を先に保存して施設を外し、それから残る場所を保存する。
- 聞かずにまとめてよいか（`Place.isMergeableWithoutAsking`。名前の解決で同じ施設と分かったとき）・手で消してよいか（`Place.delete`。立ち寄りが無いこと）・
  自動の場所を回収するか（`Place.recycleIfUnused`）は集約が決める。

### 経路（`Track`）

| 持つもの                                     | テーブル       |
| -------------------------------------------- | -------------- |
| 名前・お気に入り・期間・総移動距離・記録中か | `gps_tracks`   |
| 立ち寄り（場所は id で指す・期間・メモ）     | `stops`        |
| 写真の情報（指定した立ち寄り・撮影日時など） | `track_photos` |

| コマンド（例）                                           | 出すイベント                                     |
| -------------------------------------------------------- | ------------------------------------------------ |
| 立ち寄りを足す・消す・まとめる・付け替える・期間を変える | `StopsChanged`（変わった場所の id）              |
| 立ち寄りをまとめる（上に加えて）                         | `StopsMerged`（残る id・吸い込まれた id）        |
| 名前を変える・お気に入り                                 | `TrackEdited`                                    |
| 確定する（記録の終わり）                                 | `TrackFinalized`                                 |
| 補正の点を作り直す（起動時。終えた経路だけ）             | `TrackResmoothed`（作り直した点）                |
| 写真を足す・外す                                         | `PhotosAdded`・`PhotosRemoved`                   |
| 経路を消す                                               | （写真があれば `PhotosRemoved`・）`TrackDeleted` |

- `StopsChanged` には、前に指していた場所と今指す場所の両方を入れる（付け替えで、前の場所の行きたいも戻りうる → ADR-0065）。
  メモを直すのは立ち寄りの事実（どこにいつ着いたか）を変えないので、イベントを出さない。
- `TrackDeleted` には、立ち寄りが指していた場所と、消える立ち寄りの id を入れる。行が消えるのはポリシーの後なので、
  行きたいの見直しは消える立ち寄りを外して判断する。
- 立ち寄りの期間は `StayPeriod`（出発は到着より前にならない。同じ時刻はある）。決まりはそこだけに置く。
- 写真の画像のファイルは集約の外（`PhotoStore`）。アプリケーションサービスが、行を書く前に置き、行を消した後に消す（→ [ADR-0090](../adr/0090-photos-belong-to-track-aggregate.md)）。
  立ち寄りをまとめると、消える立ち寄りを指定した写真は残る立ち寄りへ移る。`PhotosAdded`・`PhotosRemoved` は、原本の同期を積むポリシーが受ける。
- `gps_tracks`・`stops`・`track_photos` を書くのは `TrackRepository.save` だけ（列ごとの書き込みは無い。名前の変更と総移動距離の焼き込みが重なっても、
  どちらも集約を丸ごと読み書きするので Unit of Work のロックで順に行われる）。
- まとめるとき、吸い込まれる立ち寄りで終わった行きたいの履歴は、アプリケーションサービスが場所の集約（`Place.repointFulfillments`）で
  残る立ち寄りへ指し直してから保存する（見直しに任せると、後の回がある履歴が消える → ADR-0065）。
- 立ち寄りの場所を決めるのは場所の確保（`PlaceAllocation`。「場所」の節）。使われなくなった自動の場所は回収のポリシーが片付ける。

### 計画（`Plan`）と計画の下書き（`PlanDraft`）

| 持つもの                                   | テーブル      |
| ------------------------------------------ | ------------- |
| 題名・メモ・日付・日数・状態・完了を聞くか | `plans`       |
| 行（場所の行は場所の id・予定の行は内容）  | `plan_items`  |
| 結び付いた経路（経路の id と結び付き方）   | `plan_tracks` |
| 下書き（別の集約）                         | `plan_drafts` |

| コマンド（例）                                       | 出すイベント                                      |
| ---------------------------------------------------- | ------------------------------------------------- |
| 保存する（中身・結び付き）                           | `PlanSaved`（その保存で状態が変わったら、それも） |
| 経路を結び付ける（記録の開始）・外す（ポリシーから） | `PlanStatusChanged`（状態が変わったときだけ）     |
| 完了・中止・取り消し                                 | `PlanStatusChanged`                               |
| 消す                                                 | `PlanDeleted`                                     |
| 場所の行を付け替える・消す（ポリシーから）           | `PlanSaved`（理由付きの版）                       |

- 版（`plan_versions`）と状態の変化（`plan_status_changes`）は集約の外。投影（`PlanHistoryProjection`）が `PlanSaved`・`PlanStatusChanged` を受けて書き足す。
  保存で状態も変わったら、その変化を `PlanSaved` に入れ、投影が版を書いてから、状態の変化をその版にひも付ける（2 つのイベントの順番に頼らない）。
  中身が前の版と同じなら版は作らない。
- 自動の状態は「結び付いた経路があるか」だけで決まる（ADR-0060）。立ち寄りの変化（`StopsChanged`）では変わらないので、計画は受けない。
  完了・中止は手で付けたもので、自動では変えない。
- **1 つの経路は 1 つの計画にだけ結び付く**（`plan_tracks` の主キーが経路の id）。ほかの計画に付いていた経路を結び付けるときは、
  アプリケーションサービス（`PlanEditUseCase`）が元の計画を読み、外して保存してから、結び付ける計画を保存する（元の計画の状態も求め直す）。
  ポリシーにしないのは、結び付ける計画を保存する時点で元の計画から外れている必要があり、保存の後に走るポリシーでは間に合わないため。
- 新しい計画は `Plan.create` が id を振るので、作って中身を入れてから 1 回で保存する（イベントに計画の id が要るが、保存の前に分かる）。
- 書き込みの中で引く集約をまたぐつながり（経路が結び付いた計画・計画の下書き・今もある経路）は `PlanLinkQueries` で引く。
  画面の読み出し（`PlanQueries`）は記録中の立ち寄りを読むため Unit of Work に依存するので、ポリシーが使うものは分けて DAO だけに依存させる。
- 編集の操作（日を消す・行を移す・ほかの画面での変化を当てる など）は中身（`PlanContent`）の関数で、`PlanContentEdits.kt` に置く。画面の下書きもこの型で持つ。
  行の並べ直しは `PlanArrangement.arrange` の 1 か所で、版・下書きの読み出しもこれを使う（→ [ADR-0094](../adr/0094-writes-take-plan-content-and-place-changes.md)）。
- 下書きは別の集約で、計画の決まりを守らなくてよい（編集の途中の姿を残す）。計画を保存したら、同じ書き込みで下書きを消す。
  計画を消すときも、アプリケーションサービスが下書きを一緒に消す。
- 計画の削除は取り消しの控えを取る。版と状態の変化は計画の CASCADE で消えるので、消す前に読み、`scope.onUndo` で入れ直す。

### 記録（`Recording`）

[ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)・[ADR-0072](../adr/0072-recording-aggregate-persisted-in-recordings-table.md)。
記録中の経路 1 本に 1 つあり、記録を終えると消す。点の列と確定した立ち寄りからは決まらない記録中の状態だけを持つ。

| 持つもの                                                                                   | テーブル     |
| ------------------------------------------------------------------------------------------ | ------------ |
| 検出の到達点・検出の立ち寄り中（期間・重心・確保した場所・見せるか）・手で始めた立ち寄り中 | `recordings` |

| コマンド                                | 出すイベント                                                      |
| --------------------------------------- | ----------------------------------------------------------------- |
| 点を受ける（`recordPoints`）            | `PointsRecorded`・`StopStarted`・`StopEnded`・`StayPlaceReleased` |
| 終える前の点の確定（`recordPoints`）    | `PointsSmoothed`・`StopEnded`・`StayPlaceReleased`                |
| 今ここを立ち寄り（`startStay`）・やめる | `StayPlaceAssigned`・`StayPlaceReleased`                          |
| 立ち寄り中のメモ・到着を直す            | なし                                                              |
| 場所をまとめた（ポリシーから）          | なし                                                              |
| 終える（`finish`）                      | `RecordingFinished`                                               |

- 生の点（`gps_points`）と補正の点（`smoothed_points`）は集約の外の点の列（`RecordedPoints`）。生の点は Unit of Work の前に書く
  （判断が失敗しても点は残り、次のバッチで追いつく）。補正の点は投影が書く（記録中は `PointsRecorded` で書き足し、
  終えるときは `PointsSmoothed` で丸ごと差し替える → ADR-0096）。
- 点を受けるたびに、アプリケーションサービス（`RecordingUseCase`）が Unit of Work の中で集約を読み、生の点を全部補正して渡し、保存する（メモリに持たない）。
- 検出は到達点より後の補正の点だけを見る（→ ADR-0002）。到達点は削除で下げないので、記録中に消した立ち寄りを検出がまた足さない。
- 末尾の滞在（立ち寄り中）を初めて見せるときに `StopStarted` を出し、ポリシーが場所を確保して集約に覚えさせる（1 つの滞在に 1 回 → ADR-0023）。
  立ち寄り中に場所が決まると `StayPlaceAssigned` を出す（名前を後で引くため。`StopStarted` の時点では場所がまだ無い）。
  離れたら `StopEnded` で経路に足す。手で始めた立ち寄り中と重なる検出は保存しない。
- 検出の立ち寄り中を直す（メモ・到着・やめる）と、手で始めた立ち寄り中として引き継ぐ（押した地点は滞在の重心）。
- 終えるのは 1 つの Unit of Work: 全体を補正し直して末尾を確定（`PointsSmoothed`・`StopEnded`）→ `RecordingFinished`（総移動距離・経路を閉じる）→ 集約を消す。イベントの順が ADR-0021 の順。
  計画を完了にするか聞くかは、終える操作の戻り値で画面に渡す（何も書かないため）。
- 記録中の滞在が使っている場所は、まだ立ち寄りの行が無くても使われている（消す・回収するときに `RecordingQueries.heldPlaces` で見る）。

---

## ポリシー（集約をまたぐ決まり）

イベントを受け、同じトランザクションで別の集約を読んで直す。**判断は受け手の集約のメソッドに置き、ポリシーは事実を集めて渡すだけ**にする。

| 出す集約 | イベント                         | ポリシー                                         | 直す集約・書き足すもの |
| -------- | -------------------------------- | ------------------------------------------------ | ---------------------- |
| 記録     | `StopStarted`                    | 立ち寄り中の場所を確保して覚えさせる             | 場所・記録             |
| 記録     | `StopEnded`                      | 経路に立ち寄りを足す（場所が無ければ確保する）   | 経路                   |
| 記録     | `RecordingFinished`              | 総移動距離を焼き込み、経路を閉じる               | 経路                   |
| 記録     | `PointsRecorded`                 | 補正の点を足す（投影）                           | 補正後の点             |
| 記録     | `PointsSmoothed`                 | 補正の点を差し替える（投影）                     | 補正後の点             |
| 経路     | `TrackResmoothed`                | 補正の点を差し替える（投影）                     | 補正後の点             |
| 記録     | `StayPlaceReleased`              | 手放した場所がどこからも使われなければ片付ける   | 場所                   |
| 経路     | `TrackDeleted`                   | 記録中の集約を消す                               | 記録                   |
| 場所     | `PlaceMerged`                    | 記録中の滞在の場所を残る場所へ差し替える         | 記録                   |
| 経路     | `StopsChanged`・`TrackDeleted`   | 変わった場所の行きたいを立ち寄りの事実に合わせる | 場所                   |
| 経路     | `StopsChanged`・`TrackDeleted`   | どこからも使われない自動の場所を回収する         | 場所                   |
| 経路     | `TrackDeleted`                   | 結び付きを外して状態を求め直す                   | 計画                   |
| 場所     | `PlaceMerged`                    | 立ち寄りを残る場所へ付け替える                   | 経路                   |
| 場所     | `PlaceMerged`・`PlaceDeleted`    | 計画の行を付け替える・消す                       | 計画                   |
| 計画     | `PlanSaved`・`PlanStatusChanged` | 版・状態の変化を書き足す（投影）                 | 版・状態の変化         |
| 経路     | `StopsChanged`                   | 立ち寄りが残る、名前を引いていない場所を積む     | アウトボックス         |
| 記録     | `StayPlaceAssigned`              | 立ち寄り中の場所の名前を引いていなければ積む     | アウトボックス         |
| 場所     | `PlaceCreated`                   | 作った場所の地域を積む                           | アウトボックス         |
| 経路     | `PhotosAdded`・`PhotosRemoved`   | 原本を控え、R2 の置き場所を合わせる仕事を積む    | アウトボックス         |

- **輪を作らない**。ポリシーが出したイベントが、また元のポリシーを呼ばないようにする（例: 付け替えで出る `StopsChanged` は行きたいの見直しに進むが、
  場所の回収は `PlaceDeleted` を出しても、消える場所には立ち寄りも計画の行も無いので止まる）。ポリシーを足すときは、この表で流れをたどる。
  輪になったときは、Unit of Work が回す数の上限で例外にして全部戻す。
- **ポリシーは互いの順番に頼らない**。ポリシーは Hilt の `@IntoSet` で登録し（`di/UnitOfWorkModule`）、集合は順番を保証しない。
  判断は「今の事実」（今読んだ集約）で行い、どの順で動いても同じ結果にする。イベントそのものは先入れ先出しで処理する。
- **ポリシーの中でネットワークを呼ばない**（Unit of Work の決まり）。

### 集約をまたぐ外部キー

集約をまたぐ参照の外部キーは、**DB に相手の集約を書き換えさせない**（CASCADE・SET NULL にしない）。相手を直すのはいつもポリシーで、
DB は**コミットのときに参照が守れているかを確かめるだけ**にする（NO ACTION・`deferred = true`）。理由と没案は
[ADR-0070](../adr/0070-unit-of-work-undo-and-cross-aggregate-foreign-keys.md)。

- DB が黙って書き換えないので、ポリシーの表だけで流れが分かり、ポリシーが読む集約も取り消しの控えも、書き換わる前の姿になる。
- ポリシーを書き忘れたら、コミットで外部キーの違反になり全部戻る（宙に浮いた参照が黙って残らない）。
- 確かめるのは COMMIT の直前（`RoomTransactionRunner` が確認を遅らせた外部キーのあるテーブルだけ `PRAGMA foreign_key_check` を引き、
  違反なら例外で ROLLBACK させる）。COMMIT そのものが違反で失敗すると、SQLite はトランザクションを開いたまま残し、
  Android はそれを ROLLBACK せずに接続を返すため（書いた変更が見えたまま残る）。Unit of Work を通らない書き込みは、この確認を通らない。

| 外部キー                                 | 今                  | 直すポリシー（イベント）                                      |
| ---------------------------------------- | ------------------- | ------------------------------------------------------------- |
| `wishlist_fulfillments.stopId` → `stops` | NO ACTION・deferred | 行きたいの見直し（`StopsChanged`・`TrackDeleted`）            |
| `plan_tracks.trackId` → `gps_tracks`     | NO ACTION・deferred | 結び付きを外して求め直す（`TrackDeleted`）                    |
| `plan_drafts.planId` → `plans`           | NO ACTION・deferred | 計画を消すアプリケーションサービスが下書きも消す              |
| `plan_items.placeId` → `places`          | NO ACTION・deferred | 計画の行を付け替える・消す（`PlaceMerged`・`PlaceDeleted`）   |
| `stops.placeId` → `places`               | NO ACTION・deferred | 立ち寄りを付け替える（`PlaceMerged`）                         |
| `recordings.trackId` → `gps_tracks`      | NO ACTION・deferred | 記録中の集約を消す（`TrackDeleted`）                          |
| `recordings.*PlaceId` → `places`         | NO ACTION・deferred | 記録中の滞在の場所を差し替える（`PlaceMerged`）。消すのは断る |

集約の中の外部キー（`stops.trackId`・`wishlist.placeId`・`plan_items.planId` など）と、書き足すだけの記録
（`gps_points`・`smoothed_points`・`plan_versions`・`plan_status_changes`）の CASCADE は今のまま。

### 後で処理するイベント（アウトボックス）

[ADR-0074](../adr/0074-place-resolution-outbox.md)。ネットワークが要るもの。ポリシーが `scope.defer` で積み、Unit of Work がトランザクションの中で
アウトボックスの表（`outbox_events`）に書く。WorkManager が通信のあるときに古い順に処理する（場所は `OutboxWorker` → `OutboxProcessor`、写真の原本は通信の条件が違うので `OriginalUploadWorker` → `OriginalSync`）。

| イベント（`domain/place`） | 積むとき                                                                                                                       | 処理（アプリケーションサービス）                    |
| -------------------------- | ------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------- |
| `ResolvePlaceName`         | 立ち寄り・立ち寄り中に使われた場所の名前をまだ引いていない／地図のアイコンで選んだ施設をまだ確かめていない（場所の確保が積む） | 名前の解決（Places・`ResolvePlaceNameUseCase`）     |
| `ResolvePlaceRegion`       | 場所を作った（`PlaceCreated`）                                                                                                 | 地域の解決（Geocoder・`ResolvePlaceRegionUseCase`） |

| イベント（`domain/photo`） | 積むとき                                   | 処理（`OriginalSync`）                                                                                                              |
| -------------------------- | ------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------- |
| `SyncOriginal`             | 写真を足した・外した（経路を消したを含む） | 使う写真があれば R2 の `originals/` に置き、無ければ `trash/` に移す（[ADR-0091](../adr/0091-originals-ledger-and-outbox-sync.md)） |

- **引くのは Unit of Work の外**。結果だけを Unit of Work で書き、同じトランザクションでイベントを消す。書くときに場所を読み直し、消えていれば何もしない・もう引いてあれば書かない。
  名前で同じ施設を別の場所が持っていたら、中身の無い場所はまとめ、そうでなければ分かったことだけ覚える（ADR-0037）。
- **引けなかったものはイベントを残し**、仕事を再試行にする。地域は続けて 3 件失敗したら、その回は地域を引かない。
- **「引いたか」の正は集約の状態**（名前は解決の記録、地域は引いた時刻）。アウトボックスは控えで、起動のたびに状態と突き合わせて積み直す
  （`RoomOutbox.reconcile`。取り消し・読み込み・前の版から残ったものを拾う）。突き合わせの条件は、積むポリシーと同じにする。
- 同じ種類・相手（場所か原本）は 1 つしか積まない。場所を消すと、その場所のイベントも消える（CASCADE）。
- 手動の「場所を取得」（経路詳細）は、アウトボックスを通らずその場で引き直す（`ResolvePlaceNameUseCase.resolveAgain`）。

---

## 取り消し

削除・まとめるの取り消しは、**Unit of Work が書いた集約の前の姿を控え**、取り消しでそれを保存し直す（`UnitOfWork.runUndoable`・`undo`）。
理由と没案は [ADR-0070](../adr/0070-unit-of-work-undo-and-cross-aggregate-foreign-keys.md)。

- **控えに入るのは、その書き込みで書いた集約の全部**（アプリケーションサービスが書いた分も、ポリシーの中で書いた分も）。
  集約を初めて書く時点の DB の姿（読んだときの写し。読んでいなければ DB から読む）を控える。集約をまたいで DB が書き換える外部キーを置かないので、それが操作の前の姿になる。
  - 新しく作った集約は、取り消しで消す。消した集約は、元の id のまま入れ直す。
  - ポリシーが集約の外に書き足した行（計画の版・状態の変化など）は、ポリシーが `scope.onUndo` で消す手順を控えに足す。
  - 集約でないものを戻すのは、取り消しの外で行う（`scope.afterUndo` で控えに足す。取り消しのトランザクションの後に行う）。
- 控えの集約を別の書き込みが直すと、控えを捨てる。ユーザーが頼んでいない後回しにできる書き込み（アイコンの ID を覚える）は、`scope.isKeptForUndo` を見て控えの集約に書かない。
- **取り消しはポリシーを走らせない**。控えには書いた集約が全部入っているので、まとめて前の姿に保存し直せば、操作の前の姿になる。
- **控えは最新の 1 件だけ**持つ（画面のスナックバーは最新の 1 件しか出さない）。種類（立ち寄り・場所のまとめ・場所の削除・計画の削除）で分けない。
  - 画面には控えの番号（`UndoToken`）を渡す。もっと新しい控えができた後は、古い番号での取り消しは何もしない（違うものを戻さない）。
  - 控えを取らない書き込み（記録中の検出など）が控えの集約を書いたら、控えを捨てる（戻すと、その新しい変更を消してしまう）。
  - 「場所を消す → 計画を消す → 場所の削除を取り消す」はできない。
  - 控えを取った後の書き込みが控えの中の新しい集約を指していて戻せない（外部キーの違反になる）ときは、何も戻さず控えを捨てる（画面は「戻せなかった」と出す）。
- 控えを捨てる判断は Unit of Work を通る書き込みしか見ない。集約の表を書くのは Unit of Work を通る道だけなので、それで足りる
  （Unit of Work を通らずに集約の表を書く道を作ると、その変更を取り消しが前の姿で上書きして消してしまう）。

---

## テスト

- 集約・値オブジェクト・ドメインサービス・ポリシーの判断は、純粋な Kotlin のユニットテストで確かめる。仕様の場面をそのままテストにする
  （[testing.md](testing.md) の「仕様とテストの対応」）。
- 集約の Repository の実装（集約を丸ごと読む・保存する）は、データ層の instrumented test で往復を確かめる。
  保存も本物の `UnitOfWork` を通す（テストのために `UnitOfWork.Access` を作る道は作らない）。
- アプリケーションサービスは、集約の Repository をメモリの偽物にして、イベントからポリシーまでの流れを確かめる。
- Unit of Work そのものは、テスト用の集約・ポリシーで確かめてある（`UnitOfWorkTest`・本物の Room では `UnitOfWorkRoomTest`）。
