package com.pathly.presentation.history

import com.pathly.domain.query.SameFacilityPending
import com.pathly.domain.query.StopView
import com.pathly.domain.query.WishlistFlag
import com.pathly.domain.usecase.StopCandidate
import java.util.Date
import kotlin.uuid.Uuid

// 経路詳細（[TrackDetailScreen]）に渡す引数のまとまり。場所の編集（PlaceEditUi）・立ち寄りの手での追加
// （ManualStopUi）と同じく、画面のまとまりごとに 1 つで渡す（引数を 1 つずつ並べると、どれが何の操作か追いにくい）。
// data class にして、中身が同じなら画面の再描画を省けるようにする（操作は ViewModel の関数参照で渡す）。

/** 立ち寄りの操作（一覧の行・まとめて選んだときの操作・期間の編集）。 */
data class TrackStopActions(
  /** 行の立ち寄りの場所の名前を変える（その場所の全ての訪問に効く）。 */
  val onEditPlaceName: (stop: StopView, name: String) -> Unit = { _, _ -> },
  /** この訪問のメモ（空なら消す）。 */
  val onEditNote: (stopId: Uuid, note: String?) -> Unit = { _, _ -> },
  /** 行の旗で、その場所の「行きたい」をワンタップで付け外しする（#92）。 */
  val onToggleWishlist: (stop: StopView) -> Unit = {},
  /** 滞在期間の手直し。GPS 点・補正後の点は触らない。 */
  val onUpdateDuration: (stopId: Uuid, arrival: Date, departure: Date) -> Unit = { _, _, _ -> },
  val onDelete: (stopIds: List<Uuid>) -> Unit = {},
  /** 同じ場所への複数の訪問を 1 件にまとめる（→ adr/0024）。判定は ViewModel/Repository 側。 */
  val onMerge: (stopIds: List<Uuid>) -> Unit = {},
  /** 直前の削除・まとめを取り消す（スナックバーの「取り消す」）。 */
  val onUndo: () -> Unit = {},
  /** 名前の無い立ち寄りの名前を Google から引き直す。 */
  val onResolveNames: () -> Unit = {},
  /** 立ち寄り中（まだ保存していない）のメモ（確定した立ち寄りに入る）。 */
  val onEditLiveNote: (note: String?) -> Unit = {},
  /** 立ち寄り中の到着時刻を直す。 */
  val onUpdateLiveArrival: (arrival: Date) -> Unit = {},
  /** 立ち寄り中をやめる（誤検知の取り消し）。 */
  val onDismissLive: () -> Unit = {},
)

/** 再解析（一覧に無い立ち寄りを探し直す）。[candidates] が null の間は再解析していない。 */
data class StopReanalysis(
  val candidates: List<StopCandidate>? = null,
  val onStart: () -> Unit = {},
  val onAdd: (List<StopCandidate>) -> Unit = {},
  val onDismiss: () -> Unit = {},
)

/**
 * 同じ施設の確認待ち（→ adr/0037）。[dialogOpen] の間、[pending] の先頭から 1 件ずつ聞く。
 * 「別の場所として残す」は場所の編集（PlaceEditUi.keepAsSeparatePlace）で行う。
 */
data class SameFacilityReview(
  val pending: List<SameFacilityPending> = emptyList(),
  val dialogOpen: Boolean = false,
  val onOpen: () -> Unit = {},
  val onDismiss: () -> Unit = {},
  val onMerge: (SameFacilityPending) -> Unit = {},
)

/**
 * 経路への編集の下書き（→ adr/0081）。名前・お気に入り・立ち寄りの編集（行の場所の名前・行きたいを含む）は溜めておき、シートの下端の［保存］で 1 回の書き込みで入れる。
 * 下端の操作の行には、一つ戻す・進める（↶ ↷）と［保存］を並べる（計画の詳細と同じ形）。
 *
 * @property hasChanges 保存済みの姿と違うか（［保存］を押せるか・戻るときに聞くか）。
 * @property wishlistFlags 保存済みと違う行きたいの旗（場所の id ごと。足したばかりの仮の場所を含む）。
 * @property onSave 保存する。書き終えたら、書けたかを添えて onDone を呼ぶ。
 */
data class TrackEditUi(
  val hasChanges: Boolean = false,
  val isSaving: Boolean = false,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val wishlistFlags: Map<Uuid, WishlistFlag> = emptyMap(),
  val onSave: (onDone: (saved: Boolean) -> Unit) -> Unit = { it(true) },
  val onUndo: () -> Unit = {},
  val onRedo: () -> Unit = {},
  val onDiscard: () -> Unit = {},
) {
  /** 下端の操作の行を出すか（押せるものがあるときだけ。書いている間も出したまま「保存中…」）。 */
  val showsActions: Boolean get() = hasChanges || canUndo || canRedo || isSaving
}
