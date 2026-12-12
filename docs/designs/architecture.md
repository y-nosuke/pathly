# アーキテクチャ設計

Pathly Android の構成方針と、その背景にある設計判断をまとめる。
**「どのパッケージに何があるか」「実装規約」は [CLAUDE.md](../../CLAUDE.md) が持つ**。本書は重複を避け、
**「なぜこの構成にしたか（How の根拠）」**に絞る。具体的なクラス・シグネチャは実コードを正とする。

> 前提: 一人開発・段階的開発（[../roadmap.md](../roadmap.md)）と、学習目標＝Kotlin コルーチンの習得
> （[CLAUDE.md](../../CLAUDE.md)）。要望書に対応する項目がある機能設計とは違い、本書は開発体制側の都合で決まっている。

---

## 採用パターン

**MVVM + Clean Architecture（軽量版）／ Hilt DI ／ Room ／ Coroutines + StateFlow**。

一人開発なので、教科書どおりの重厚な Clean Architecture ではなく、**保守できる範囲に間引いた**構成にしている。
下記「設計判断」がその間引きの記録。

---

## レイヤーと依存の向き

```text
presentation ──▶ domain ◀── data
   (UI/VM)    (interface/UseCase)  (impl/Room/Places/Work)
                    ▲
         service ───┘（Repository と DAO で書き込む）
```

- **presentation（プレゼンテーション）**: Compose 画面 + ViewModel。UI 状態を `StateFlow` で持ち、画面は購読するだけ。
  画面別のパッケージに加え、画面をまたぐ部品を `common/`（`FloatingSheet`・地図描画・確認ダイアログ）と
  `stops/`（立ち寄りの追加・付け替え UI）に置く。
- **domain（ドメイン）**: ドメインモデル、**Repository インターフェース**（設定の `SettingsRepository`・場所の検索の
  `PlaceSearchRepository` も）、複数画面で共有する UseCase。他レイヤーに依存しない中心。
- **data（データ）**: Repository の実装、Room（DAO/Entity/マイグレーション）、Places 連携、設定の保存に加え、
  記録サービスの制御（`tracking/`）・書き出し（`backup/`）・異常終了の記録（`crash/`）とバックグラウンドジョブ（`work/`）。
- **service（サービス）**: バックグラウンド GPS 追跡。UI からは切り離され、Repository と DAO で永続化する。

domain 層は DDD（集約・値オブジェクト・ドメインイベント）で作り込み、書き込みは集約、読み出しはクエリに分ける形に移している
（→ [ADR-0067](../adr/0067-domain-driven-design-with-cqrs-and-events.md)。中の組み方は [domain-model.md](domain-model.md)）。
層の分け方と依存の向きは変わらない。下の設計判断のうち、移し終えたものは domain-model.md の形に置き換わる。

**依存は domain に向く**（presentation も data も domain の抽象に依存し、domain は誰にも依存しない）。
これにより data 層の差し替え（例: 将来のクラウド同期）が presentation に波及しない。

例外として、presentation が data を直接使ってよいのは次の 3 つだけ（→ [ADR-0048](../adr/0048-screens-use-domain-except-device-features.md)）。
どれも Android の都合（サービス・`Uri`・ファイル）にじかに結びつき、差し替える先が考えにくい端末の機能。

- `data/tracking/TrackingController` … 記録サービスの起動・バインドと端末の状態（下の「Service の Android 依存は data 層へ寄せる」）
- `data/backup` … データの書き出し・読み込み（設定画面）
- `data/crash` … 異常終了の記録（設定画面）

ほかに data のものが画面から要るようになったら、まず domain にインターフェースを置き、`di/RepositoryModule` の `@Binds` で実装を差す。

この向き（domain は他の層を import しない・presentation は service を import せず、data は上の 3 つだけ）と、ViewModel に
`@HiltViewModel` を付けることは、ユニットテストの `architecture/ArchitectureTest` が import と注釈で確かめる
（→ [ADR-0071](../adr/0071-architecture-tests-with-konsist.md)）。例外を足すときは、この節とテストの両方を直す。

---

## データフロー

記録・表示の基本形（詳細な手順は [CLAUDE.md](../../CLAUDE.md) の「データフロー」）:

- **表示系**: Room（DAO）→ Repository → ViewModel（`StateFlow`）→ Compose（`collectAsState`）。
- **記録系**: `LocationTrackingService` が GPS 点を取得 → Repository → Room に永続化。
  補正・立ち寄り検出も記録中にこの流れへ相乗りする（[smoothing.md](smoothing.md) / [stops.md](stops.md)）。

UI とサービスの**唯一の合流点が Repository** で、記録中の書き込みと画面のリアクティブ更新がここで噛み合う。

---

## 設計判断（このプロジェクト固有の「なぜ」）

### UseCase は「複数画面で重複したもの」だけ置く

原則は **ViewModel から Repository を直接呼ぶ**。一人開発で画面ごとのロジックが薄く、
全操作に UseCase を用意してもボイラープレートが増えるだけだから。

例外として、**同じ手順が 3 画面に重複した**ものだけ `domain/usecase/` に切り出してある。

- `PlaceEditUseCase` … 場所の登録・近接確認・紐付け・編集の差分適用。記録画面・経路詳細・場所タブに
  同じコードが散らばっており、しかも近接確認の分岐が Composable 側にあってテストできなかった。
- `AddManualStopUseCase` … 手動での立ち寄り追加（近接確認の要否判断を含む）。記録画面と経路詳細で共有。

「層として全部に置く」のではなく「重複とテスト不能を潰すために置く」という基準にしている。
1 画面でしか使わない操作は ViewModel に置いたままでよい。

> この基準は、DDD に移すときにやめる。移した書き込みは、1 画面でしか使わなくても必ずアプリケーションサービス（UseCase）を通す
> （→ [ADR-0067](../adr/0067-domain-driven-design-with-cqrs-and-events.md)・[domain-model.md](domain-model.md) の「書き込みの流れ」）。

### 画面をまたぐ操作は presentation の部品にまとめる

UseCase を呼ぶだけの ViewModel の関数でも、確認待ち・結果の一言・削除の取り消しといった画面の状態を伴うものが
複数の ViewModel にコピーされると、文言や置き場所がずれていく。そうしたものは、持ち主の ViewModel が組み立てて
公開する部品にまとめる。画面ごとの違い（地図に見えている場所の判定・結果の出し先など）は引数で受ける。

- `presentation/places/PlaceEditActions` … 場所の登録（近接確認）・編集・削除と取り消し・まとめる。場所タブ・記録画面・経路詳細。
- `presentation/stops/ManualStopActions` … 立ち寄りを手で足す（近接確認）・付け直す。記録画面と経路詳細。
- `presentation/tracking/TrackOverlaySelection` … 地図に重ねる過去の経路の選び。記録画面と履歴。

画面には部品の実体ではなく、画面が使う操作と状態のインターフェース（`PlaceEditUi`・`ManualStopUi`）を 1 つで渡す。
画面のテストは何もしない既定（`PlaceEditUi.None` など）から必要なものだけ差し替える。
部品を使う UI（場所シート・近くに既存の場所があるときの確認・削除の取り消し・立ち寄りの追加のシート・選び直し）のつなぎ込みも
1 か所にまとめ、各画面はそれを置くだけにする（`PlaceEditHost`・`ManualStopHost`・`StopReassignHost`）。
画面を組み替えても、場所の操作の出し方が画面ごとにずれないようにするため。

引数の多い画面は、まとまりごとに 1 つの引数にする（経路詳細の `TrackStopActions`・`StopReanalysis`・`SameFacilityReview`・
`MapRegisteredPlaces`。`presentation/history/TrackDetailActions.kt`）。画面の中だけの状態が多い画面は、状態を 1 つのクラスに持つ
（経路詳細の `TrackDetailScreenState`）。地図・ボタン列・シート・ダイアログは、まとまりごとの関数やファイルに分ける。

### Repository インターフェースは domain、実装は data

依存を反転させ、domain を技術（Room/Places）から独立させる。テストでは Repository をモックして
ViewModel・UseCase を単体テストできる（[testing.md](./testing.md)）。

### 場所と立ち寄りは 3 つの窓口に分け、ロックと状態は 1 つを共有する

場所と立ち寄りの Repository は、窓口（domain のインターフェース）を 3 つに分けている（→ [ADR-0049](../adr/0049-split-place-repository-by-responsibility.md)）。
呼び出し元は使うものだけを持つ。

- `LiveStopRepository` … 記録中の立ち寄り（`currentStop`・記録中の検出と保存・「今ここを立ち寄り」・立ち寄り中の直し）。
- `StopRepository` … 記録された立ち寄り（一覧・再解析・手動追加・付け替え・直す・まとめる・削除と取り消し）。
- `PlaceRepository` … 場所（登録済みの場所・近くの場所・場所の確保・名前の取得・名前）。場所をまとめる・消すはアプリケーションサービス
  （`MergePlacesUseCase`・`DeletePlaceUseCase`）。

3 つの実装は、data の 2 つの部品を共有する。

- `PlaceStopSession` … **`Mutex` 1 つ**と、メモリ上の状態（記録中の立ち寄り・取り消しの控え）。状態に触るのは必ずこの `Mutex` の下。
- `PlaceOperations` … ロックの中で使う共通の処理（場所の確保・名前解決・同じ施設の自動まとめの呼び出し・記録中の後片付け）。

**1 回の操作が窓口をまたいで状態に触る**（名前解決で同じ施設にまとめると記録中の場所を差し替える など）ので、ロックは分けない。`Mutex` は再入できないので、
**ロックを持ったまま別の窓口の公開メソッドを呼ばない**（`PlaceOperations` を直接呼ぶ）。

DDD に移すと、この 3 つの窓口の書き込みは場所・経路・記録の集約に分かれ、ロックは Unit of Work に移る
（→ [ADR-0068](../adr/0068-aggregates-place-track-plan-recording.md)・[ADR-0069](../adr/0069-recording-aggregate-and-raw-points-as-facts.md)）。
移している間は、Unit of Work（`domain/shared/UnitOfWork`）も同じ `PlaceStopSession.mutex` を `WriteLock` として使い、今の窓口の書き込みと直列化される
（[domain-model.md](domain-model.md) の「Unit of Work」）。

### 編集を溜めて保存する画面は、下書き・保存中・戻りの待ちの形にそろえる

編集を溜めて［保存］で確定する画面（[ui-direction.md](ui-direction.md) の「操作の確定のしかた」の②）は、保存の作りを同じ形にする
（→ [ADR-0066](../adr/0066-edit-screens-save-in-one-transaction-with-saving-phase.md)）。

- **保存は 1 つのトランザクション**。いくつもの書き込みを `TransactionRunner`（domain。実装は Room の `withTransaction`）で包み、
  全部入るか、どれも入らないかにする。途中の姿が Flow で画面に流れない。保存の関数は書き終えるまで待ち、結果を返す。
- **編集中**は下書き（保存していない値）を持つ。**保存中**は押したときの値を見せ続け、［保存］は「保存中…」で押せず、編集も受け付けない。
  **書けたら**下書きを捨て、**書けなかったら**下書きを残す（もう一度保存できる）。
- 保存は ViewModel のスコープで走らせる（シートを閉じても止まらない）。閉じるときに聞いて［保存］を選んだら、書き終えてから閉じる。

| 画面                                                                         | 下書き                                                                                                        | 保存の書き込み                                                                           | 書いた後                                                                                                                                   | ほかで直された値                                                                 |
| ---------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------- |
| 場所の編集（`PlaceEditorState`。場所詳細・マーカーのシート・記録・経路詳細） | 触った項目だけ（Compose の状態。画面を作り直しても残す）                                                      | `PlaceEditUseCase.saveEdits`（名前・メモ・行きたい・訪問済み・紐付け・記録なしで行った） | 押したときの値（`PlaceEdits`）を、保存した値が DB から戻るまで見せる。戻らないまま場所が変わったら（同じ時にほかで直された）待つのをやめる | 触っていない項目は追いかける。保存も触った項目だけを書く（見せていた値と比べる） |
| 経路詳細の名前（`TrackDetailScreenState`）                                   | 名前だけ                                                                                                      | `TrackEditUseCase.rename`（1 つの書き込み）                                              | 決めた名前を、保存した名前が見出しに入るまで見せる                                                                                         | 名前しか無いので、同じ（決めていなければ追いかける）                             |
| 計画の詳細（`PlanEditState`。ViewModel）                                     | 全項目の写し（下書きに残すこともできる → [ADR-0052](../adr/0052-plan-edits-saved-explicitly-with-drafts.md)） | `PlanRepository.savePlan`（中身・版・経路の結び付けと外し・状態の求め直し）              | 保存した中身を読み直して作り直す                                                                                                           | 追わない（場所の名前・座標だけ追いかける）                                       |

### Service の Android 依存は data 層へ寄せる

記録サービスは 2 つに分かれている。

- `service/LocationTrackingService` … フォアグラウンドサービス本体。位置の受信・通知・永続化。
  補正と立ち寄り検出は Repository（`updateSmoothedForTrack` / `updateStopsForTrack`）を通すが、
  トラックと生点の insert は DAO を直接呼ぶ（Repository を挟んでも素通しになるだけのため）。
- `data/tracking/TrackingController` … サービスの起動・停止・バインドと、権限／位置情報 ON-OFF／
  電池の最適化といった**端末側の状態**をまとめて扱うアプリスコープのクラス。

分けたのは、これらを ViewModel が直接持つと (1) Service 参照を抱えて lint の `StaticFieldLeak` が出る、
(2) Android framework 依存で ViewModel のユニットテストがほぼ書けない、という 2 つの実害があったため。
ViewModel は `TrackingController` が公開する Flow と suspend 関数だけを見る。

### 記録の停止は確定を待たせ、待っていることを見せる

停止を受けたら、確定処理（全点の再平滑化・立ち寄り検出）を終えて**から**トラックを閉じる
（`isActive = 0`）。**この順序を守る。** 逆にすると、確定が途中で終わった経路が「きれいに
終わった経路」として履歴に並び、末尾の立ち寄りが欠けていることに気づけない
（→ [ADR-0021](../adr/0021-stop-recording-durably.md)）。

確定にかかる時間は点数にほぼ比例するので、長い経路では数秒かかる。その間は
`LocationTrackingService.isFinalizing` が true になり、画面はローディングで覆って
バックを塞ぐ（`TrackingScreen`）。通知の文言も「記録を保存しています...」に変える。
サービスは確定後すぐ畳まれるため、この状態はバインド越しではなく companion に置いて
画面から途切れずに読めるようにしている。

`ACTION_STOP_TRACKING` を受けた `onStartCommand` は **`START_NOT_STICKY`** を返す。
停止の直後にプロセスが死んだとき、OS がサービスを作り直して `restoreTrackingIfNeeded()` が
記録を再開してしまう（＝止めた記録が復活する）のを止める。記録中の異常終了からの
自己回復（`START_STICKY`）は残す。

### バックグラウンドジョブは WorkManager

「オフラインで記録した立ち寄りの名前解決」のように、**アプリが起動していなくても・通信が戻ってから
一度走ればよい**処理は WorkManager に載せる（`data/work/PlaceNameCatchUpWorker`）。
起動時に自前で叩くと、そのとき圏外なら次の起動まで解決されないため。

ワーカーの組み立てに Hilt を使うので、WorkManager の自動初期化はマニフェストで止め、
`PathlyApplication`（`Configuration.Provider`）が初期化を担う。

### Entity ↔ Domain を変換して分離

Room の Entity（永続化の都合）とドメインモデル（画面・ロジックの都合）を分け、境界で変換する。
DB スキーマの都合が presentation に漏れないようにするため。物理スキーマの詳細は
[model.md](../specs/model.md)（概念）／[database.md](database.md)（テーブル）／[places.md](places.md)・[smoothing.md](smoothing.md)（物理）。

### StateFlow に統一（LiveData 不使用）

コルーチンの学習目標に沿い、非同期・リアクティブは Coroutines + `StateFlow` に寄せる。

### DI は Hilt、手動 DI はしない

`@HiltViewModel` / `@AndroidEntryPoint` と DI モジュール（`di/`）で配線する。
アノテーション処理は KSP（kapt は廃止。理由は [CLAUDE.md](../../CLAUDE.md) のビルド制約）。

---

## 画面遷移

Navigation-Compose（`presentation/navigation/`）でボトムナビ4タブ＋詳細画面を構成する。
「場所」タブはネストグラフでグラフスコープの ViewModel を共有する。画面仕様は [screens.md](../specs/screens.md)。

- **「場所」タブはネストグラフ `places`**（一覧・地図で追加・検索して登録・詳細）。`PlacesViewModel` を
  グラフのバックスタックエントリにスコープして（`hiltViewModel(getBackStackEntry("places"))`）、4 つの画面で共有する。
- **経路詳細 `track_detail/{trackId}` は上に積む。** 場所詳細から経路詳細へ行って戻ると、場所詳細に戻る（一覧まで戻らない）。
- **`TrackingViewModel` は Activity スコープ**で作って NavHost に渡す。ナビのエントリにスコープすると別のインスタンスになり、
  権限の許可の結果が画面に届かない。
- **タブの切り替えは状態を保つ**（`popUpTo(start){ saveState = true }`・`launchSingleTop`・`restoreState`）。
- **遷移アニメーションは付けない**（瞬時に切り替える）。**システムの戻るは標準のまま**（どのタブでも戻る → 記録タブ、記録タブで戻る → 終了）。記録タブで戻るときは `finish()` で画面を閉じる（Android 12 からの既定は画面を裏に回すだけで、開き直すと前の状態が出るため → #312）。閉じたとき（`isFinishing`）は、記録中にサービスが生かしておくアプリ全体のもの（`PlaceListOptionsHub`・`TrackDeletionQueue` の削除待ち）を `MainActivity.onDestroy` で片付ける。
  「直前のタブに戻る」は標準から外れるので採らない（ユーザーと合意）。

---

## 関連ドキュメント

- 実装規約・パッケージツリー・ビルド制約: [CLAUDE.md](../../CLAUDE.md)
- 画面仕様: [screens.md](../specs/screens.md)
- データモデル（概念）: [model.md](../specs/model.md)
- テーブル設計: [database.md](database.md)
- ドメインモデル（集約・値オブジェクト・イベント）: [domain-model.md](domain-model.md)
- 補正・立ち寄り・場所の設計: [smoothing.md](smoothing.md) / [stops.md](stops.md) / [places.md](places.md)
- ログ / テスト / セキュリティ: [logging.md](logging.md) / [testing.md](testing.md) / [security.md](security.md)
