# 用語集（Glossary）

位置情報の処理で使う用語を、**日本語（議論用）**と**英語（コードの識別子）**で対応させる。
変数名・関数名・テーブル名をブレさせないための共通辞書。

---

## データ（名詞）

位置に関するデータは、段階を追って「点の集まり」から「意味のある場所」へ変換される。
ここは**言葉の定義とコードの名前**だけを書く。それぞれが何を持ち、いくつあり、どうつながるかは [model.md](model.md)。

| 日本語                       | 英語（コード）      | 意味                                                                                                                                                    | 実体                                                                                         |
| ---------------------------- | ------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| 軌跡（経路）                 | track               | 1 回のお出掛けの記録                                                                                                                                    | `GpsTrack` / `Track`（集約） / `gps_tracks`                                                  |
| 生データ（生点）             | raw point           | 端末が記録したそのままの位置。ノイズを含む                                                                                                              | `GpsPoint` / `gps_points`                                                                    |
| 補正後の点列                 | smoothed point(s)   | 生データをならした点。「**どこを通ったか**」。生データから求まる                                                                                        | `SmoothedPoint` / `smoothed_points`（`GpsTrack.smoothedPoints`）                             |
| 検出された滞在               | detected stop       | 補正後の点列で立ち寄りの条件を満たした箇所（[stops.md](stops.md)）。**一時結果・非永続**                                                                | `DetectedStop`                                                                               |
| 場所                         | place               | 自分で名前を付けて扱う 1 か所。経路から独立                                                                                                             | `Place` / `places`                                                                           |
| 施設（Google）               | google place        | 場所に対応する、Google が知っている施設                                                                                                                 | `google_places`（`Place.googleName` など）                                                   |
| 業種                         | category            | 施設の種類（Google の種類）                                                                                                                             | `PlaceCategory` / `google_place_categories`                                                  |
| 立ち寄り（訪問）             | stop                | ある経路で、ある場所に居たこと                                                                                                                          | `Stop` / `stops`                                                                             |
| 訪問済み（未訪問）           | visited             | その場所に行ったことがあるか。立ち寄りがある、または訪問済みの印がある（[places.md](places.md) の「訪問済み」）。「行った・行ってない」と言うときはこれ | `PlaceListItem.isVisited`                                                                    |
| 訪問済みの印                 | visited mark        | 記録が無くても「行ったことがある」と手で付けた印                                                                                                        | `visited_places`                                                                             |
| 行きたい                     | wishlist            | いま行きたい場所（[places.md](places.md) の「行きたい」）                                                                                               | `wishlist`（`isWishlisted`）                                                                 |
| 行きたいで行った（行けた）   | fulfilled wish      | 行きたいだった場所へ行き、行きたいが終わったこと。その履歴と回数。**訪問済みとは別のもの**（訪問済みでも行きたいで行ったとは限らない）                  | `wishlist_fulfillments`（`WishFulfillment`・`fulfilledWishCount`・`WishlistFlag.FULFILLED`） |
| 解決記録（名前の問い合わせ） | resolution (record) | 場所の名前を Google に問い合わせた記録                                                                                                                  | `PlaceResolution` / `place_resolutions`                                                      |
| 計画                         | plan                | これからのお出掛けの予定（[plans.md](plans.md)）                                                                                                        | `Plan` / `Plan`（集約） / `plans`                                                            |
| 計画の行                     | plan item           | 計画に並ぶ 1 行。**場所の行**（場所を指す）か**予定の行**（内容だけ・地図に出ない）                                                                     | `PlanItem` / `plan_items`                                                                    |
| 計画の下書き                 | plan draft          | 保存していない計画の編集の途中                                                                                                                          | `PlanDraft`（集約） / `plan_drafts`                                                          |
| 結び付いた経路               | linked track        | 計画の実績として計画に結び付けた経路                                                                                                                    | `plan_tracks`                                                                                |
| 計画の版                     | plan version        | 保存したときの計画の中身の写し                                                                                                                          | `PlanVersion` / `plan_versions`                                                              |
| 計画の状態の変化             | plan status change  | 計画の状態が変わったこと                                                                                                                                | `PlanStatusChange` / `plan_status_changes`                                                   |
| 天気予報                     | daily forecast      | 計画の日ごと・着く時刻ごとの天気の見込み（[plans.md](plans.md)。保存しない）                                                                            | `DailyForecast`・`HourForecast` / -                                                          |
| 立ち寄りの天気               | stop weather        | 立ち寄りに着いた時刻の天気（[tracks.md](tracks.md)。端末に残す）                                                                                        |
| 写真                         | photo               | お出掛けの間に撮り、経路に足した写真（[photos.md](photos.md)）。端末のギャラリーの**原本**と、アプリが持つ**縮小版**を分けて呼ぶ                        | `Photo` / `track_photos`                                                                     |
| 撮った場所                   | photo location      | 原本の位置情報（Exif）から読んだ座標。地図に写真を出すのに使う（[photos.md](photos.md) の「地図での見え方」）                                           |
| 撮影日時なし                 | undated             | 写真の中に撮影日時がない写真と、置き場所を決めていないそれらを並べる欄（[photos.md](photos.md) の「撮影日時のない写真を移す」）                         | `Photo.takenAt` が null                                                                      |
| 表示する場所                 | photo place         | 撮影日時のない写真を本人が置いた所（開始前・立ち寄りの下・立ち寄りの後の移動中・終了後 など）                                                           | `PhotoPlace`（`PhotoArea` と立ち寄り）                                                       |
| 原本の保存先                 | original storage    | 写真の原本を置く本人の Cloudflare R2 のバケットと、その鍵（[photos.md](photos.md) の「保存先の設定」）                                                  | `OriginalStorageConfig` / `OriginalStorage`                                                  |
| 原本の控え                   | original ledger     | 写真の原本 1 つごとの状態（送信待ち・送信済み）と R2 の名前。同じ中身の写真は 1 つ（[photos.md](photos.md) の「原本」）                                 | `OriginalLedger` / `originals`                                                               |
| 変更の履歴                   | plan history        | 計画の版と状態の変化を合わせた呼び名                                                                                                                    | `PlanHistoryLog`                                                                             |
| 立ち寄りの事実               | visit facts         | ある場所の立ち寄りの一覧。行きたいを「行った」にするか・戻すかを決める材料（[ADR-0068](../adr/0068-aggregates-place-track-plan-recording.md)）          | `VisitFacts`                                                                                 |

データの流れ:

```text
生データ（gps_points・どんな座標を拾ったか）
   ↓ 補正（smoothing）
補正後の点列（smoothed_points・どこを通ったか）
   ↓ 立ち寄り検出（detection）
検出された滞在（DetectedStop・どこに滞在したか／一時結果）
   ↓ 確定（commit）＋場所の同定（find-or-create）
場所・立ち寄り（Place / Stop・永続化）
   ↓ 名前解決（resolve）
施設名（google_places・叩いた記録は place_resolutions）
```

### 名前の2列（混ぜないこと）

| 呼び名               | 実体                 | 誰が入れるか                                    |
| -------------------- | -------------------- | ----------------------------------------------- |
| **自分で付けた名前** | `places.name`        | ユーザーだけ。Google の名前は**絶対に入れない** |
| **Google の名前**    | `google_places.name` | 自動命名・POI タップ・キーワード検索            |

表示名は `places.name` → `google_places.name`（まだ確かめていない施設は `google_map_pois.name`）→ 住所 → 座標 の順にフォールバックする。

### 座標の2つの出どころ（混ぜないこと）

| 呼び名             | 実体                                                 | 使う経路                                        |
| ------------------ | ---------------------------------------------------- | ----------------------------------------------- |
| **施設の座標**     | `PlaceSearchResult.latitude/longitude`（Places API） | 自動命名・Google の施設を選び直す・検索して登録 |
| **アイコンの座標** | `PointOfInterest.latLng`（地図 SDK）                 | 地図の POI タップからの登録                     |

同じ施設でも**値が違うことがある**（敷地のある神社・公園などで数十 m）。正としているのは施設の座標
→ [ADR-0011](../adr/0011-place-coordinate-source.md)。この 2 つを「POI の座標」などと呼び分けずに
議論すると必ず混乱するので、**この 2 語だけを使う**。

---

## 処理（動詞）

| 日本語                         | 英語（コード）              | 意味                                                                                                                                                                                        | 実体                                                                                       |
| ------------------------------ | --------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| **解析**                       | analyze / analysis          | GPSデータから構造を導く**ローカル計算全体**（補正＋立ち寄り検出）。外部通信なし                                                                                                             | 記録中に逐次で実施                                                                         |
| 　└ **補正**（スムージング）   | smooth / smoothing          | 生データ → 補正後の点列                                                                                                                                                                     | `TrackSmoother.smooth`                                                                     |
| 　　└ ジャンプ除外             | remove jumps                | 速度が非現実的な外れ値を除外                                                                                                                                                                | `removeJumps`                                                                              |
| 　　└ 平滑化                   | accuracy-weighted smoothing | 精度重み付き移動平均でならす                                                                                                                                                                | `accuracyWeightedSmooth`                                                                   |
| 　└ **立ち寄り検出**           | detect / detection          | 補正後点列 → DetectedStop                                                                                                                                                                   | `StopDetector.detect`                                                                      |
| **確定**                       | finalize / commit           | 暫定でなくすこと（下記補足）。立ち寄りは DetectedStop を Place+Stop として保存                                                                                                              | `Recording.recordPoints`（`StopEnded`）                                                    |
| 　└ 場所の同定（重複排除）     | find-or-create              | 近くの既存 place（施設が分かれば同じ施設の place）を再利用、無ければ新規作成（[places.md](places.md)）。コードでは「場所の確保」                                                            | `PlaceAllocation`                                                                          |
| **名前解決**                   | resolve / resolution        | Google から場所名を**取得**（外部・オンライン・課金）。**自動**                                                                                                                             | `PlacesNameResolver.resolve`                                                               |
| **命名**（手動）               | rename / edit name          | ユーザーが名前を付け替える                                                                                                                                                                  | `PlaceEditUseCase.rename`                                                                  |
| **メモ**（訪問メモ）           | note / stop note            | ユーザーがその**訪問**にメモを付ける（stop 単位。空で null）                                                                                                                                | `StopEditUseCase.editNote`                                                                 |
| **再解析**（追加提案）         | reanalyze                   | 検出し直して「一覧に無い候補」を挙げ、選択分だけ**追加**する（非破壊・opt-in）                                                                                                              | `DetectMissingStopsUseCase` / `StopEditUseCase.addCandidates`                              |
| **手動追加**（完全手動）       | manual add                  | 検出に頼らず地図で指した地点を立ち寄りとして**追加**する（非破壊）。UI のボタンは「地図で指して足す」と、記録中だけ「今ここを立ち寄り」                                                     | `addManualStop` / `AddManualStopUseCase`                                                   |
| **紐付け**（Google 施設）      | link                        | 既存の場所を、選んだ Google 施設に結びつける（施設情報・座標を採用）                                                                                                                        | `linkPlaceToGoogle`                                                                        |
| **付け替え**（この訪問だけ）   | reassign                    | 誤検知の立ち寄りを、この訪問だけ別の場所へ移す（[ADR-0007](../adr/0007-reassign-stop-this-visit-only.md)）                                                                                  | `StopEditUseCase.reassign` / `Track.reassignStop`                                          |
| **場所を選ぶシート**           | stop place picker           | 「今ここを立ち寄り」・「場所を選び直す」で、登録済みの場所・施設・新しい場所のどれか 1 つを、一覧か地図のタップで選ぶシート（[stops.md](stops.md)）                                         | `StopPlacePickerSheet` / `StopPlacePickerState` / `StopPlaceChoice`                        |
| 　└ このエリアで探す           | search this area            | 場所を選ぶシートの見出しの右のボタン。地図に映っている範囲・地図の中心のまわりで候補を引き直す                                                                                              | `StopPlaceCandidatesUseCase.inArea` / `SearchThisAreaButton`                               |
| **行った**（行きたいを終える） | wish visit                  | 場所の編集の「行った…」で、いまの行きたいを「行きたいで行った」として終える。その場所の立ち寄りを選ぶか、記録なしで行った日を選ぶ（[ADR-0082](../adr/0082-fulfill-wish-at-chosen-stop.md)） | `WishVisit` / `WishVisitDialog`                                                            |
| 　└ 選んで結び付けた立ち寄り   | chosen stop                 | 「行った…」で選んだ、その場所の立ち寄り（入れる前の立ち寄り）。履歴はその立ち寄りを指し、消す・付け替えると行きたいに戻る                                                                   | `Place.fulfillAtChosenStop` / `WishVisit.AtStop` / `WishFulfillmentSource.CHOSEN_STOP`     |
| 　└ 記録なしで行った           | unrecorded visit            | 記録を取っていないときに行った回。行った日は任意（[ADR-0064](../adr/0064-fulfill-wish-without-record.md)）                                                                                  | `Place.fulfillWithoutRecord` / `WishVisit.Unrecorded` / `WishFulfillmentSource.UNRECORDED` |
| 　└ 行きたいに戻す             | undo fulfillment            | 手で終えた（「行った…」の）最後の回を、行きたいの履歴の一覧から取り消し、その回の優先度・入れた日で行きたいに戻す（[ADR-0082](../adr/0082-fulfill-wish-at-chosen-stop.md)）                 | `Place.undoFulfillment` / `WishFulfillmentSource.byHand` / `undoableEntry`                 |

---

## 補足（紛らわしい語の使い分け）

- **命名 vs 名前解決**  
  自動（Google Places）は「**名前解決 resolve**」、手動（ユーザー）は「**命名 rename**」。
  名前解決は既にある施設名を*引いてくる*、命名はユーザーが*付ける*。`place_resolutions`・`resolve` と一貫。

- **メモ（note）vs 命名（name）**  
  **メモは stop（訪問）単位**、**名前は place（場所）単位**。同じ場所でもお出掛けごとに別メモを持てるが、
  名前は place を共有する全訪問で同じ。メモ編集は履歴詳細の「メモ」ボタン、場所詳細の訪問一覧では表示のみ。

- **確定（finalize / commit）**  
  「暫定 → 確定」を指す共通語。
  - 補正: 末尾 `half` 点が確定する（未来の点が来るまで暫定）。
  - 場所（place）: 滞在が判定のしきい値を超えたら先に確定（ライブ表示・名前解決に使う）。
  - 立ち寄り（stop）: 滞在中の最後のクラスタが離れて確定し、保存される（案A）。

- **記録（record）vs 記録中の集約（recording）vs 経路（track）**  
  「記録」は行為（GPS 軌跡を残すこと・フェーズ用語）。その最中だけある判断の単位が**記録中の集約 `Recording`**
  （点を受け、記録中の立ち寄りを決める → [ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)）。
  記録を終えて確定したものが**経路 `Track`**。記録中の立ち寄りを直すのは `Recording`、終わった経路の立ち寄りを直すのは `Track`。
  記録画面の `RecordingControl`（presentation）は、記録の開始・停止・中断からの再開をサービスに伝える画面の部品で、集約ではない。

- **解析と名前解決の関係**  
  解析は**ローカル計算のみ**（補正＋検出）。名前解決は**外部通信**なので解析に含めない。
  解析は記録中に走り、名前解決だけを後から「場所を取得」で再実行できる。

- **再解析 vs 手動追加**  
  どちらも非破壊で立ち寄りを**足す**が、**再解析**は検出器が見つけた候補から選ぶ（＝検出できる立ち寄りの救済）。
  **手動追加**は検出に頼らず地図で指した地点を足す（＝しきい値に満たない等、検出に出ない立ち寄りの救済）。
  どちらも既存の stop を消さない（[ADR-0012](../adr/0012-non-destructive-reanalysis.md)）。

---

## 書き込みの仕組み（ドメイン層）

ドメイン層の作り（[ADR-0067](../adr/0067-domain-driven-design-with-cqrs-and-events.md)）で使う言葉。置き場と流れは [designs/domain-model.md](../designs/domain-model.md)。

| 日本語               | 英語（コード）      | 意味                                                                                                                                                     | 実体                                                                      |
| -------------------- | ------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| 集約                 | aggregate           | 一緒に読み書きし、決まりを守る単位（場所・経路・計画・記録）。ほかの集約は id で指す                                                                     | `AggregateRoot`                                                           |
| 集約の Repository    | aggregate repo      | 集約を丸ごと読む・保存する・消すだけの窓口。Unit of Work を通してしか呼べない                                                                            | `AggregateRepository`                                                     |
| クエリ               | queries             | 画面の読み出しと、アプリケーションサービス・ポリシーの判断の材料を読む窓口。集約は通さない（[ADR-0075](../adr/0075-read-side-queries-and-gateways.md)）  | `〜Queries`（`TrackQueries`・`PlaceQueries` など）                        |
| 通信の窓口           | gateway             | 外（Places・Geocoder・天気）へ問い合わせる窓口。Unit of Work の中・集約・ポリシーでは使わない                                                            | `domain/gateway`（`PlaceSearch`・`PlaceNameLookup`・`WeatherForecasts`）  |
| ドメインイベント     | domain event        | 集約の中で起きたこと（過去形で名付ける）。保存のときにポリシーへ回る                                                                                     | `DomainEvent`                                                             |
| ポリシー             | policy              | イベントを受け、同じトランザクションで別の集約を直す、集約をまたぐ決まり                                                                                 | `Policy`（`〜Policy`）                                                    |
| Unit of Work         | unit of work        | 1 つのロックと 1 つのトランザクションを 1 組にした書き込みの単位。中でイベントをポリシーへ回す                                                           | `UnitOfWork` / `UnitOfWorkScope`                                          |
| 取り消しの控え       | undo record         | 書き込みで書いた集約の前の姿。最新の 1 件だけ持ち、取り消しで戻す。画面は控えの番号を持つ                                                                | `UndoToken`                                                               |
| 座標                 | coordinate          | 緯度・経度の組（範囲の外は作れない）                                                                                                                     | `Coordinate`                                                              |
| 場所の名前           | place name          | 自分で付けた名前（前後の空白を落とし、空なら名前なし）                                                                                                   | `PlaceName`                                                               |
| メモ（値）           | note                | 場所・立ち寄りのメモ（前後の空白を落とし、空ならメモなし）                                                                                               | `Note`                                                                    |
| 期間（滞在）         | stay period         | 立ち寄りの到着〜出発（到着 ≤ 出発）                                                                                                                      | `StayPeriod`                                                              |
| 行った日             | visit date          | 記録なしで行った日（今日以前。分からなければ無し）                                                                                                       | `VisitDate`                                                               |
| 投影                 | projection          | イベントを受け、集約の外の記録（計画の版・状態の変化など）を同じトランザクションで書き足すポリシー                                                       | `PlanHistoryProjection`                                                   |
| 後で処理するイベント | deferred event      | ネットワークが要る処理（場所の名前・地域を引く・写真の原本を R2 に置く）を頼むイベント。ポリシーが積み、処理が済んだら消す                               | `DeferredEvent`・`ResolvePlaceName`・`ResolvePlaceRegion`・`SyncOriginal` |
| アウトボックス       | outbox              | 後で処理するイベントを、集約と同じトランザクションで書く表。WorkManager が通信のあるときに処理する（[ADR-0074](../adr/0074-place-resolution-outbox.md)） | `Outbox`・`outbox_events`                                                 |
| id（種類ごとの型）   | id                  | 場所・立ち寄り・経路・計画・計画の下書きの id。種類ごとに別の型。アプリが作るときに振る UUID（[ADR-0077](../adr/0077-uuid-ids-issued-by-the-app.md)）    | `PlaceId`・`StopId`・`TrackId`・`PlanId`・`PlanDraftId`                   |
| 場所（集約）         | place               | 名前・メモ・地域・施設の紐付け・行きたい・訪問済みの印・行きたいの履歴を一緒に持つ集約                                                                   | `Place`                                                                   |
| 場所の確保           | place allocation    | 立ち寄り・登録の行き先の場所を、既存の場所に寄せるか作ること。場所を作る道はここだけ（[ADR-0073](../adr/0073-place-allocation-and-id-before-save.md)）   | `PlaceAllocation`・`AllocatedPlace`                                       |
| 行きたい（集約の中） | wish                | 場所のいまの行きたい（優先度・入れた日時）。1 つの場所に最大 1 件                                                                                        | `Wish`                                                                    |
| 行きたいの回         | wish fulfillment    | 行きたいで行った 1 回（立ち寄りで終わった／選んだ立ち寄りで終わった／記録なしで行った）                                                                  | `WishFulfillment`                                                         |
| 施設の紐付け         | facility link       | 場所に紐付けた Google の施設（id・名前・住所・業種・座標）                                                                                               | `FacilityLink`                                                            |
| 地図のアイコンの ID  | map poi             | 地図に出ている施設のアイコンの ID。同じ施設でも施設の紐付けの id（Places API の ID）と違うことが多いので、別に持つ                                       | `MapPoi` / `google_map_pois`                                              |
| 選んだ施設           | picked facility     | 画面で選んだ施設。検索・候補から（確かめた ID）か、地図のアイコンから（アイコンの ID）か                                                                 | `PickedFacility`                                                          |
| 施設の解決の記録     | facility resolution | 施設を確かめた日時・同じ施設の相手・別の場所として残すと決めたか                                                                                         | `FacilityResolution`                                                      |
| 立ち寄りの事実       | stop facts          | 場所の立ち寄りの id と到着時刻の一覧。場所の集約が行きたい・訪問済みの判断に使う                                                                         | `PlaceStops`・`StopFact`                                                  |
| 計画（集約）         | plan                | 中身・状態・「完了にしますか？」を聞くか・結び付いた経路を一緒に持つ集約。下書きは別の集約                                                               | `Plan`・`PlanDraft`                                                       |
| 計画の中身           | plan content        | 題名・メモ・日付・日数・行。計画と下書きが持つ                                                                                                           | `PlanContent`                                                             |
| 読み出しの形         | view                | クエリが返す画面向けの形。集約と同じ概念のものは `〜View`（`PlaceView`・`PlanView`・`StopView`・`TrackView`）で、集約とは別の型                          |

---

## フェーズ用語

段階的開発（[roadmap.md](../roadmap.md)）の各フェーズを指す言葉。

| 日本語       | 英語（コード） | 意味                                                                                                                |
| ------------ | -------------- | ------------------------------------------------------------------------------------------------------------------- |
| 記録         | record         | お出掛け中に GPS 軌跡をリアルタイムで残すこと（Phase 1）                                                            |
| **振り返る** | review         | **過去のお出掛けの経路（track）を見ること**。履歴→詳細で軌跡・立ち寄りを確認する行為（Phase 2「事後の振り返り」）。 |
| 計画         | plan           | これからのお出掛けを事前に準備すること（計画のタブ・行きたい場所・Phase 3。[plans.md](plans.md)）                   |
