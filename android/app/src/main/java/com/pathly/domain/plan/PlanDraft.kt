package com.pathly.domain.plan

import com.pathly.domain.shared.AggregateRoot
import com.pathly.domain.shared.PlanDraftId
import com.pathly.domain.shared.PlanId
import com.pathly.domain.shared.TrackId
import java.time.Instant

/**
 * 計画の下書き（保存していない編集の途中 → docs/specs/plans.md の「保存と下書き」・adr/0068）。計画とは別の集約で、
 * 計画の決まりを守らなくてよい（編集の途中の姿をそのまま残す）。
 *
 * - [planId] は保存済みの計画（null は一度も保存していない新しい計画）。1 つの計画に下書きは 1 つ。
 * - 行は場所を id で指すだけ（読むときに場所が消えていれば、読み出しが落とす）。
 * - 計画を消すときは、アプリケーションサービスが下書きも消す（`plan_drafts.planId` の外部キーは、コミットのときに確かめるだけ）。
 *
 * @property unlinkTrackIds 外す予定の経路（保存したときに外す）。
 * @property linkTrackIds 結び付ける予定の経路（保存したときに結び付ける）。
 */
class PlanDraft(
  override val id: PlanDraftId,
  val planId: PlanId?,
  content: PlanContent,
  unlinkTrackIds: Set<TrackId>,
  linkTrackIds: Set<TrackId>,
  updatedAt: Instant,
) : AggregateRoot<PlanDraftId>() {

  var content: PlanContent = content
    private set
  var unlinkTrackIds: Set<TrackId> = unlinkTrackIds.toSet()
    private set
  var linkTrackIds: Set<TrackId> = linkTrackIds.toSet()
    private set
  var updatedAt: Instant = updatedAt
    private set

  /** 下書きを書き直す（中身はそのまま残す）。 */
  fun rewrite(content: PlanContent, unlinkTrackIds: Set<TrackId>, linkTrackIds: Set<TrackId>, now: Instant) {
    this.content = content
    this.unlinkTrackIds = unlinkTrackIds.toSet()
    this.linkTrackIds = linkTrackIds.toSet()
    updatedAt = now
  }

  companion object {
    /** 新しい下書き（[planId] が null なら、一度も保存していない計画の下書き）。 */
    fun create(
      planId: PlanId?,
      content: PlanContent,
      unlinkTrackIds: Set<TrackId>,
      linkTrackIds: Set<TrackId>,
      now: Instant,
      id: PlanDraftId = PlanDraftId.new(),
    ): PlanDraft = PlanDraft(id, planId, content, unlinkTrackIds, linkTrackIds, now)
  }
}
