package com.pathly.testing

import com.pathly.domain.plan.PlanContent
import com.pathly.domain.plan.withDates
import com.pathly.domain.plan.withMemoAdded
import com.pathly.domain.plan.withNote
import com.pathly.domain.plan.withPlacesAdded
import com.pathly.domain.plan.withTitle
import com.pathly.domain.query.PlanDetail
import com.pathly.domain.query.PlanPlace
import com.pathly.domain.query.PlanView
import com.pathly.domain.query.places
import com.pathly.domain.query.toContent
import com.pathly.domain.query.withContent
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.newUuid
import com.pathly.presentation.plans.PlanEditSnapshot
import com.pathly.presentation.plans.PlanEditState
import java.time.LocalDate
import java.util.Date
import kotlin.uuid.Uuid

// 画面で読む形（PlanDetail）の計画を、テストで手短に組むもの。編集の決まりは PlanContent のもの（domain/plan/PlanContentEdits.kt）を通す。
// ユニットテストと instrumented test はソースを分けているので、同じものを両方に置く（TestUuids と同じ）。

/** 一度も保存していない計画。 */
fun newPlanDetail(title: String, now: Date = Date()): PlanDetail = PlanView(Uuid.NIL, title, null, null, 1, now, now).withContent(PlanContent.empty(title), emptyMap())

private fun PlanDetail.edited(added: List<PlanPlace> = emptyList(), edit: PlanContent.() -> PlanContent): PlanDetail = plan.withContent(toContent().edit(), places + added.associateBy { it.placeId })

fun PlanDetail.withTitle(title: String): PlanDetail = edited { withTitle(title) }

fun PlanDetail.withNote(note: String?): PlanDetail = edited { withNote(note) }

fun PlanDetail.withDates(startDate: LocalDate?, dayCount: Int): PlanDetail = edited { withDates(startDate, dayCount) }

fun PlanDetail.withPlacesAdded(day: Int, places: List<PlanPlace>, newId: () -> Uuid = ::newUuid): PlanDetail = edited(places) { withPlacesAdded(day, places.map { PlaceId(it.placeId) }, newId) }

fun PlanDetail.withMemoAdded(day: Int, title: String, plannedTime: Int?, note: String?, id: Uuid): PlanDetail = edited { withMemoAdded(day, title, plannedTime, note, id) }

/** 保存済みの計画の id（一度も保存していなければ null）。 */
val PlanDetail.savedId: Uuid? get() = plan.id.takeIf { plan.isSaved }

/** [current] を編集している状態（[saved] は保存済みの計画、[persisted] は最後に書いた中身）。 */
fun planEditState(
  current: PlanDetail,
  saved: PlanDetail?,
  persisted: PlanDetail,
  draftId: Uuid? = null,
  unlinkTrackIds: Set<Uuid> = emptySet(),
  linkTrackIds: Set<Uuid> = emptySet(),
): PlanEditState = PlanEditState(
  current = PlanEditSnapshot(current.toContent(), unlinkTrackIds, linkTrackIds),
  saved = saved,
  persisted = PlanEditSnapshot(persisted.toContent()),
  draftId = draftId,
  places = saved?.places.orEmpty() + persisted.places + current.places,
)
