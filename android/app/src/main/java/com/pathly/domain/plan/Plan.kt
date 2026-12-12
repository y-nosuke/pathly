package com.pathly.domain.plan

import com.pathly.domain.model.PlanStatus
import com.pathly.domain.model.PlanStatusReason
import com.pathly.domain.model.PlanStatusRules
import com.pathly.domain.model.PlanTrackSource
import com.pathly.domain.model.PlanVersionReason
import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import java.time.Instant

/**
 * 計画の集約（→ adr/0068・docs/designs/domain-model.md の「計画」）。中身（[PlanContent]）・状態・「完了にしますか？」を聞くか・
 * 結び付いた経路を持ち、計画の決まり（→ docs/specs/plans.md）を守る。
 *
 * 画面の読み出しの `com.pathly.domain.model.Plan`・`PlanDetail` とは別物。下書きは別の集約（[PlanDraft]）。
 *
 * - 自動の状態は「結び付いた経路があるか」だけで決まる（→ adr/0060）。完了・中止は手で付けたもので、自動では変えない。
 * - 保存（[revise]）は [PlanSaved] を 1 つだけ出し、その保存で状態が変わったら、それも [PlanSaved] に入れる（版にひも付けるため）。
 *   保存の外で状態が変わったら [PlanStatusChanged] を出す。版・状態の変化の行は、これを受けて投影が書き足す。
 * - **1 つの経路は 1 つの計画にだけ結び付く**。ほかの計画から付け替えるときは、アプリケーションサービスが元の計画で [unlinkTrack] してから保存する
 *   （`plan_tracks` の主キーが経路の id なので、ポリシーでは間に合わない）。
 * - 「今」は呼び出し側が渡す（テストで時刻を決められるように）。
 *
 * コンストラクタは Repository が DB から組み立てるためのもの。新しい計画は [create] で作る。
 */
class Plan(
  override val id: PlanId?,
  content: PlanContent,
  status: PlanStatus,
  statusChangedAt: Instant,
  completionPromptOff: Boolean,
  tracks: List<PlanTrack>,
  val createdAt: Instant,
  updatedAt: Instant,
) : AggregateRoot<PlanId>() {

  /** 中身（題名・メモ・日付・日数・行）。いつも決まりを当てた姿（[PlanContent.arranged]）。 */
  var content: PlanContent = content
    private set

  var status: PlanStatus = status
    private set

  /** 状態が実際に変わった時刻。 */
  var statusChangedAt: Instant = statusChangedAt
    private set

  /** 「完了にしますか？」を聞くのをやめたか。 */
  var completionPromptOff: Boolean = completionPromptOff
    private set

  /** 結び付いた経路。 */
  var tracks: List<PlanTrack> = tracks.toList()
    private set

  var updatedAt: Instant = updatedAt
    private set

  val linkedTrackIds: Set<TrackId> get() = tracks.mapTo(LinkedHashSet()) { it.trackId }

  // ---- 保存 ----

  /**
   * 計画を保存する（→ docs/specs/plans.md の「保存と下書き」）。中身に決まりを当てて書き換え、[unlink] の結び付きを外し、
   * [link] の経路を手で結び付ける（もう結び付いている経路は、結び付き方を変えない）。その後で自動の状態を求め直す。
   *
   * [link] の経路がほかの計画に結び付いていれば、先にアプリケーションサービスが元の計画から外しておく。
   * 中身が前の版と同じかは投影が見る（ここはいつも [PlanSaved] を出す）。
   */
  fun revise(content: PlanContent, link: Collection<TrackId>, unlink: Collection<TrackId>, now: Instant) {
    this.content = content.arranged()
    val toLink = link.filter { it !in linkedTrackIds }
    tracks = tracks.filter { it.trackId !in unlink.toSet() } + toLink.map { PlanTrack(it, PlanTrackSource.MANUAL) }
    updatedAt = now
    // 結び付きで状態が変わることがある（経路が付けば旅行中、すべて外れれば準備中）。
    val reason = if (toLink.isNotEmpty()) PlanStatusReason.LINKED else PlanStatusReason.UNLINKED
    record(PlanSaved(requireId(), now, recompute(reason, now)))
  }

  // ---- 場所の行（場所をまとめた・消したとき → ポリシーから） ----

  /**
   * [from] の場所の行を、すべて [into] の場所の行にする（場所をまとめた → adr/0037・0050）。行の id・日・順番・時刻・メモは変えない。
   * 理由付きの版を残すため、[PlanSaved]（[PlanVersionReason.PLACE_MERGED]）を出す。手で直したのではないので、更新日時は変えない。
   *
   * @return 付け替えた行があれば true。無ければ false で、何も変えない。
   */
  fun repointPlace(from: PlaceId, into: PlaceId, now: Instant): Boolean {
    if (from == into || content.items.none { it.placeId == from }) return false
    content = content.copy(items = content.items.map { if (it.placeId == from) it.copy(placeId = into) else it })
    record(PlanSaved(requireId(), now, statusChange = null, reason = PlanVersionReason.PLACE_MERGED))
    return true
  }

  /**
   * [placeId] の場所の行を消す（場所を消した → docs/specs/plans.md の「計画で使っている場所」）。残る行の順番は詰める。
   * 理由付きの版を残すため、[PlanSaved]（[PlanVersionReason.PLACE_DELETED]）を出す。手で直したのではないので、更新日時は変えない。
   *
   * @return 消した行があれば true。無ければ false で、何も変えない。
   */
  fun removePlace(placeId: PlaceId, now: Instant): Boolean {
    if (content.items.none { it.placeId == placeId }) return false
    content = content.copy(items = content.items.filter { it.placeId != placeId }).arranged()
    record(PlanSaved(requireId(), now, statusChange = null, reason = PlanVersionReason.PLACE_DELETED))
    return true
  }

  // ---- 結び付き ----

  /**
   * 経路を結び付ける（すぐ入る。記録の開始で使う → docs/specs/plans.md の「記録の開始で聞く」）。もう結び付いていれば結び付き方を [source] にする。
   * ほかの計画から付け替えるときは、先に元の計画から外しておく（[revise] と同じ）。
   */
  fun linkTrack(trackId: TrackId, source: PlanTrackSource, now: Instant) {
    tracks = tracks.filter { it.trackId != trackId } + PlanTrack(trackId, source)
    recompute(PlanStatusReason.LINKED, now)?.let { record(PlanStatusChanged(requireId(), it)) }
  }

  /**
   * 経路の結び付きを外し、状態を求め直す。[reason] は、手で外した・付け替えで外れたなら [PlanStatusReason.UNLINKED]、
   * 経路を消したなら [PlanStatusReason.TRACK_DELETED]。結び付いていなければ何もしない。
   */
  fun unlinkTrack(trackId: TrackId, reason: PlanStatusReason, now: Instant) {
    if (trackId !in linkedTrackIds) return
    tracks = tracks.filter { it.trackId != trackId }
    recompute(reason, now)?.let { record(PlanStatusChanged(requireId(), it)) }
  }

  // ---- 状態（→ docs/specs/plans.md の「計画の状態」） ----

  /** 手で完了・中止にする（準備中・旅行中のときだけ。ほかは何もしない）。 */
  fun finish(status: PlanStatus, now: Instant) {
    require(status == PlanStatus.DONE || status == PlanStatus.CANCELLED) { "手で付けられるのは完了・中止だけ" }
    if (!canFinishManually) return
    change(PlanStatusTransition(status, PlanStatusReason.MANUAL, now))
  }

  /** 手で付けた完了・中止を取り消し、自動の状態に戻す（完了・中止のときだけ）。 */
  fun undoFinish(now: Instant) {
    if (!canUndoManually) return
    change(PlanStatusTransition(PlanStatusRules.autoStatus(tracks.isNotEmpty()), PlanStatusReason.UNDO, now))
  }

  /** 「完了にしますか？」を、この計画ではもう聞かない。 */
  fun turnOffCompletionPrompt() {
    completionPromptOff = true
  }

  val canFinishManually: Boolean get() = status == PlanStatus.PLANNING || status == PlanStatus.TRAVELING

  val canUndoManually: Boolean get() = status == PlanStatus.DONE || status == PlanStatus.CANCELLED

  // ---- 消す ----

  /** 計画を消す（行・結び付きも一緒に消える）。行を消すのは Unit of Work。下書きはアプリケーションサービスが一緒に消す。 */
  fun delete() {
    record(PlanDeleted(requireId()))
  }

  /** 自動の状態を求め直し、変わったら書き換えて、その変化を返す（完了・中止は変えない → adr/0060）。 */
  private fun recompute(reason: PlanStatusReason, now: Instant): PlanStatusTransition? {
    if (status == PlanStatus.DONE || status == PlanStatus.CANCELLED) return null
    val next = PlanStatusRules.autoStatus(tracks.isNotEmpty())
    if (next == status) return null
    return PlanStatusTransition(next, reason, now).also { apply(it) }
  }

  private fun change(transition: PlanStatusTransition) {
    apply(transition)
    record(PlanStatusChanged(requireId(), transition))
  }

  private fun apply(transition: PlanStatusTransition) {
    status = transition.status
    statusChangedAt = transition.at
  }

  private fun requireId(): PlanId = checkNotNull(id) { "保存していない計画" }

  companion object {
    /**
     * 新しい計画（準備中・結び付きなし）。保存すると id が付くので、続けて [revise] するときは返った id で読み直す
     * （イベントに計画の id が要るため）。
     */
    fun create(content: PlanContent, now: Instant): Plan = Plan(
      id = null,
      content = content.arranged(),
      status = PlanStatus.PLANNING,
      statusChangedAt = now,
      completionPromptOff = false,
      tracks = emptyList(),
      createdAt = now,
      updatedAt = now,
    )
  }
}

/** 計画に結び付いた経路（`plan_tracks` の 1 行）。[source] は結び付き方（記録の開始で選んだ・手で）。 */
data class PlanTrack(val trackId: TrackId, val source: PlanTrackSource)
