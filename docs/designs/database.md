# テーブル設計

Room（SQLite）のテーブルと、その関係・削除の作り・索引。**概念（何があり、どうつながり、どんな決まりがあるか）は
[specs/model.md](../specs/model.md)** が正で、本書はそれをどのテーブルで持つかを書く。
**列の一覧と型・制約は Room エンティティ（`android/app/src/main/java/com/pathly/data/local/entity/`）と `schemas/*.json` が正**で、本書には写さない
（行の有無・値の意味・なぜその形か だけを書く）。集約との対応は [domain-model.md](domain-model.md)。

## ER 図（テーブルの関係）

> `gps_points` は端末が返す付随情報（各種精度・MSL 高度・provider など）を**取れるだけ全部**持つ。

```mermaid
erDiagram
  gps_tracks ||--o{ gps_points : "記録"
  gps_tracks ||--o{ smoothed_points : "補正結果"
  gps_tracks ||--o{ stops : "立ち寄り"
  gps_tracks ||--o{ track_photos : "写真の情報"
  gps_tracks ||--o| recordings : "記録中の状態"
  places |o--o{ recordings : "立ち寄り中の場所"
  places ||--o{ stops : "訪問先"
  places ||--o| place_resolutions : "問い合わせログ"
  places ||--o{ outbox_events : "後で引く"
  places ||--o| google_places : "Google由来データ"
  places ||--o{ google_map_pois : "地図のアイコンの ID"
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
```

## テーブルの役割

| エンティティ                | 役割                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             | 主な関連                                                |
| --------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------- |
| **gps_tracks**              | お出掛け 1 回分の記録セッション。名前・お気に入り・確定時に焼き込む総移動距離を持つ                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              | gps_points / smoothed_points / stops を従える           |
| **track_photos**            | 経路の写真の情報。画像は DB の外のファイル（id が名前）で、書き出しには入らない（→ [ADR-0088](../adr/0088-photos-added-by-choice-and-kept-outside-database.md)）。経路と中身のハッシュで一意（同じ原本を二度足さない）。撮った場所（`latitude`・`longitude`）は原本の Exif から読み、無ければ両方 null。原本を送ったかと送った先の名前は `originals` が持つ。指定した立ち寄り（`stopId`）には外部キーを張らず、無い立ち寄りは指定なしと読む。撮影日時（`takenAt`）は分からなければ null で、置いた区画（`area`）・順番（`position`）を持つ（→ [ADR-0092](../adr/0092-undated-photos-remember-chosen-place.md)）                                                                  | gps_tracks に属す                                       |
| **gps_points**              | 原 GPS 座標（無改変で保持）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | gps_tracks に属す                                       |
| **smoothed_points**         | 補正（スムージング）後の点列。原データと併存                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | gps_tracks に属す／sourcePointId で生点を辿れる         |
| **places**                  | 場所そのもの（自分の名前・メモ・同定用のアンカー座標）。由来（`source`）で自動回収の対象を分ける。地域（国・都道府県・市区町村）はアンカーから Geocoder で引いて後から書き足す（`regionResolvedAt` が null＝まだ。→ [ADR-0029](../adr/0029-place-region-by-geocoder.md)・[ADR-0030](../adr/0030-overseas-region-by-country-and-city.md)）                                                                                                                                                                                                                                                                                                                                        | stops から参照される                                    |
| **stops**                   | 立ち寄り（訪問）。places と gps_tracks を結ぶ                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    | 経路削除で消える（場所は残す）／訪問メモ `note` を持つ  |
| **recordings**              | 記録中の集約の状態（経路 1 本に 1 行・記録を終えると消す）。検出の到達点・検出の立ち寄り中（期間・重心・確保した場所・見せるか）・手で始めた立ち寄り中（場所・到着・押した地点・メモ・やめたか など）→ [ADR-0072](../adr/0072-recording-aggregate-persisted-in-recordings-table.md)                                                                                                                                                                                                                                                                                                                                                                                              | gps_tracks に属す（記録中だけ）／立ち寄り中の場所を指す |
| **place_resolutions**       | Google 問い合わせログ（行の有無＝問い合わせ済みか）。同じ施設を既に別の場所が持っていたら、その施設の ID（`sameFacilityGooglePlaceId`）と、別の場所として残すと決めたか（`keptSeparate`）も持つ（→ [ADR-0037](../adr/0037-ask-merge-or-keep-separate-on-same-facility.md)）                                                                                                                                                                                                                                                                                                                                                                                                      | places に 1:0..1                                        |
| **outbox_events**           | 後で処理するイベント（アウトボックス）。まだ引いていない場所の名前・地域の解決を、種類と場所の id で 1 行ずつ積む（(種類, 場所) で一意）。処理が済んだら消す。「引いたか」の正は `place_resolutions`・`places.regionResolvedAt` で、この表は控え → [ADR-0074](../adr/0074-place-resolution-outbox.md)                                                                                                                                                                                                                                                                                                                                                                            | places を指す（消すと消える）                           |
| **google_places**           | Google 由来データ（place ID・名前・住所・カテゴリ・施設の座標）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | places に 1:0..1（行＝該当 POI あり）                   |
| **google_map_pois**         | 地図の施設のアイコンの ID（Places API の ID とは別のもの）と、それが指す場所・アイコンに出ていた名前。確かめるまでの表示にも使う                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| **google_place_categories** | 業種のマスタ（`code`＝Google の primaryType・表示名）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            | google_places から参照される（多対 1）                  |
| **wishlist**                | 行きたい場所（優先度のみ。メモは places.note）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   | places に 1:0..1                                        |
| **visited_places**          | 手動で「訪問済み」にした印（行の存在＝訪問済み・`markedAt`＝印を付けた日時）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | places に 1:0..1                                        |
| **wishlist_fulfillments**   | 行きたいの履歴。行きたいに入れて実際に行った 1 回ぶん（`wishedAt`＝入れた日時・`fulfilledAt`＝行った立ち寄りの到着。記録なしで終えたなら選んだ日で、分からなければ null・v26）。`source`＝立ち寄りで終わった（`STOP`）か記録なしで行った（`UNRECORDED`）、`stopId`＝終わらせた立ち寄り（v26）。件数が「行きたいで行った回数」                                                                                                                                                                                                                                                                                                                                                    | places に 1:0..N                                        |
| **plans**                   | 計画（→ [specs/plans.md](../specs/plans.md)・[ADR-0050](../adr/0050-plans-as-ordered-items-with-optional-dates.md)）。`startDate` は開始日（エポック日。null＝日付なし）、`dayCount` は 1 以上（1＝日帰り）。`status` は状態（`PLANNING`・`TRAVELING`・`DONE`・`CANCELLED`。完了・中止はどれも手で付けたもの）、`statusChangedAt` は実際に変わった時刻（→ [ADR-0054](../adr/0054-plan-status-and-version-history.md)・[ADR-0060](../adr/0060-plans-are-completed-by-hand-when-asked.md)）。保存では変えず、結び付いた経路が変わる所で求め直す。`completionPromptOff` は「完了にしますか？」をもう聞かないか（→ [specs/plans.md](../specs/plans.md) の「完了にするか聞く」・v25） | plan_items を従える                                     |
| **plan_items**              | 計画の行。`placeId` があれば場所の行、null なら予定の行（内容は `title`）。`dayIndex`（何日目）と `position`（日の中の順）で並ぶ。`plannedTime`（着く時刻・0 時からの分）・`stayMinutes`（滞在の目安）は任意                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | plans に属す／places を参照する                         |
| **plan_drafts**             | 計画の下書き（保存していない編集の途中）。`planId` は保存済みの計画（null＝一度も保存していない）で、計画ごとに 1 つ（UNIQUE）。中身は計画と行の JSON（行は場所を id で指す）                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    | plans に 0..1（計画の削除で消える）                     |
| **plan_tracks**             | 計画に結び付いた経路（計画:経路 ＝ 1:多。主キーは経路）。`source` は結び付き方（`START`＝記録の開始で選んだ・`MANUAL`＝手で → [ADR-0050](../adr/0050-plans-as-ordered-items-with-optional-dates.md)）。「行った」は保存せず、結び付いた経路の stops から求める                                                                                                                                                                                                                                                                                                                                                                                                                   | plans と gps_tracks を結ぶ（どちらの削除でも消える）    |
| **plan_versions**           | 計画の版。「保存」のたびに中身を丸ごと残す（`reason` が null）。場所を手で消した・まとめたことで中身が変わったときは理由付き（`PLACE_DELETED`・`PLACE_MERGED`）。`json` は名前・メモ・日付・日数・行で、行の場所は id とその時の名前・座標も写す。中身が前の版と同じなら作らない。上限なし                                                                                                                                                                                                                                                                                                                                                                                       | plans に属す（計画の削除で消える）                      |
| **plan_status_changes**     | 計画の状態の変化（手の完了・中止・取り消しと自動の変化）。`reason` は理由（`MANUAL`・`UNDO`・`LINKED`・`UNLINKED`・`TRACK_DELETED`・`RECORDING_STOPPED`・`DATES_CHANGED`・`DAY_PASSED` など）、`changedAt` は実際に変わった時刻。保存で状態も変わったときだけ `versionId` でその版にひも付ける                                                                                                                                                                                                                                                                                                                                                                                   | plans に属す／plan_versions を参照（版の削除で null）   |

## 関連と削除の作り

決まりそのもの（何を消すと何が残るか・行きたいがいつ終わるか）は [specs/model.md](../specs/model.md) の「決まり」と、そこから辿る各仕様。ここはそれをどう持つか。

- **CASCADE で消すもの**: `gps_tracks` → `gps_points`・`smoothed_points`・`stops`・`track_photos`（画像のファイルは、経路を消すアプリケーションサービスが消す）。`places` → `place_resolutions`・`google_places`・`google_map_pois`・
  `wishlist`・`visited_places`・`wishlist_fulfillments`・`outbox_events`（アウトボックスは集約でないので、場所と一緒に消えてよい → [ADR-0074](../adr/0074-place-resolution-outbox.md)）。`plans` → `plan_items`・`plan_versions`・`plan_status_changes`・`plan_drafts`。
  `plan_tracks` は `plans` を消すと消える。
- **集約をまたぐ参照は CASCADE にしない**（NO ACTION・確認を遅らせる）: `stops.placeId`・`plan_items.placeId` → `places`、
  `plan_tracks.trackId` → `gps_tracks`、`wishlist_fulfillments.stopId` → `stops`、`plan_drafts.planId` → `plans`、
  `recordings.trackId` → `gps_tracks`、`recordings.detectedPlaceId`・`recordings.manualPlaceId` → `places`。
  相手を直すのはアプリのポリシーで、DB はコミットのときに参照が守れているかを確かめるだけ（→ [domain-model.md](domain-model.md) の「集約をまたぐ外部キー」）。
- **CASCADE で消さないもの**: `stops` を消しても `places` は残る（場所は複数の立ち寄りで使う）。使われなくなった場所の回収は DB でなく
  アプリ側で行う（どの `stops` からも参照されず、`wishlist`・`wishlist_fulfillments`・`plan_items`・`recordings` にも無い、検出で作った place）。
- `google_place_categories` は `google_places` より長生きする**マスタ**（NO ACTION）。業種の同一性は `code`（Google の `primaryType`）の
  UNIQUE で持ち、判定は必ず `code` で行う（`displayName` はロケール依存の表示専用）→ [ADR-0017](../adr/0017-normalize-place-category.md)。
- **1 場所に 0..1 のもの**（`wishlist`・`visited_places`・`place_resolutions`・`google_places`）は `placeId` の UNIQUE（または主キー）で持つ。
  `visited_places`・`place_resolutions` は**行の有無に意味がある**（印がある・問い合わせ済み）。
- **Google の施設の ID は 2 種類あり、表を分ける**（→ [ADR-0083](../adr/0083-keep-map-poi-id-apart-from-places-id.md)）。`google_places.googlePlaceId` は Places API が返した ID だけ、
  地図のアイコンの ID は `google_map_pois`（1 場所に 0..n）。`google_places` に**行がある＝API で確かめた施設**。無くて `google_map_pois` だけがあれば、まだ確かめていない施設。
- **座標は 2 か所**（→ [ADR-0023](../adr/0023-place-identity-and-coordinate-anchor.md)）。`places` の座標はアンカー（非 null・同定に使う）、
  `google_places` の座標は施設の代表点（nullable・表示に使う）。表示は `COALESCE(google_places.latitude, places.latitude)`。
  Google 由来（名前・住所・業種・座標）を `google_places` に分け、`places` は自分の名前・メモ・アンカーだけを持つ（→ [ADR-0001](../adr/0001-place-data-separation.md)）。
- `wishlist_fulfillments.stopId` は終わらせた立ち寄りを指す（stop を消す前に、行きたいの見直しのポリシーが履歴を直す）。行きたいに戻すかは、指す stop が無い・ほかの place に移った・
  到着が `wishedAt` より前になったかで判定する（→ [ADR-0065](../adr/0065-restore-wish-when-its-stop-is-lost.md)）。
- `smoothed_points.sourcePointId` は由来の生点への参照（トレース用・任意）。外部キー制約は張らない。
- 取り消し（削除・まとめる）は、Unit of Work が書いた集約の前の姿を控えて、元の id のまま保存し直す（→ [domain-model.md](domain-model.md) の「取り消し」）。

## 索引

- `places(latitude, longitude)` … 同定（同一場所の判定）の近傍検索が全表走査にならないように張る。
  記録中は位置のバッチごとに引かれるため、場所が増えるほど効く。表示座標で絞る近接確認は
  `COALESCE` を挟むためこの索引が効かないが、タップ 1 回に 1 度なので許容している。
- `gps_points(latitude, longitude)` … 記録画面の「この範囲の経路」で、地図の範囲に入る経路を探すときに
  全点を読まないように張る（v17）。緯度の幅だけを索引で引き、経度はその中で見る。
- 親子関係（`trackId` / `placeId` など）の索引は Room が外部キーに対して要求するぶんを持つ。
