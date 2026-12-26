# 0074. 場所の名前・地域の解決は、Unit of Work の中でアウトボックスの表に積み、WorkManager がロックの外で引いて結果だけを書く

- Status: Accepted
- Date: 2026-12-15
- Tags: アーキテクチャ, 場所

関連: DDD と後で処理するイベント [0067](0067-domain-driven-design-with-cqrs-and-events.md)、Unit of Work [0070](0070-unit-of-work-undo-and-cross-aggregate-foreign-keys.md)、
場所の確保 [0073](0073-place-allocation-and-id-before-save.md)、名前を引く費用 [0014](0014-place-naming-cost-policy.md)、地域 [0029](0029-place-region-by-geocoder.md)、
同じ施設の場所 [0025](0025-one-place-per-google-facility.md)・[0037](0037-ask-merge-or-keep-separate-on-same-facility.md)。
今の姿は [designs/domain-model.md](../designs/domain-model.md) の「後で処理するイベント（アウトボックス）」と [designs/database.md](../designs/database.md)。

## Context（背景）

名前（Places）・地域（Geocoder）の解決は、ネットワークが要る。これまでは 3 つの道が別々に引いていた。

- 立ち寄りを足す・直すアプリケーションサービスが、コミットの後（`afterCommit`）に**書き込みのロックを持ったまま**名前を引く（`UnitOfWork.whileHoldingLock`）。
  引いている間、ほかの書き込み（場所の編集・記録の確定）が待たされる。オフラインなら何も残らず、後のキャッチアップに頼る。
- 起動時・通信が戻ったときに、WorkManager のキャッチアップ（`PlaceNameCatchUpWorker`・`PlaceRegionCatchUpWorker`）が状態を全件見て引き直す。
- 地域の書き込みだけ別のアプリケーションサービス（`SavePlaceRegionUseCase`）を通る。

「引くべき場所」を決める決まりが 3 か所に散り、ロックを持ったままネットワークを待ち、プロセスが落ちると「引く」ことが失われていた（キャッチアップが拾うまで）。

## Decision（決定）

- **引くことをイベントにして、集約と同じトランザクションでアウトボックスの表（`outbox_events`）に書く**。
  - ポリシーが `scope.defer(event)` で積む。名前は `RequestPlaceNamePolicy`（`StopsChanged` で立ち寄りが残る場所・記録中に場所が決まった `StayPlaceAssigned`）、
    地域は `RequestPlaceRegionPolicy`（`PlaceCreated`）。どちらも「まだ引いていない」ときだけ積む。
  - Unit of Work は、登録された削除の後・コミットの前に積んだイベントを書き、コミットの後に処理を予約する（`Outbox.schedule`）。
    ロールバックすればイベントも残らない。
  - 表は (種類, 場所) で一意で、同じものは 1 つしか積まない（`INSERT OR IGNORE`）。
- **処理は WorkManager（`OutboxWorker` → `OutboxProcessor`）が古い順に行う**。ネットワークの接続を制約にし、急ぎの仕事として予約する。
  - 1 件ずつ、アプリケーションサービス（`ResolvePlaceNameUseCase`・`ResolvePlaceRegionUseCase`）が **Unit of Work の外で引き**、
    結果だけを Unit of Work で書く。書くときに場所を読み直し、消えていれば何もしない・もう引いてあれば書かない。結果を書くのと同じトランザクションでイベントを消す（`scope.completeDeferred`）。
  - 引けなかった（通信が無い・失敗）ものはイベントを残し、仕事を再試行にする。地域は続けて 3 件失敗したら、その回は地域を引かない（ADR-0029 のとおり）。
    Geocoder が無い端末は再試行しない（次の起動で予約し直す）。
- **「引いたか」の正は集約の状態に置く**。名前は解決の記録（`place_resolutions`）、地域は引いた時刻（`places.regionResolvedAt`）。
  アウトボックスは「まだ引いていないものの控え」で、失っても状態から作り直せる。
- **起動時に状態と突き合わせる**（`RoomOutbox.reconcile`）。まだ引いていない場所を（イベントの決まりと同じ条件で）積み直し、何かあれば予約する。
  取り消しで戻った場所・読み込んだバックアップ・前の版から残った場所・漏れはこれで拾う。前のキャッチアップの仕事は取り消す。
- **外部キーは `places` への CASCADE**。アウトボックスは集約ではないので、ADR-0070 の確認を遅らせた NO ACTION にしない（場所を消せば積んだものも消えてよい）。
- 手動の「場所を取得」（経路詳細）は、その場で引き直す（`ResolvePlaceNameUseCase.resolveAgain`）。これもロックの外で引き、結果だけを書く。
- `UnitOfWork.whileHoldingLock` は消す。ロックを持ったままネットワークを待つ道は無くなる。

## Alternatives（検討した没案）

- **今のまま、コミットの後にロックを持って引く** … → **却下**。ほかの書き込みが待たされる。プロセスが落ちると引くことが失われる。
- **アウトボックスを持たず、キャッチアップ（状態を全件見る）だけにする** … → **却下**。何がいつ引かれるかがイベントで見えず、毎回全件を見る。
  「立ち寄りが始まったらすぐ名前を引く」を表すには、結局どこかで予約が要る。突き合わせは漏れの保険として残す。
- **アウトボックスを正にし、状態に「引いた」を持たない** … → **却下**。取り消し・読み込み・前の版で表と状態がずれたとき、どちらが正しいか決められない。
  バックアップに入っている状態だけで作り直せる方が壊れにくい。
- **イベントをドメインイベントの型のまま JSON で保存する** … → **却下**。今は場所の id だけで足り、型の変更が保存の形を壊す。種類と場所の id の列にする。
- **場所への外部キーを ADR-0070 と同じく確認を遅らせた NO ACTION にし、場所を消すポリシーでイベントも消す** … → **却下**。
  アウトボックスは集約ではなく、消える場所のイベントを残す理由も無い。ポリシーを足すだけ書き忘れの余地が増える。

## Consequences（結果・トレードオフ）

- 名前・地域の解決が、どの書き込みのロックも持たずに動く。オフラインで積んだものは、通信が戻ると WorkManager が処理する。
- 「引くべき場所」の決まりが、ポリシー 2 つと突き合わせの SQL にまとまる。突き合わせの SQL はポリシーと同じ条件を書き写しているので、どちらかを変えたらもう一方も直す
  （ずれると、起動のたびに積み直す・積み漏れる）。
- 記録中の立ち寄りの名前は、立ち寄りが始まってから WorkManager が動くまで（ふつう数秒）遅れて出る。
- DB の版が 1 つ上がる（31）。上げるとき、まだ引いていない場所を積む。
