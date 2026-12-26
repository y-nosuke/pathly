# ADR（アーキテクチャ決定記録）

設計上の**決定とその背景**を、1 決定 1 ファイルで残す。
「今どうなっているか」は `../designs/` の設計書に、「**なぜそう決めたか・どの案を捨てたか**」はここに置く。

## 使い方

- 設計上の分かれ道で 1 つ決めたら、[template.md](template.md) をコピーして `NNNN-短い題名.md` を作る。
- 番号は連番（`0001`, `0002`, …）。決定は**上書きしない**。あとで覆したら、新しい ADR を書いて
  古い ADR の Status を「Superseded by NNNN」にする（決定の変遷を消さず残す）。
- **軽く保つのがコツ**。迷ったら書かない。1 枚は短くてよい。
- 実装より**あとから書いてもよい**。設計書に経緯が溜まってきたら、ここへ移す（Date は決定した日、
  遡って書いたことを併記する）。

## 一覧

| #                                                                      | 題名                                                                                                                                      | Status             |
| ---------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- | ------------------ |
| [0001](0001-place-data-separation.md)                                  | 場所データを Google 由来とユーザー入力に分離する（v7）                                                                                    | Accepted           |
| [0002](0002-incremental-live-stop-detection.md)                        | 記録中の立ち寄り検出を境界以降のインクリメンタルにする（削除の復活防止）                                                                  | Accepted           |
| [0003](0003-track-name-and-favorite.md)                                | 経路に名前・お気に入りを持たせ、立ち寄り件数は集計で出す（v8）                                                                            | Accepted           |
| [0004](0004-capture-all-gps-fields-and-batch.md)                       | GPS はバッチ全点を保存し、Location の付随情報も取りこぼさない（v9）                                                                       | Accepted           |
| [0005](0005-place-source-and-lifecycle.md)                             | 場所に由来（source）を持たせ、自動回収は検出由来のみにする（v10）                                                                         | Accepted           |
| [0006](0006-place-identity-by-googleplaceid.md)                        | ユーザー操作の場所同定を施設の同一性（googlePlaceId）優先にする                                                                           | Accepted           |
| [0007](0007-reassign-stop-this-visit-only.md)                          | 誤検知の立ち寄りは「この訪問だけ」正しい場所へ付け替える（Model B）                                                                       | Accepted           |
| [0008](0008-registered-places-on-map.md)                               | 登録済みの場所を地図に出し、紐付け・近接確認・Google 座標採用・起動時解決                                                                 | Accepted           |
| [0009](0009-map-tap-behavior.md)                                       | 地図タップの挙動を統一（表示 ON=そのまま新規／OFF=近接確認、半径 50m）                                                                    | Accepted           |
| [0010](0010-non-modal-map-sheets.md)                                   | 地図の上に出すシートは非モーダル（自前）にする                                                                                            | Accepted           |
| [0011](0011-place-coordinate-source.md)                                | 場所の座標は Places の施設座標を使い、地図アイコンの位置には合わせない                                                                    | Accepted           |
| [0012](0012-non-destructive-reanalysis.md)                             | 再解析・再補正は破壊的にやり直さず、追加提案（非破壊・opt-in）にする                                                                      | Accepted           |
| [0013](0013-separate-place-stop-wishlist-tables.md)                    | 場所・立ち寄り・行きたいを別テーブルに分け、places を静的に保つ                                                                           | Accepted           |
| [0014](0014-place-naming-cost-policy.md)                               | 自動命名は Places を使い、オンライン時・place 1 件 1 回に限る                                                                             | Accepted           |
| [0015](0015-bake-track-distance.md)                                    | 経路の総移動距離は確定時に焼き込み、一覧では点をロードしない（v11）                                                                       | Accepted           |
| [0016](0016-allow-device-backup.md)                                    | 端末の自動バックアップは既定のまま許容する                                                                                                | Accepted           |
| [0017](0017-normalize-place-category.md)                               | 場所の業種は機械可読な code を正としてマスタに正規化する（v13）                                                                           | Accepted           |
| [0018](0018-marker-shape-conveys-certainty.md)                         | 地図マーカーは「確定＝丸／これから決める＝ピン」を形で表す                                                                                | Accepted           |
| [0019](0019-single-place-editor.md)                                    | 登録済みの場所の編集画面を1つに統一する（入口だけを変える）                                                                               | Accepted           |
| [0020](0020-visited-independent-from-wishlist.md)                      | 訪問済みを行きたいから独立させ、別テーブルに持つ（v14）                                                                                   | Accepted           |
| [0021](0021-stop-recording-durably.md)                                 | 記録の停止は確定を待たせて見せ、停止後は自己回復させない                                                                                  | Accepted           |
| [0022](0022-do-not-bridge-gaps.md)                                     | GPS が取れなかった区間は、線では繋がず距離では直線で補う                                                                                  | Accepted           |
| [0023](0023-place-identity-and-coordinate-anchor.md)                   | 場所の同一性は不変なアンカー座標と googlePlaceId で決める                                                                                 | Accepted           |
| [0024](0024-stop-duration-edit-and-manual-merge.md)                    | 同じ場所への複数の立ち寄りは自動でまとめず、期間編集と手動統合に委ねる                                                                    | Accepted           |
| [0025](0025-one-place-per-google-facility.md)                          | ひとつの Google 施設を持てる場所は 1 つだけにする（v16）                                                                                  | Accepted           |
| [0026](0026-release-versioning-and-signing.md)                         | 版は git のタグから決め、開発版を別アプリに分け、リリース版は専用鍵で署名                                                                 | Accepted           |
| [0027](0027-data-export-import.md)                                     | データの書き出しは DB の写しを zip に、読み込みは再起動して全部入れ替える                                                                 | Accepted           |
| [0028](0028-cluster-registered-place-markers.md)                       | 登録済みの場所のマーカーは自前の計算でまとめ、地図ライブラリの Clustering は使わない                                                      | Accepted           |
| [0029](0029-place-region-by-geocoder.md)                               | 場所の地域（都道府県・市区町村）は、場所の座標から Geocoder で引いて places の列に持つ                                                    | Accepted           |
| [0030](0030-overseas-region-by-country-and-city.md)                    | 海外の場所の地域は、国 → 都市で持ち、州は絞り込みに使わない                                                                               | Accepted           |
| [0031](0031-list-filters-in-a-panel.md)                                | 一覧の絞り込みは、一覧の先頭に開く欄にまとめ、効いている条件だけをチップで出す                                                            | Accepted           |
| [0032](0032-jump-to-region-by-places-autocomplete.md)                  | 記録画面の「地域へ移動」は、Places の Autocomplete を地域に絞って使い、入口は「検索して登録」と分ける                                     | Accepted           |
| [0033](0033-history-map-shows-selected-tracks.md)                      | 履歴の地図表示は、絞り込んだ経路のうち選んだものだけを重ね、選び方は「この範囲の経路」と揃える                                            | Accepted           |
| [0034](0034-no-same-facility-check-on-empty-tap.md)                    | 空き地点から場所を作るときは施設を問い合わせず、同じ施設の場所があっても確認しない                                                        | Accepted           |
| [0035](0035-keep-crash-reports-on-device.md)                           | 異常終了の原因は端末の中にだけ残し、設定画面から本人がコピーして渡す                                                                      | Accepted           |
| [0036](0036-wishlist-ends-on-visit-and-keeps-history.md)               | 行きたいは立ち寄りの記録で終わらせ、終わった行きたいは別テーブルに履歴として残す（v20）                                                   | Accepted           |
| [0037](0037-ask-merge-or-keep-separate-on-same-facility.md)            | 同じ施設と分かった場所は、まとめるか別のまま残すかをユーザーに選んでもらう（v21）                                                         | Accepted           |
| [0038](0038-screen-layouts-four-corners-and-tool-row.md)               | 地図の画面は四隅で役割を固定し、一覧の画面は見出しとツール行にそろえる                                                                    | Accepted           |
| [0039](0039-one-search-box-for-places-and-regions.md)                  | 地図の検索窓は 1 つにし、施設（登録）と地域（移動）の候補を一緒に出す                                                                     | Accepted           |
| [0040](0040-design-tokens-indigo-fixed-colors.md)                      | 画面の色・文字・余白・角丸・影を Pathly のトークンに決め、壁紙の色は設定で選べるようにする                                                | Accepted           |
| [0041](0041-adopt-material3-expressive-after-stable.md)                | Material 3 Expressive を使い、Compose Material 3 の 1.5.0 安定版が来てから入れる                                                          | Accepted           |
| [0042](0042-primary-action-moves-with-sheet.md)                        | 地図の画面の主役はシートと一緒に動き、シートを畳めば隠れる。シートはタップでも開け閉めする                                                | Accepted           |
| [0043](0043-multiple-region-markers-kept-in-memory.md)                 | 地域の目印は数を限らず並べ、チップは左上に縦に 5 つまで出して残りは 1 つにまとめる。保存はしない                                          | Accepted           |
| [0044](0044-record-start-stop-inside-sheet.md)                         | 記録画面の開始・停止は記録のシートの中に置き、地図の上には出さない（0042 の一部を置き換え）                                               | Accepted           |
| [0045](0045-region-header-map-fits-whole-region.md)                    | 場所一覧の地域の見出しから地図で見るときは、絞り込みを変えずに地域全域へ寄せ、範囲は Places で引く                                        | Accepted           |
| [0046](0046-region-boundaries-by-data-driven-styling.md)               | 選んだ地域の境界は Maps SDK の境界のスタイルで描き、マップ ID は境界を描く地図だけに付け、描いている間だけ地図を明るくする                | Accepted           |
| [0047](0047-reorder-region-chips-by-drag.md)                           | 地名のチップは縦のドラッグで並べ替え、「他 N 件」とも出し入れできる。並べた順も保存しない                                                 | Accepted           |
| [0048](0048-screens-use-domain-except-device-features.md)              | 画面は設定と場所の検索を domain 越しに使い、端末の機能だけ data を直接使う                                                                | Accepted           |
| [0049](0049-split-place-repository-by-responsibility.md)               | 場所と立ち寄りの Repository は窓口ごと 3 つに分け、ロックと状態は 1 つを共有する                                                          | Superseded by 0075 |
| [0050](0050-plans-as-ordered-items-with-optional-dates.md)             | 計画は場所を参照する行の並びとして別のテーブルに持ち、日付は後から付け、「行った」は立ち寄りから求める（v22・v23）                        | Accepted           |
| [0051](0051-plan-tab-and-overlay-on-maps.md)                           | 計画のタブを足して 5 つにし、計画は番号と直線で地図に描き、記録画面と計画の詳細で記録中の経路と重ねて見る                                 | Accepted           |
| [0052](0052-plan-edits-saved-explicitly-with-drafts.md)                | 計画の編集は「保存」で確定し、途中は下書きとして残せる                                                                                    | Accepted           |
| [0053](0053-confirm-only-what-cannot-be-undone.md)                     | 確認ダイアログは戻せない操作だけに出し、戻せる削除は取り消しのスナックバーで、組み立てる編集は「保存」で確定する                          | Accepted           |
| [0054](0054-plan-status-and-version-history.md)                        | 計画は状態を列に持ち、保存のたびの版と状態の変化を別の表に履歴として残す                                                                  | Accepted           |
| [0055](0055-stop-marker-label-with-category-icon.md)                   | 立ち寄りの印の名札に業種のアイコンを付け、引いた地図では番号だけにする                                                                    | Accepted           |
| [0056](0056-button-and-dialog-conventions.md)                          | ボタンは「やめる」「動詞の確定」にそろえ、ダイアログのボタンは字だけで確定を右（縦なら上）に置く                                          | Accepted           |
| [0057](0057-tracking-sheet-tabs.md)                                    | 記録画面の下のシートを「記録・履歴・計画」のタブで切り替え、経路と計画を重ねる入口をレイヤーからシートへ移す                              | Accepted           |
| [0058](0058-names-saved-with-the-detail-screen.md)                     | 名前は、その対象の詳細の中では画面の［保存］で確定し、ほかの画面からはすぐ入れる                                                          | Accepted           |
| [0059](0059-plan-track-links-saved-with-the-plan.md)                   | 計画の詳細での経路の結び付け・外しも、計画の［保存］で確定する（一つ戻す・下書きにも入る）                                                | Accepted           |
| [0060](0060-plans-are-completed-by-hand-when-asked.md)                 | 完了は自動で付けず、記録を止めたとき・保存で新しく条件に当たったときに聞き、詳細に帯を出す                                                | Accepted           |
| [0061](0061-claude-md-keeps-only-always-needed-rules.md)               | CLAUDE.md には「どの作業でも守らないと事故になるもの」だけを置き、詳細はリンク先とスキルに任せる                                          | Accepted           |
| [0062](0062-spec-scenarios-and-test-references.md)                     | 仕様の振る舞いは場面で書き、テストは仕様の節を指し、その切れを機械で見る。SDD のツールは入れない                                          | Accepted           |
| [0063](0063-larger-wishlist-flag-on-map-markers.md)                    | 地図のマーカーは色で訪問済みかどうか・旗で行きたいかを示し、いま行きたいの旗を大きく・行きたいで行ったの旗を琥珀にする                    | Accepted           |
| [0064](0064-fulfill-wish-without-record.md)                            | 記録の無い訪問は、場所の編集の「記録なしで行った」で行きたいを終え、行った日は任意にする（v26）                                           | Accepted           |
| [0065](0065-restore-wish-when-its-stop-is-lost.md)                     | 行きたいの履歴に終わらせた立ち寄りを持たせ、その立ち寄りが無くなったら行きたいに戻す（v26）                                               | Accepted           |
| [0066](0066-edit-screens-save-in-one-transaction-with-saving-phase.md) | 編集を溜めて保存する画面は、1 つのトランザクションで書き、保存中も押したときの値を見せる                                                  | Accepted           |
| [0067](0067-domain-driven-design-with-cqrs-and-events.md)              | ドメイン層を DDD で作り込み、書き込みは集約・読み出しはクエリに分け、集約をまたぐ決まりはドメインイベントでつなぐ                         | Accepted           |
| [0068](0068-aggregates-place-track-plan-recording.md)                  | 集約は「場所」「経路」「計画」「記録」の 4 つに切り、ほかの集約は id で指し、書き足すだけの記録は集約の外に置く                           | Accepted           |
| [0069](0069-recording-aggregate-and-raw-points-as-facts.md)            | 記録中の状態は「記録」の集約に閉じ、GPS の生の点は書き足すだけの事実の列、補正の点と立ち寄りの検出はそこから作る投影にする                | Accepted           |
| [0070](0070-unit-of-work-undo-and-cross-aggregate-foreign-keys.md)     | 取り消しは Unit of Work が控えた集約の前の姿を 1 件だけ戻し、集約をまたぐ外部キーは DB に書き換えさせずコミットのときに確かめるだけにする | Accepted           |
| [0071](0071-architecture-tests-with-konsist.md)                        | コードの約束は Konsist のアーキテクチャテストで止め、Room のスキーマの上書きは identityHash で見る                                        | Accepted           |
| [0072](0072-recording-aggregate-persisted-in-recordings-table.md)      | 記録中の集約の状態は全部 `recordings` の表に保存し、生の点は Unit of Work の前に書き、記録を終えるのは 1 つの Unit of Work にする         | Accepted           |
| [0073](0073-place-allocation-and-id-before-save.md)                    | 場所を作る道は場所の確保（ドメインサービス）1 つにし、新しい場所の id は保存の前に振って、作ったときに `PlaceCreated` を出す              | Accepted           |
| [0074](0074-place-resolution-outbox.md)                                | 場所の名前・地域の解決は、Unit of Work の中でアウトボックスの表に積み、WorkManager がロックの外で引いて結果だけを書く                     | Accepted           |
| [0075](0075-read-side-queries-and-gateways.md)                         | 画面の読み出しは `domain/query` のクエリ、外への通信は `domain/gateway` に置き、`〜Repository` は集約の Repository だけにする             | Accepted           |
| [0076](0076-sort-domain-types-by-concept.md)                           | domain の型は誰が使うかで置き場を決め、寄せ集めの `domain/model` を置かない                                                               | Accepted           |
| [0077](0077-uuid-ids-issued-by-the-app.md)                             | id は UUIDv7 にしてアプリが作ったときに振り、中の連番の行は INTEGER のままにする（0073 の id の振り方を置き換え）                         | Accepted           |
| [0078](0078-operation-placement-by-target-and-one-entry.md)            | 脇役は何に対する操作かで置き場所を決め、⋮ には見えている入口と重なる操作を置かない（0038 の脇役・しまうの置き場所を置き換え）             | Accepted           |
| [0079](0079-merge-places-pick-then-confirm.md)                         | 手で場所をまとめるときは、残す場所を選んでから［まとめる］で確定し、向きを図で見せる                                                      | Accepted           |
| [0080](0080-plan-draft-kept-when-screen-hidden.md)                     | 計画の詳細は、どこから離れても変えた中身を聞かずに下書きに残す（0052 の戻るときに聞くを置き換え）                                         | Accepted           |
| [0081](0081-track-detail-edits-saved-by-replaying-operations.md)       | 経路詳細の編集は操作を溜め、［保存］で最新の経路に順に当てて 1 回で書く                                                                   | Accepted           |
| [0082](0082-fulfill-wish-at-chosen-stop.md)                            | 行きたいを終える「行った…」で、その場所の立ち寄りを選んで経路に結び付けられる（0064・0065 を補う）                                        | Accepted           |
| [0083](0083-keep-map-poi-id-apart-from-places-id.md)                   | 地図のアイコンの ID を、Places API の ID と別の表 `google_map_pois` に持ち、押したら確かめて覚える（v33）                                 | Accepted           |
