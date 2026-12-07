# データモデル

## 概要

Android Room（SQLite）によるローカルデータモデル。GPS 軌跡の記録・補正、立ち寄り・場所の管理を担う。
本書は**概念モデル**（エンティティと関連）を示す。実装は `android/app/src/main/java/com/pathly/data/local/entity/` を参照。

## ER 図（概念モデル）

> 概念モデルのため、監査用の `createdAt` / `updatedAt` は省略している。
> `gps_points` は端末が返す付随情報（各種精度・MSL 高度・provider など）を**取れるだけ全部**持つ。
> 図では代表的なものだけ挙げる。

```mermaid
erDiagram
  gps_tracks ||--o{ gps_points : "記録"
  gps_tracks ||--o{ smoothed_points : "補正結果"
  gps_tracks ||--o{ stops : "立ち寄り"
  places ||--o{ stops : "訪問先"
  places ||--o| place_resolutions : "問い合わせログ"
  places ||--o| google_places : "Google由来データ"
  google_places }o--|| google_place_categories : "業種"
  places ||--o| wishlist : "行きたい"
  places ||--o| visited_places : "訪問済みの印"
  places ||--o{ wishlist_fulfillments : "行きたいの履歴"
  plans ||--o{ plan_items : "行"
  plans |o--o| plan_drafts : "下書き"
  places |o--o{ plan_items : "場所の行"
  plans ||--o{ plan_tracks : "結び付いた経路"
  gps_tracks ||--o| plan_tracks : "結び付いた計画"
  plans ||--o{ plan_versions : "版"
  plans ||--o{ plan_status_changes : "状態の変化"
  plan_versions |o--o{ plan_status_changes : "同じ保存"
  gps_points |o--o{ smoothed_points : "由来(sourcePointId)"

  gps_tracks {
    Long id PK
    Date startTime
    Date endTime
    Boolean isActive
    String name
    Boolean isFavorite
    Double totalDistanceMeters
  }
  gps_points {
    Long id PK
    Long trackId FK
    Double latitude
    Double longitude
    Double altitude
    Float accuracy
    Float speed
    Float bearing
    Date timestamp
    String provider
    Long elapsedRealtimeNanos
    Boolean isMock
    String extrasJson
  }
  smoothed_points {
    Long id PK
    Long trackId FK
    Int seq
    Double latitude
    Double longitude
    Date timestamp
    Long sourcePointId
  }
  places {
    Long id PK
    String name
    Double latitude
    Double longitude
    String note
    String source
    String prefecture
    String city
    Date regionResolvedAt
    String countryCode
  }
  stops {
    Long id PK
    Long placeId FK
    Long trackId FK
    Date arrivalTime
    Date departureTime
    String note
  }
  place_resolutions {
    Long placeId PK
    Date resolvedAt
    String sameFacilityGooglePlaceId
    Boolean keptSeparate
  }
  google_places {
    Long placeId PK
    String googlePlaceId
    String name
    String address
    Long categoryId FK
    Double latitude
    Double longitude
  }
  google_place_categories {
    Long id PK
    String code
    String displayName
  }
  wishlist {
    Long id PK
    Long placeId FK
    Int priority
  }
  visited_places {
    Long id PK
    Long placeId FK
    Date markedAt
  }
  wishlist_fulfillments {
    Long id PK
    Long placeId FK
    Int priority
    Date wishedAt
    Date fulfilledAt "null＝日付が分からない"
    String source "STOP / UNRECORDED"
    Long stopId FK "終わらせた立ち寄り・null 可"
  }
  plans {
    Long id PK
    String title
    String note
    Long startDate
    Int dayCount
    String status
    Date statusChangedAt
    Boolean completionPromptOff
  }
  plan_versions {
    Long id PK
    Long planId FK
    Date createdAt
    String reason
    String json
  }
  plan_status_changes {
    Long id PK
    Long planId FK
    Date changedAt
    String status
    String reason
    Long versionId FK
  }
  plan_drafts {
    Long id PK
    Long planId FK
    String json
    Date updatedAt
  }
  plan_tracks {
    Long trackId PK
    Long planId FK
    String source
  }
  plan_items {
    Long id PK
    Long planId FK
    Int dayIndex
    Int position
    Long placeId FK
    String title
    String note
    Int plannedTime
    Int stayMinutes
  }
```

## エンティティ一覧

| エンティティ                | 役割                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                               | 主な関連                                               |
| --------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------ |
| **gps_tracks**              | お出掛け 1 回分の記録セッション。名前・お気に入り・確定時に焼き込む総移動距離を持つ                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                | gps_points / smoothed_points / stops を従える          |
| **gps_points**              | 原 GPS 座標（無改変で保持）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        | gps_tracks に属す                                      |
| **smoothed_points**         | 補正（スムージング）後の点列。原データと併存                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       | gps_tracks に属す／sourcePointId で生点を辿れる        |
| **places**                  | 場所そのもの（自分の名前・メモ・同定用のアンカー座標）。由来（`source`）で自動回収の対象を分ける。地域（国・都道府県・市区町村）はアンカーから Geocoder で引いて後から書き足す（`regionResolvedAt` が null＝まだ。→ [ADR-0029](../adr/0029-place-region-by-geocoder.md)・[ADR-0030](../adr/0030-overseas-region-by-country-and-city.md)）                                                                                                                                                                                                                                                                                                          | stops から参照される                                   |
| **stops**                   | 立ち寄り（訪問）。places と gps_tracks を結ぶ                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | 経路削除で消える（場所は残す）／訪問メモ `note` を持つ |
| **place_resolutions**       | Google 問い合わせログ（行の有無＝問い合わせ済みか）。同じ施設を既に別の場所が持っていたら、その施設の ID（`sameFacilityGooglePlaceId`）と、別の場所として残すと決めたか（`keptSeparate`）も持つ（→ [ADR-0037](../adr/0037-ask-merge-or-keep-separate-on-same-facility.md)）                                                                                                                                                                                                                                                                                                                                                                        | places に 1:0..1                                       |
| **google_places**           | Google 由来データ（place ID・名前・住所・カテゴリ・施設の座標）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    | places に 1:0..1（行＝該当 POI あり）                  |
| **google_place_categories** | 業種のマスタ（`code`＝Google の primaryType・表示名）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              | google_places から参照される（多対 1）                 |
| **wishlist**                | 行きたい場所（優先度のみ。メモは places.note）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | places に 1:0..1                                       |
| **visited_places**          | 手動で「訪問済み」にした印（行の存在＝訪問済み・`markedAt`＝印を付けた日時）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       | places に 1:0..1                                       |
| **wishlist_fulfillments**   | 行きたいの履歴。行きたいに入れて実際に行った 1 回ぶん（`wishedAt`＝入れた日時・`fulfilledAt`＝行った立ち寄りの到着。記録なしで終えたなら選んだ日で、分からなければ null・v26）。`source`＝立ち寄りで終わった（`STOP`）か記録なしで行った（`UNRECORDED`）、`stopId`＝終わらせた立ち寄り（v26）。件数が「行きたいで行った回数」                                                                                                                                                                                                                                                                                                                      | places に 1:0..N                                       |
| **plans**                   | 計画（→ [plans.md](plans.md)・[ADR-0050](../adr/0050-plans-as-ordered-items-with-optional-dates.md)）。`startDate` は開始日（エポック日。null＝日付なし）、`dayCount` は 1 以上（1＝日帰り）。`status` は状態（`PLANNING`・`TRAVELING`・`DONE`・`CANCELLED`。完了・中止はどれも手で付けたもの）、`statusChangedAt` は実際に変わった時刻（→ [ADR-0054](../adr/0054-plan-status-and-version-history.md)・[ADR-0060](../adr/0060-plans-are-completed-by-hand-when-asked.md)）。保存では変えず、結び付いた経路が変わる所で求め直す。`completionPromptOff` は「完了にしますか？」をもう聞かないか（→ [plans.md](plans.md) の「完了にするか聞く」・v25） | plan_items を従える                                    |
| **plan_items**              | 計画の行。`placeId` があれば場所の行、null なら予定の行（内容は `title`）。`dayIndex`（何日目）と `position`（日の中の順）で並ぶ。`plannedTime`（着く時刻・0 時からの分）・`stayMinutes`（滞在の目安）は任意                                                                                                                                                                                                                                                                                                                                                                                                                                       | plans に属す／places を参照する                        |
| **plan_drafts**             | 計画の下書き（保存していない編集の途中）。`planId` は保存済みの計画（null＝一度も保存していない）で、計画ごとに 1 つ（UNIQUE）。中身は計画と行の JSON（行は場所を id で指す）                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | plans に 0..1（計画の削除で消える）                    |
| **plan_tracks**             | 計画に結び付いた経路（計画:経路 ＝ 1:多。主キーは経路）。`source` は結び付き方（`START`＝記録の開始で選んだ・`MANUAL`＝手で → [ADR-0050](../adr/0050-plans-as-ordered-items-with-optional-dates.md)）。「行った」は保存せず、結び付いた経路の stops から求める                                                                                                                                                                                                                                                                                                                                                                                     | plans と gps_tracks を結ぶ（どちらの削除でも消える）   |
| **plan_versions**           | 計画の版。「保存」のたびに中身を丸ごと残す（`reason` が null）。場所を手で消した・まとめたことで中身が変わったときは理由付き（`PLACE_DELETED`・`PLACE_MERGED`）。`json` は名前・メモ・日付・日数・行で、行の場所は id とその時の名前・座標も写す。中身が前の版と同じなら作らない。上限なし                                                                                                                                                                                                                                                                                                                                                         | plans に属す（計画の削除で消える）                     |
| **plan_status_changes**     | 計画の状態の変化（手の完了・中止・取り消しと自動の変化）。`reason` は理由（`MANUAL`・`UNDO`・`LINKED`・`UNLINKED`・`TRACK_DELETED`・`RECORDING_STOPPED`・`DATES_CHANGED`・`DAY_PASSED` など）、`changedAt` は実際に変わった時刻。保存で状態も変わったときだけ `versionId` でその版にひも付ける                                                                                                                                                                                                                                                                                                                                                     | plans に属す／plan_versions を参照（版の削除で null）  |

### 関連と削除規則（要点）

- `gps_tracks` を削除すると、配下の `gps_points` / `smoothed_points` / `stops` も削除される（CASCADE）。
- `stops` を削除しても概念上は `places` を残す（場所は複数の立ち寄りで再利用されるため）。ただし履歴画面の削除ではアプリ側で**孤立回収**を行い、削除後にどの `stops` からも参照されず `wishlist`・`wishlist_fulfillments`・`plan_items` にも無い place は場所ごと消す。
- **計画で使っている place は自動では消さず、同じ施設と分かっても自動ではまとめない**（自分で計画に入れた場所なので → [ADR-0050](../adr/0050-plans-as-ordered-items-with-optional-dates.md)）。
  手でまとめたら `plan_items` は残す方へ付け替える。place を手で消すと、その place の `plan_items` も消える（CASCADE。取り消しで戻る）。
  `plans` を消すと `plan_items`・`plan_versions`・`plan_status_changes` も消える（CASCADE。取り消しで一緒に戻る）。日数を減らしたら、消える日の行は新しい最後の日の末尾へ移す。
  場所を手で消した・まとめたことで計画の中身が変わったら、`plan_versions` に理由付きの版を足す（その取り消しでは、足した版も消す）。
- `place_resolutions` / `google_places` は `places` に従属し、場所の削除で一緒に消える。
  Google 由来（名前・住所・カテゴリ・座標）は `google_places` に分離し、`places` は自分の名前・メモと
  **同定用のアンカー座標**のみ保持する。
- **座標は 2 か所にあり、役目が違う** → [ADR-0023](../adr/0023-place-identity-and-coordinate-anchor.md)。
  `places` の座標は**アンカー**（非 null・作成時に確定し、以後は自動処理で書き換えない）で**同定に使う**。
  `google_places` の座標は Google が持つ施設の代表点（nullable）で**表示に使う**。
  表示は `COALESCE(google_places.latitude, places.latitude)`。
- `google_place_categories` は `google_places` より長生きする**マスタ**で、場所を消しても残る（NO ACTION）。
  業種の同一性は `code`（Google の `primaryType`）の UNIQUE で担保し、判定は必ず `code` で行う
  （`displayName` はロケール依存の表示専用）→ [ADR-0017](../adr/0017-normalize-place-category.md)。
- `smoothed_points.sourcePointId` は由来の生点への参照（トレース用・任意）。DB 上の外部キー制約は張らない。
- `wishlist` / `visited_places` は `places` に従属し（1 place 1件・placeId は UNIQUE）、place の削除で一緒に消える。ただし place は通常消さない（再利用のため静的に保つ）。
- **行きたいと訪問済みは別の軸**で、片方が他方の前提にならない。行きたいを外しても訪問済みの印は残る → [ADR-0020](../adr/0020-visited-independent-from-wishlist.md)。
  訪問済みの判定は「`stops` がある **or** `visited_places` に印がある」。`markedAt` は**印を付けた日時**で、実際に訪れた日時（`stops.arrivalTime`）ではない。
- **行きたいは行けば終わる。** 入れた後（到着が `wishlist.createdAt` 以降）の `stops` が記録されたら、`wishlist` の行を消して
  `wishlist_fulfillments` に 1 行足す（同じトランザクション）。履歴は 1 place に何行あってもよく、作るだけで書き換えない。
  place の削除で一緒に消える → [ADR-0036](../adr/0036-wishlist-ends-on-visit-and-keeps-history.md)。
- 履歴の行は終わらせた `stops` を指す（`stopId`。stop を消すと NULL）。`source = STOP` の行で、指す stop が消えた・ほかの place へ
  付け替わった・到着が `wishedAt` より前になったら、行を消して `wishlist` に戻す（その place にもう `wishlist` の行があれば消すだけ）→
  [ADR-0065](../adr/0065-restore-wish-when-its-stop-is-lost.md)。
- 記録の無い訪問は、場所の編集の「記録なしで行った」で終える。`fulfilledAt` は選んだ日（分からなければ **NULL**）で、
  立ち寄りの無い場所には `visited_places` の印も付ける（同じトランザクション）→ [ADR-0064](../adr/0064-fulfill-wish-without-record.md)。

### 索引

- `places(latitude, longitude)` … 同定（同一場所の判定）の近傍検索が全表走査にならないように張る。
  記録中は位置のバッチごとに引かれるため、場所が増えるほど効く。表示座標で絞る近接確認は
  `COALESCE` を挟むためこの索引が効かないが、タップ 1 回に 1 度なので許容している。
- `gps_points(latitude, longitude)` … 記録画面の「この範囲の経路」で、地図の範囲に入る経路を探すときに
  全点を読まないように張る（v17）。緯度の幅だけを索引で引き、経度はその中で見る。
- 親子関係（`trackId` / `placeId` など）の索引は Room が外部キーに対して要求するぶんを持つ。

## データに関する方針

- **原データ保持**: 生の GPS（`gps_points`）は無改変で残し、補正結果は `smoothed_points` に併存させる。
  精度の丸めや間引きはしない（あとから補正・再解析するため）。
- **位置情報保護**: 位置情報の削除はユーザーに委ね、自動削除はしない。
- **暗号化**: していない（平文）。端末内で完結し、サーバーへは送らない。
