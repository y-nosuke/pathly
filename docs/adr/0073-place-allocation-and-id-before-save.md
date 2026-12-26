# 0073. 場所を作る道は場所の確保（ドメインサービス）1 つにし、新しい場所の id は保存の前に振って、作ったときに `PlaceCreated` を出す

- Status: Accepted（新しい場所の id の振り方は [0077](0077-uuid-ids-issued-by-the-app.md) が置き換え）
- Date: 2026-12-13
- Tags: アーキテクチャ, 場所

関連: 集約の切り方 [0068](0068-aggregates-place-track-plan-recording.md)、Unit of Work と取り消し [0070](0070-unit-of-work-undo-and-cross-aggregate-foreign-keys.md)、
場所の同定とアンカー [0023](0023-place-identity-and-coordinate-anchor.md)、1 つの施設に 1 つの場所 [0025](0025-one-place-per-google-facility.md)。
今の姿は [designs/domain-model.md](../designs/domain-model.md) の「場所」。

## Context（背景）

場所を作る道（場所の確保: 30m 以内の場所に寄せる・同じ施設の場所に寄せる・無ければ作る）は、場所の集約を通らず、data の部品
（`PlaceOperations`・`RoomStopPlaces`・登録の Repository）が DAO で直接 `places` に入れていた。そのため:

- 作ったことがドメインイベントにならず、名前・地域の解決をアウトボックスに積む（#369）口が無かった。作る道が 6 つに分かれていて、足すたびに積み忘れうる。
- 「今ここを立ち寄り」で場所を新しく作ったかを、作った日時と端末の時計で見分けていた。時計が戻ると「作っていない」になり、やめたときに作った場所が残る。
- 作った場所が Unit of Work の控えに入らず、作る道の決まり（DETECTED を USER に上げる・解決の記録を付ける）が data に散っていた。

集約の id は今、保存のときに DB が振る（`Track`・`Plan` は id を null で作り、保存の後に返った id で読み直す）。作ったことを id 入りのイベントで出すには、
作った時点で id が要る。

## Decision（決定）

- **場所を作るのは、ドメインサービスの場所の確保（`PlaceAllocation`）だけにする**。寄せ先は、施設が分かっていれば施設の同一性で、必ず新しくと言われたら寄せず、
  それ以外は 30m 以内（id の小さいもの）で探す（`PlaceAllocationQueries`。どれも 1 回の問い合わせ）。無ければ `Place.create` で作る。
  寄せた場所に、DETECTED → USER（`Place.claimByUser`）・名前・施設・解決の記録を付ける決まりは、場所の集約のメソッドが持つ。何も変えなければ保存しない。
  確保の結果（`AllocatedPlace`）は、作ったかを持つ。
- **新しい場所の id は保存の前に振る**（`UnitOfWorkScope.newId` → `IdIssuingRepository.nextId`）。`Place.create(id, …)` が `PlaceCreated(id)` を出す。
  data は `places` の `sqlite_sequence`（AUTOINCREMENT）といちばん大きい id の大きい方 + 1 を返し、その id で入れる（SQLite が `sqlite_sequence` を進める）。
  書き込みのロックの中なので競らない。同じ Unit of Work で振った id は Scope が覚え、重ならないものを返す。
- `PlaceCreated` を受けるポリシー（地域の解決を積む）は #369 で足す。
- `Track`・`Plan` は今のまま（作ったことを id 入りのイベントで出す要がまだ無い）。

## Alternatives（検討した没案）

- **id を null で作り、保存の後で Unit of Work が集約に id を入れてからイベントを出す（JPA と同じ形）** … → **却下**。`Place.id` が null を取るようになり、
  ポリシー・アプリケーションサービスの多くの箇所に「保存済みのはず」の確かめが要る。「保存すると集約の中身が変わる」暗黙の動きが Unit of Work に入る。
- **`Plan` と同じく、保存の後に読み直してからイベントを出すメソッドを呼ぶ** … → **却下**。作ることと「作った」と言うことが 2 段に分かれ、呼び忘れると積み忘れる。
- **作る道を data の 1 つの関数にまとめ、その中でアウトボックスにも書く** … → **却下**。data に「作ると裏で書く」暗黙の動きが残り、決まりが集約の外に散ったままになる。
- **確保を場所の集約のメソッドにする** … → **却下**。寄せ先を探すには、ほかの場所（30m 以内・施設の持ち主）を読む必要があり、集約はクエリを持たない（ADR-0068）。

## Consequences（結果・トレードオフ）

- 作る道が 1 つになり、作ったことがイベントになる。#369 はこれを受けて地域の解決を積める。
- 「今ここを立ち寄り」で作ったかは確保の結果で決まり、端末の時計によらない。
- 作った場所も Unit of Work の控えに入り、取り消しで一緒に消える。
- Room の自動の採番に頼らず、自分で次の id を求める（`sqlite_sequence` に頼る）。振っただけで保存しなかった id は、次の書き込みでまた振られる（消した場所の id は使い直さない）。
- 集約の作り方が 2 通りになる（場所は id を先に振る・経路と計画は保存で振る）。作ったことをイベントにする集約が増えたら、そちらも先に振る形にそろえる。
