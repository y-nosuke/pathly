# 場所の設計

**何が起きるかは [../specs/places.md](../specs/places.md) を正とする。**ここには作り方だけ書く。

場所は経路から独立した共有エンティティで、立ち寄り（`stops`）・行きたい（`wishlist`）・訪問済みの印（`visited_places`）が参照する。
テーブルを分けた判断は [ADR-0013](../adr/0013-separate-place-stop-wishlist-tables.md)、
Google 由来データを別テーブルにした判断は [ADR-0001](../adr/0001-place-data-separation.md)。

---

## データモデルの意図

**列の定義は Room エンティティを正とする（テーブルの関係は [database.md](database.md)）。**意図だけ書く。

- **`stops` の外部キーは非対称**。`trackId → gps_tracks` は CASCADE（経路を消せば訪問も消える）だが、
  `placeId → places` は CASCADE にしない。**訪問が消えても場所は残す**。
- **`place_resolutions` は「行の有無」が意味を持つ**ログ。主役は `resolvedAt`（叩いた事実）で、
  結果そのものは `google_places` に入る。
  問い合わせで分かった施設を既に別の場所が持っていたときは、施設情報を付けずにその施設の ID を
  `sameFacilityGooglePlaceId` に残す（相手は施設の ID で `google_places` から引く）。ユーザーが「別の場所として残す」を
  選んだら `keptSeparate`。確認待ち・別のまま残した場所は「未取得」に数えない（→ [ADR-0037](../adr/0037-ask-merge-or-keep-separate-on-same-facility.md)）。
- **場所をまとめる**のは `MergePlacesUseCase`（1 つの Unit of Work）。残る場所の集約が消える場所を吸い込み（`Place.absorb`）、
  立ち寄り・計画の行はポリシーが残る方へ付け替える。記録中の滞在の place はコミットの後に差し替える
  （→ [domain-model.md](domain-model.md) の「場所」「ポリシー」）。
- `wishlist(placeId)` は **UNIQUE**（重複登録の防止と find-or-add に使う）。`places` に従属し CASCADE。
  行がある＝**いま**行きたい。
- **`wishlist_fulfillments` は行きたいの履歴**（行った 1 回ごとに 1 行・作るだけ）。行きたいを終わらせる判断は場所の集約
  （`Place.reconcileWithStops`）が持ち、行きたいの見直しのポリシー（`ReconcileWishesPolicy`）がその場所の立ち寄りの事実を渡して呼ぶ
  （→ [domain-model.md](domain-model.md) の「場所」）。立ち寄りが変わった（`StopsChanged`）・経路を消した（`TrackDeleted`）ときに、
  変わった場所だけを見直す。まず終わらせた立ち寄りを失った履歴を消して行きたいに戻し
  （→ [ADR-0065](../adr/0065-restore-wish-when-its-stop-is-lost.md)）、次に入れた後（到着が入れた日時以降）の立ち寄りがある行きたいを移す。
  手動の訪問済みの印では終わらせない（→ [ADR-0036](../adr/0036-wishlist-ends-on-visit-and-keeps-history.md)）。
  記録の無い訪問は、場所の編集の保存（`PlaceEditUseCase.saveEdits`）で `Place.fulfillWithoutRecord` が履歴へ移し、
  立ち寄りの無い場所なら訪問済みの印も付ける（1 つの Unit of Work → [ADR-0064](../adr/0064-fulfill-wish-without-record.md)）。
- **`visited_places` も「行の有無」が意味を持つ**（行の存在＝手動で訪問済みにした）。付ける＝挿入・外す＝削除だけで
  行を書き換えない。`markedAt` は**印を付けた日時**で、訪れた日時ではない（→ [ADR-0020](../adr/0020-visited-independent-from-wishlist.md)）。
  **行きたいとは独立**なので、行きたいを外しても印は残る。二度付けても最初の日時を残す（挿入は IGNORE）。
- **メモ（`stops.note`）は訪問単位、名前（`places.name`）は場所単位。** 空文字は保存せず null にそろえる。
- **業種は `google_place_categories` に正規化**し、`google_places.categoryId` から参照する
  （→ [ADR-0017](../adr/0017-normalize-place-category.md)）。正は機械可読な `code`（Places の
  `primaryType`＝`cafe`）で、`displayName`（「カフェ」）は表示専用。**判定に表示名を使わない**
  （ロケールで変わる）。行は事前にシードせず、応答で出会った業種だけ都度 upsert して育てる。
- **座標の入れ物も 2 つあり、混ぜない**（名前と同じ形 → [ADR-0023](../adr/0023-place-identity-and-coordinate-anchor.md)）。
  `places` の座標は**アンカー**（非 null・作成時に確定・以後不変）で**同定にだけ**使う。
  `google_places` の座標（nullable。Places が `LOCATION` を返さないことがある）は**表示にだけ**使う。
- 近傍検索が全表走査にならないよう `places(latitude, longitude)` に索引を張る。記録中は位置のバッチごとに
  引かれるため、場所が増えるほど効く。

## ドメインモデル

- `PlaceView`（読み出し・`domain/query`）… 座標＋自分で付けた名前・メモに加え、`google_places` から JOIN した施設名・住所・カテゴリ。
- `PlaceCategory` … 業種。`code`（判定に使う）と `displayName`（表示に使う）の対。業種が取れなければ
  `Place.category` ごと null で、**表示名だけ持つ状態は作らない**。
- `PlaceListItem` … 一覧の 1 行。`PlaceView` ＋ 行きたい登録（あれば）＋ 訪問済みの印（あれば）＋ 立ち寄り件数。
  **行きたい登録が無い場所も同じ型で並ぶ**（`wishlistId` が null）。訪問済みは
  `visitCount > 0 || markedVisitedAt != null` で、行きたいの有無を見ない。

---

## 同定（重複させない）

同定（場所の確保 `PlaceAllocation` → [domain-model.md](domain-model.md) の「場所」）に使う座標は**アンカー**（`places.latitude/longitude`）。行を作る瞬間に決まり、
**自動処理では二度と書き換えない**（→ [ADR-0023](../adr/0023-place-identity-and-coordinate-anchor.md)）。
Google の座標は `google_places` 側に持ち、アンカーには入れない。**同定の鍵を動かさない**のが要点で、
動かすと「自分で作った place を次の確保で見つけられず、無限に増える」。

| 入力                               | 使う手                                                                                                                                                                                                                |
| ---------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `googlePlaceId` が分かる           | 施設の同一性 … `google_places` の `googlePlaceId → placeId` を引く。無ければ新規（自分で選んだ施設は **Google の座標で**、再解析の候補は検出した重心で → [ADR-0006](../adr/0006-place-identity-by-googleplaceid.md)） |
| 座標しか無い                       | 同一場所とみなす距離（30m）の中でいちばん近い既存を再利用（同じ距離なら作った日時の早いもの）                                                                                                                         |
| 近接確認で「新規」・地図の空き地点 | 座標同定をせず必ず新規（場所の登録・立ち寄りを追加で空き地点を指したとき）                                                                                                                                            |

**施設の ID は 2 種類ある**（→ [ADR-0083](../adr/0083-keep-map-poi-id-apart-from-places-id.md)）。地図のアイコンを押したときの ID は、Places API の ID とたいてい違う。
アイコンで選んだ施設（`PickedFacility.OnMap`）は `PickedFacilityResolver` が引き当てる。まず端末の中（`google_map_pois`。同じ ID が API の ID でもあれば
`google_places` も → `loadPlaceKnownBy`）を引き、無ければ
`fetchPlace` して返った ID で `google_places` を引く。見つけた場所にはアイコンの ID を覚えさせ、次からは問い合わせない。
通信できなければアイコンの ID と名前だけを付け、アウトボックスで後から確かめる（`lookupMapPoi`。座標の最寄りでは引かない）。

施設の同一性で既存が見つかったら、**座標は書き換えない**（施設名がまだ分かっていなければ施設情報だけ付ける）。
POI タップで登録済みだったときに座標が動かないのはこのため（→ [ADR-0011](../adr/0011-place-coordinate-source.md)）。

### 自動検出の同定は 2 段

検出は座標しか持っていないので、**アンカーで探す → 解決して ID が分かったら寄せる**の順で同定する。

1. アンカー座標の近傍（30m）に既存があれば再利用する。**DB だけで完結し Places は叩かない。**
2. 無ければ新規作成して 1 回だけ解決し、`googlePlaceId` が判明した時点で**同じ ID を持つ place が
   あればそちらへ統合**する（`stops` の参照を寄せ先へ付け替えてから、作ったばかりの行を消す。
   統合するのは下の条件を満たす place だけなので、付け替える wishlist・wishlist_fulfillments・visited_places は無い）。
   引くのは **`google_places` を upsert する前**。後だと自分自身が当たる。

`googlePlaceId` は「検索前の鍵」ではなく「**解決後の統合キー**」。だから Places の呼び出しは
place 1 件 1 回のままで増えない（→ [ADR-0014](../adr/0014-place-naming-cost-policy.md)）。

**自動統合してよいのは、中身（名前・メモ・行きたい（履歴を含む）・訪問済みの印）が何も無い place だけ。**
由来（`USER`／`DETECTED`）は見ない（→ [ADR-0037](../adr/0037-ask-merge-or-keep-separate-on-same-facility.md)。
以前は `USER` を中身が空でも外していた → [ADR-0025](../adr/0025-one-place-per-google-facility.md)）。
自動命名は半径 50m の最寄りの施設に決めるので（競うときは付けない → adr/0097）**別の場所が同じ施設に解決されることがあり**、
中身のある place を融合すると名前・メモが混ざって分け直せないため。中身が無ければ失うものは無く、
違っていたら立ち寄りの「場所を選び直す」で直せる。寄せる側が `USER` なら寄せ先も `USER` にする。

**寄せられないときは、施設情報を付けずに place を残す。** 同じ施設を 2 つの place に持たせないため。
相手の施設を解決記録に残し（同じ問い合わせは繰り返さない）、まとめるか別のまま残すかをユーザーに選んでもらう
（その場の操作ならダイアログ、裏の名前付けなら「確認待ち」 → ADR-0037）。

滞在中に place を確保するのは**ひとつの滞在につき 1 回**（[stops.md](stops.md)）。

既にできてしまった重複は、**v15 のマイグレーションで同じ条件のまま 1 件にまとめる**
（生き残りは「触られた 1 件」があればそれ、無ければ最も古い行。触られた place が 2 つ以上ある
施設は、どれが正か決められないので何もしない）。子テーブルは **CASCADE に頼らず明示的に消す**
——`PRAGMA foreign_keys` はトランザクション内では黙って無視されるため、外部キーが効いていない
状態で走ると `google_places` / `place_resolutions` が孤児として残る。

**`google_places.googlePlaceId` は UNIQUE**（v16 → [ADR-0025](../adr/0025-one-place-per-google-facility.md)）。
同じ施設を 2 つの place が持つと `getPlaceIdByGoogleId` の答えがブレ、同じ施設への訪問がばらけるため、
DB で作らせない。v16 のマイグレーションは、重複している施設の行を**最も古い 1 件だけ残して**消す
（place と立ち寄りは消さない＝記録は失わない）。

書き込みは `@Upsert`。`@Insert(onConflict = REPLACE)` は使わない——REPLACE は削除してから入れ直すので、
UNIQUE にぶつかった行を**黙って消して**別の place に付け替えてしまう。書く前に
`getPlaceIdByGoogleId` で他の place が持っていないか確かめるのは呼び出し側の責任。

## 由来（source）と自動回収

`places.source`（`DETECTED` / `USER`）を持つ（→ [ADR-0005](../adr/0005-place-source-and-lifecycle.md)）。

- 場所の確保（`PlaceAllocation`）は新規作成時に由来を刻む（記録中の検出・再解析の候補は `DETECTED`、自分で選んだ場所は `USER`）。
- 自分で選んだ場所として既存を再利用するとき、由来が `DETECTED` なら **`USER` に昇格**する（`Place.claimByUser`）
  （ユーザーが触った場所を自動回収から守る。**降格はしない**）。
- 自動回収の対象は `DETECTED` だけ（[stops.md](stops.md)）。

---

## 命名（Places API）

Web API の直叩きではなく **Places SDK for Android（New）** を使う。Android アプリ制限付きの
API キー（地図と共用）を**そのまま安全に**使えるため。

- 初期化は **New API 面を有効にして行う**（`initializeWithNewPlacesApiEnabled`）。旧 `Places.initialize(...)`
  では `searchNearby` が使えない。Cloud 側は「Places API (New)」の有効化＋請求先リンクが前提。
- 呼び出しは **Nearby Search で最も近い 1 件**。半径は立ち寄りの検出半径と揃える。
  リクエストの組み立てとフィールド指定は `data/places/PlacesNameResolver` を正とする。
- **ラッパー 1 か所に閉じ込める。** 呼び出し前に `ConnectivityManager` でオンライン判定し、
  オフラインなら叩かない。**0 件と例外を区別する**のが要点で、0 件＝「叩いたが POI 無し」
  （`resolvedAt` の行を残す）、例外＝「未実施」（行を作らない）。
- 最寄り 1 件は隣の別施設に化けやすいので、**ユーザーが選ぶ場面では候補を複数返す**
  （`searchNearbyCandidates` / `PlaceSearch.nearbyPois`）。自動命名だけが 1 件で妥協している。
- キーワード検索は別系統（`domain/gateway/PlaceSearch`。実装は `data/places/PlacesTextSearcher`）。Autocomplete は**セッショントークン**で
  まとめ、確定した 1 件だけ `fetchPlace` する。取得済みの情報は `knownDetails` として登録時に渡し、
  **Google を引き直さない**。
- **Autocomplete の候補の名前は、日本語以外で出ることがある**（Autocomplete の仕様。アプリでは直さない）。
  - 候補の名前（`primaryText`）は、打った言葉が**当たった言語の名前**のまま返る。端末の言語（`Places` の初期化の言語）が効くのは
    説明（`secondaryText`）などだけ。例: 地域に絞って「東京都」で探すと（記録画面の検索窓の「地域」）、港区が中国語（繁体字）の名前「港區」で返り、説明は「東京都」
    （#254 でエミュレータで確かめた。英語・日本語のどちらを指定しても名前は「港區」のまま）。漢字の地名は日本語と中国語の名前の両方に当たりやすい。
  - 直さない理由: 選んだ後に日本語の名前を引き直すと Place Details の料金の区分が上がり（地域へ移動は名前を引かず候補の文字を使う）、
    しかも一覧の字は直らない。「區」→「区」のような置き換えは、正しく「區」を使う台湾・香港の地名を取り違える。
  - Google マップのアプリで起きないのは、外向けの Autocomplete とは別の仕組みで、名前を使う人の言語で出し直しているためと見ている（確かめようがない）。

### 「一度だけ」の管理

自動命名の対象は `place_resolutions` に**行が無い** place（→ [ADR-0014](../adr/0014-place-naming-cost-policy.md)）。

| 状況               | 記録                        | 自動再取得   | 手動再取得                               |
| ------------------ | --------------------------- | ------------ | ---------------------------------------- |
| POI発見            | 行・ID あり                 | しない       | しない                                   |
| POI無し            | 行・ID null                 | しない       | できる                                   |
| オフライン/失敗    | 行なし                      | する(復帰時) | できる                                   |
| 同じ施設を他が持つ | 行・ID null・相手の施設 ID  | しない       | しない（確認待ち。相手が消えたらできる） |
| 別の場所として残す | 行・ID null・`keptSeparate` | しない       | しない                                   |

名前を引くことは、立ち寄り・立ち寄り中に場所が使われたときにアウトボックスに積み、`data/work/OutboxWorker`（WorkManager・**ネットワーク接続を制約**）が
引く（→ [ADR-0074](../adr/0074-place-resolution-outbox.md)）。いま圏外でも、通信が戻った時点で OS が走らせる。起動のたびに、まだ引いていない place を積み直す。

解決できたら、施設の名前・住所・カテゴリ・**座標**を `google_places` に書く。手動の紐付け
（`linkPlaceToGoogle`）も同じ列を上書きする。**どちらも `places` は触らない**（名前も座標も）。
名前で先にやった分離（→ [ADR-0001](../adr/0001-place-data-separation.md)）を座標にも及ぼしたもので、
ユーザー／観測の値は `places`、Google の値は `google_places` に揃う。

## 表示名の解決

`places.name → google_places.name → google_map_pois.name → 住所 → 座標` のフォールバックを、**すべての読み取りで揃える**。

- 一覧・詳細（`PlaceDao` の射影）に加え、履歴の立ち寄り表示・関連経路一覧（`StopDao` の射影）も
  `google_places` を LEFT JOIN する。住所も同じ JOIN で取る。カテゴリはさらに
  `google_place_categories` を LEFT JOIN して `code` / `displayName` を引く
  （`@Relation` 側は `GooglePlaceWithCategory` が担う）。
- `google_map_pois.name` は、まだ確かめていない施設のアイコンの名前。SQL は `dao/PlaceNameSql.kt` の `GOOGLE_NAME` を使う（`g.name` を直に使わない）。
- 計算は 1 か所（表示名ヘルパ）に集約し、各射影から使う。
- 地図のマーカー用には最小情報だけ返す射影を別に持つ（`observeRegisteredPlaces`・`NamedPlaceRow`）。
  以前は「全 place を読む → 近いものを探す → place ごとに `google_places` を引く」で N+1 になっていた。

## 表示座標の解決

名前と同じく**フォールバックを揃える**。`COALESCE(google_places.latitude, places.latitude)`
（経度も同様）で、施設に紐付いていれば施設の代表点、無ければアンカーに落ちる。
表示は施設の座標を正とする（→ [ADR-0011](../adr/0011-place-coordinate-source.md)）ので、
見え方は座標を分離する前と変わらない。

**同定はアンカー、見た目は表示座標**と役目で使い分ける。地図のピン・マーカー・地図タップの
近接確認（「この近くに登録済みがあります」）は、人が画面で見ている距離の話なので**表示座標**で判定する。
場所の確保の 30m 同定だけがアンカーを見る。

アンカーは「その place の**現在地**」ではなく「**最初にそこで確保した**」という履歴的な値。
別の施設に選び直してもアンカーは元の位置に残るが、ID を持つ place の同定は ID が優先するので影響しない。

## Google マップで開く

Intent で Google アプリ／Web に切り替える（API 呼び出しではない＝課金ゼロ）。
`googlePlaceId` があればその施設のページ、無ければ `geo:` で座標を開く。

---

## 実装マップ

| 要素            | ファイル                                                                                                              |
| --------------- | --------------------------------------------------------------------------------------------------------------------- |
| ドメイン        | `domain/place/`（集約・`Priority.kt`・`PlaceSearchResult.kt`）, `domain/query/`（`PlaceView.kt`・`PlaceListItem.kt`） |
| Entity          | `data/local/entity/PlaceEntity.kt`, `GooglePlaceEntity.kt`, `PlaceResolutionEntity.kt`, `WishlistEntity.kt`           |
| 射影            | `PlaceWithWishlist.kt`, `NamedPlaceRow.kt`, `PlaceVisitRow.kt`                                                        |
| DAO             | `data/local/dao/PlaceDao.kt`, `GooglePlaceDao.kt`, `PlaceResolutionDao.kt`, `WishlistDao.kt`                          |
| Places 呼び出し | `data/places/PlacesNameResolver.kt`（Nearby）, `PlacesTextSearcher.kt`（Autocomplete＋fetchPlace）                    |
| 後で引く        | `domain/usecase/ResolvePlaceNameUseCase.kt`, `data/outbox/`, `data/work/OutboxWorker.kt`                              |
| UseCase         | `domain/usecase/PlaceEditUseCase.kt`（登録・近接確認・紐付け・編集の差分適用を 3 画面で共有）                         |
| 編集の部品      | `presentation/places/PlaceEditActions.kt`（確認待ち・結果の一言・削除の取り消しまで含めて 3 画面で共有）              |
| 編集の UI       | `presentation/places/PlaceEditHost.kt`（`PlaceEditUi`・場所シートと近接確認・削除の取り消しのつなぎ込み）             |
| 読み出し        | `domain/query/PlaceQueries`（場所・行きたい・近くの場所・確認待ち）と `data/repository/RoomPlaceQueries`（ADR-0075）  |
| 画面            | `presentation/places/`（`PlacesScreen` / `PlaceActionSheet` / `PlacesViewModel` / `PlacesState`）                     |
