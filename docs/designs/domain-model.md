# ドメインモデルの設計

Pathly の domain 層を、集約・エンティティ・値オブジェクト・ドメインサービス・ドメインイベントでどう組むか。
**決めた理由と没案は ADR にある**（[ADR-0067](../adr/0067-domain-driven-design-with-cqrs-and-events.md)・
[ADR-0068](../adr/0068-aggregates-place-track-plan-recording.md)・[ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)）。
本書は「どこに何を置くか」と「何と何をそろえるか」を書く。決まりそのもの（何が起きるか）は specs が正で、本書には写さない。

> **移している途中**。今のコードの多くは [architecture.md](architecture.md) の前の形（Repository に手順、DAO の SQL に決まり）のまま。
> 本書の形に移す順番は下の「移し方」と、その Issue が持つ。移し終えた部分から、本書が今の姿になる。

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

移した後の姿（まだ無いパッケージを含む）。今のパッケージ構成は [android/README.md](../../android/README.md) が正で、
移し終えたらそちらの図に入れ、ここからは消す。

```text
com/pathly/domain/
├── usecase/      アプリケーションサービス（書き込みの入口）
├── place/        集約ごとに 1 つ: 集約・エンティティ・値オブジェクト・イベント・集約の Repository の interface
├── track/
├── plan/
├── recording/
├── policy/       ポリシー（イベントを受けて別の集約を直す）
├── query/        読み出しの interface と読み出しのモデル
└── shared/       集約をまたぐ値オブジェクト・id の型・イベントの土台
```

読み出しのモデル（`PlaceListItem` など）は集約のパッケージに置かない（集約と取り違えないため）。

### 名付け

集約・値オブジェクトの名前は [glossary.md](../specs/glossary.md) の言葉に合わせる。種類ごとの名付けは次のとおり。

| 種類                     | 名付け                                       | 例                                    |
| ------------------------ | -------------------------------------------- | ------------------------------------- |
| 集約（ルート）           | 概念の名前そのまま                           | `Place`・`Track`・`Plan`・`Recording` |
| 集約の Repository        | `〜Repository`（`load`・`save` だけ）        | `PlaceRepository`                     |
| ドメインイベント         | 過去形                                       | `StopsChanged`・`WishFulfilled`       |
| ポリシー                 | `〜Policy`（何をするかで名付ける）           | `ReconcileWishesPolicy`               |
| アプリケーションサービス | `〜UseCase`（Google の推奨の名前に合わせる） | `EditPlaceUseCase`                    |
| クエリ                   | `〜Queries`（画面の読み出しの interface）    | `PlaceQueries`                        |
| id                       | `〜Id`                                       | `PlaceId`・`StopId`                   |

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
    UC->>Repo: save
    loop 新しいイベントが無くなるまで
      UoW->>Pol: 溜まったイベント（同じトランザクション）
    end
    UoW->>Out: 後で処理するイベントを書く
  end
  UoW-->>UC: コミットし、ロックを放す
  UC-->>VM: 結果（画面に出す一言・取り消しの手がかり）
```

色の付いた範囲が 1 つのロックと 1 つのトランザクション。

- **ViewModel は集約の Repository を呼ばない**。書き込みは必ずアプリケーションサービスを通す。
- **アプリケーションサービスは決まりを持たない**。決まりは集約のメソッドとポリシーとドメインサービスに置く。
  アプリケーションサービスがするのは、読む・呼ぶ・保存する・結果を返すことと、順番（経路を閉じる前に確定する など）だけ。
- **Unit of Work は 1 つのロックと 1 つのトランザクション**（今の `PlaceStopSession.mutex` と `TransactionRunner` を 1 組にしたもの）。
  ロックは再入できないので、Unit of Work の中から別のアプリケーションサービスを呼ばない（ポリシーは Unit of Work の中で直接動く）。
- 画面に返す結果（「まとめました」・紐付けが断られた・取り消しの手がかり）は、イベントではなくアプリケーションサービスの戻り値で返す。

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

集約も Repository も通らない。

- 読み出しのモデルは画面の都合で作ってよく、集約の形にそろえない。表示が変わったら、ここだけ直す。
- 集約から画面の値を組み立てない。集約の Repository に Flow を足さない。

---

## 値オブジェクト

素の `String`・`Double`・`Long`・`Date` で受け渡している値のうち、決まりを持つものを値オブジェクトにする。
作れた時点で正しい（作るときに決まりを確かめ、だめなら作れない）。

| 値                                   | 決まり（例）                                                         | 今の扱い                                             |
| ------------------------------------ | -------------------------------------------------------------------- | ---------------------------------------------------- |
| id（場所・立ち寄り・経路・計画など） | 種類ごとに別の型（`@JvmInline value class`）。取り違えると型で落ちる | 素の `Long`                                          |
| 座標                                 | 緯度・経度の範囲。距離の計算                                         | `latitude`・`longitude` の 2 つの `Double`、`Geo`    |
| 場所の名前                           | 前後の空白を落とす。空なら名前なし                                   | UseCase と `PlaceEdits.isReflectedIn` に分かれている |
| メモ                                 | 空ならメモなし                                                       | 同上                                                 |
| 行きたいの優先度                     | 3 段                                                                 | `Priority`（そのまま使う）                           |
| 行った日                             | 今日以前。分からないこともある                                       | `UnrecordedVisit`・`Date?`                           |
| 期間（到着・出発）                   | 到着 ≤ 出発                                                          | 2 つの `Date`                                        |
| 施設の紐付け                         | Google の place ID・施設名・住所・業種・施設の座標の組               | `PlaceSearchResult` などに分散                       |
| 地域                                 | 国・都道府県・市区町村の組                                           | `PlaceRegion`                                        |
| 計画の日付・日数                     | 日数は 1 以上。何日目が日付になる                                    | `Plan` の中                                          |
| 着く時刻・滞在                       | 0 時からの分。範囲                                                   | `Int?`                                               |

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
  Plan *-- PlanItem
  Stop ..> Place : placeId
  PlanItem ..> Place : placeId
  WishFulfillment ..> Stop : stopId
  Plan ..> Track : trackId
  PlanDraft ..> Plan : planId
  Recording ..> Track : trackId
```

- 囲みが集約の境界で、`<<AggregateRoot>>` が集約ルート（記録の集約だけは記録中の間メモリにだけある）。`*--` は集約の中にあり、集約と一緒に読み書きするもの。
- 点線の矢印は集約をまたぐ id での参照（ラベルがどの id で指すか）。集約は相手を id でしか持たない。
- 行きたい・訪問済みの印のような値は箱にしない（[specs/model.md](../specs/model.md) と同じく、場所が持つもの）。

### 場所（`Place`）

| 持つもの                                                                 | テーブル                             |
| ------------------------------------------------------------------------ | ------------------------------------ |
| 名前・メモ・アンカー座標・由来・地域                                     | `places`                             |
| 施設の紐付けと解決の状態（同じ施設の相手・別の場所として残すと決めたか） | `google_places`・`place_resolutions` |
| 行きたいの状態（行きたい：優先度・入れた日時／行きたいでない）           | `wishlist`                           |
| 手動の訪問済みの印                                                       | `visited_places`                     |
| 行きたいの履歴（回ごと。立ち寄りで終わった／記録なしで行った）           | `wishlist_fulfillments`              |

| コマンド（例）                           | 出すイベント                    |
| ---------------------------------------- | ------------------------------- |
| 名前・メモを直す                         | `PlaceEdited`                   |
| 行きたいに入れる・外す・優先度を変える   | `WishChanged`                   |
| 記録なしで行った                         | `WishFulfilled`                 |
| 立ち寄りの事実に合わせる（ポリシーから） | `WishFulfilled`・`WishRestored` |
| 施設に紐付ける                           | `PlaceLinked`                   |
| まとめる（相手に吸い込まれる）           | `PlaceMerged`                   |
| 消す                                     | `PlaceDeleted`                  |

- 「立ち寄りの事実」は、その場所の立ち寄りの id と到着時刻の一覧。集約は経路を知らず、ポリシーから引数で受け取る。
- 手動の訪問済みの印を付け外しできるのは、立ち寄りが無いときだけ。これも「立ち寄りの事実」で決める。

### 経路（`Track`）

| 持つもの                                     | テーブル     |
| -------------------------------------------- | ------------ |
| 名前・お気に入り・期間・総移動距離・記録中か | `gps_tracks` |
| 立ち寄り（場所は id で指す・期間・メモ）     | `stops`      |

| コマンド（例）                                           | 出すイベント                        |
| -------------------------------------------------------- | ----------------------------------- |
| 立ち寄りを足す・消す・まとめる・付け替える・期間を変える | `StopsChanged`（変わった場所の id） |
| 名前を変える・お気に入り                                 | `TrackEdited`                       |
| 確定する（記録の終わり）                                 | `TrackFinalized`                    |
| 経路を消す                                               | `TrackDeleted`                      |

- `StopsChanged` には、前に指していた場所と今指す場所の両方を入れる（付け替えで、前の場所の行きたいも戻りうる → ADR-0065）。

### 計画（`Plan`）と計画の下書き（`PlanDraft`）

| 持つもの                                   | テーブル      |
| ------------------------------------------ | ------------- |
| 題名・メモ・日付・日数・状態・完了を聞くか | `plans`       |
| 行（場所の行は場所の id・予定の行は内容）  | `plan_items`  |
| 結び付いた経路（経路の id と結び付き方）   | `plan_tracks` |
| 下書き（別の集約）                         | `plan_drafts` |

| コマンド（例）                             | 出すイベント                |
| ------------------------------------------ | --------------------------- |
| 保存する（中身・結び付き）                 | `PlanSaved`（版を書く）     |
| 完了・中止・取り消し                       | `PlanStatusChanged`         |
| 状態を求め直す（ポリシーから）             | `PlanStatusChanged`         |
| 場所の行を付け替える・消す（ポリシーから） | `PlanSaved`（理由付きの版） |

- 版（`plan_versions`）と状態の変化（`plan_status_changes`）は集約の外。`PlanSaved`・`PlanStatusChanged` を受けて書き足す。

### 記録（`Recording`）

[ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)。記録中の間だけメモリにあり、点の列と確定した立ち寄りから作り直せる。

| コマンド                       | 出すイベント                                 |
| ------------------------------ | -------------------------------------------- |
| 点を受ける                     | `PointsRecorded`・`StopStarted`・`StopEnded` |
| 今ここを立ち寄り・直す・やめる | `StopStarted`・`StopEnded`                   |
| 終える                         | `RecordingFinished`                          |

---

## ポリシー（集約をまたぐ決まり）

イベントを受け、同じトランザクションで別の集約を読んで直す。**判断は受け手の集約のメソッドに置き、ポリシーは事実を集めて渡すだけ**にする。

| 出す集約 | イベント                         | ポリシー                                         | 直す集約・書き足すもの |
| -------- | -------------------------------- | ------------------------------------------------ | ---------------------- |
| 記録     | `StopStarted`                    | 場所を確保する                                   | 場所                   |
| 記録     | `StopEnded`                      | 経路に立ち寄りを足す                             | 経路                   |
| 記録     | `RecordingFinished`              | 補正を確定し、総移動距離を焼き込み、経路を閉じる | 経路                   |
| 記録     | `PointsRecorded`                 | 補正の点を足す（投影）                           | 補正後の点             |
| 経路     | `StopsChanged`                   | 変わった場所の行きたいを立ち寄りの事実に合わせる | 場所                   |
| 経路     | `StopsChanged`・`TrackDeleted`   | どこからも使われない自動の場所を回収する         | 場所                   |
| 経路     | `StopsChanged`・`TrackDeleted`   | 結び付いた計画の状態を求め直す                   | 計画                   |
| 場所     | `PlaceMerged`                    | 立ち寄りを残る場所へ付け替える                   | 経路                   |
| 場所     | `PlaceMerged`・`PlaceDeleted`    | 計画の行を付け替える・消す                       | 計画                   |
| 計画     | `PlanSaved`・`PlanStatusChanged` | 版・状態の変化を書き足す                         | 版・状態の変化         |

- **輪を作らない**。ポリシーが出したイベントが、また元のポリシーを呼ばないようにする（例: 付け替えで出る `StopsChanged` は行きたいの見直しに進むが、
  場所の回収は `PlaceDeleted` を出しても、消える場所には立ち寄りも計画の行も無いので止まる）。ポリシーを足すときは、この表で流れをたどる。

### 後で処理するイベント（アウトボックス）

ネットワークや端末の重い処理が要るもの。トランザクションの中でアウトボックスの表に書き、WorkManager が後で処理する。
処理の結果は、またアプリケーションサービスを通して集約に書く。

| イベント                                     | 処理                       |
| -------------------------------------------- | -------------------------- |
| 名前の無い場所ができた（`StopStarted` など） | 場所の名前の解決（Places） |
| 地域の無い場所ができた                       | 地域の解決（Geocoder）     |

---

## 取り消し

削除・まとめるの取り消しは、アプリケーションサービスが**触った集約の前の姿を控え**、取り消しでそれを保存し直す。
集約をまたぐ操作（場所をまとめる → 経路・計画も変わる）は、触った集約の控えを全部まとめて 1 つの控えにする。
控えは 1 件だけ持つ（画面のスナックバーは最新の 1 件しか出さない）。

---

## テスト

- 集約・値オブジェクト・ドメインサービス・ポリシーの判断は、純粋な Kotlin のユニットテストで確かめる。仕様の場面をそのままテストにする
  （[testing.md](testing.md) の「仕様とテストの対応」）。
- 集約の Repository の実装（集約を丸ごと読む・保存する）は、データ層の instrumented test で往復を確かめる。
- アプリケーションサービスは、集約の Repository をメモリの偽物にして、イベントからポリシーまでの流れを確かめる。

---

## 移し方

1 段ごとに動く状態を保つ。新しい作りに移した書き込みは、前の Repository のメソッドを消す（新旧で同じ表を別々に書き続けない）。
移し終えた段は、ここから消す（終わった作業の記録は残さない）。

1. **土台**: id の型・値オブジェクト・ドメインイベントとポリシーの枠・Unit of Work。今の書き込みは変えない。
2. **場所の集約**: 行きたい・訪問済み・履歴の決まりを `Place` に移す。場所の編集（`PlaceEditUseCase`）をアプリケーションサービスにする。
   行きたいの見直しは、SQL（`WishlistFulfillmentDao.reconcileWithStops`）から `Place` のメソッドとポリシーに移す。
3. **経路の集約**: 立ち寄りの書き込み（`StopRepository`）を `Track` に移し、`StopsChanged` を出す。手で呼んでいる `reconcileWishes()` を消す。
   取り消しを控えの形にする。
4. **計画の集約**: 計画の保存・状態・下書きを `Plan`・`PlanDraft` に移す。状態の求め直しをポリシーにする。
5. **場所をまとめる・消す**: 集約をまたぐ操作をポリシーで組み直す（`PlaceMergeDao` の手順を移す）。
6. **記録の集約**: `PlaceStopSession` の記録中の状態を `Recording` に移す。
7. **アウトボックス**: 名前・地域の解決をイベントにする（DB を変える）。

Issue は [Project](https://github.com/users/y-nosuke/projects/3) の並び順で追う。
