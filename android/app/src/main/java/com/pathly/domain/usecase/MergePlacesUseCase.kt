package com.pathly.domain.usecase

import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.query.PlanLinkQueries
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.UndoToken
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.util.Logger
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 場所をまとめる手順（→ adr/0037・docs/specs/places.md の「手で場所をまとめる」）。手でまとめる・同じ施設と分かって聞いたうえでまとめる・
 * 名前の解決で同じ施設と分かって聞かずにまとめる、のどれもここを通る。
 *
 * Unit of Work の中で、残る場所（[Place.absorb]）が消える場所を吸い込み、消える場所を消すと登録する（`PlaceMerged`）。
 * 立ち寄り・計画の行は `PlaceMerged` を受けたポリシーが付け替え、付け替えた立ち寄りから行きたいの見直しが続く。
 * 消える場所の行が消えるのは、ポリシーを回し終えた後・コミットの前。付け替えが漏れたら外部キーの違反で全部戻る。
 * 記録中の立ち寄り中が使っている場所は、`PlaceMerged` を受けたポリシーが記録中の集約を差し替える（取り消すと控えで戻る）。
 */
@Singleton
class MergePlacesUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val planLinks: PlanLinkQueries,
  private val clock: Clock,
) {

  private val logger = Logger("MergePlacesUseCase")

  /**
   * [fromPlaceId] を [intoPlaceId] にまとめる（[fromPlaceId] は消える）。取り消しの控えを取る。
   *
   * @return 取り消しの番号。どちらかが無い・同じ場所なら null（何も書かない）。
   */
  suspend fun merge(fromPlaceId: Uuid, intoPlaceId: Uuid): UndoToken? {
    val undoable = unitOfWork.runUndoable {
      val merged = mergeIn(this, PlaceId(fromPlaceId), PlaceId(intoPlaceId))
      if (merged) logger.i("Merged place $fromPlaceId into $intoPlaceId by user")
      merged
    }
    return undoable.undoToken.takeIf { undoable.result }
  }

  /**
   * 名前の解決で、[fromPlaceId] が [intoPlaceId] と同じ施設と分かったとき、聞かずにまとめてよければまとめる
   * （[Place.isMergeableWithoutAsking]。中身を入れた場所・計画に入っている場所はまとめない）。取り消しの控えは取らない（今と同じ）。
   *
   * [scope] は呼び出し側の Unit of Work（名前の解決の結果を書く Unit of Work → [ResolvePlaceNameUseCase]）。
   *
   * @return まとめたら true。まとめてよくない・どちらかが無いなら false（何も書かない）。
   */
  suspend fun mergeWithoutAsking(scope: UnitOfWorkScope, fromPlaceId: Uuid, intoPlaceId: Uuid): Boolean {
    val from = PlaceId(fromPlaceId)
    val place = scope.load(places, from) ?: return false
    if (!place.isMergeableWithoutAsking(inPlan = from in planLinks.loadPlacesInPlans(listOf(from)))) return false
    val merged = mergeIn(scope, from, PlaceId(intoPlaceId), loadedFrom = place)
    if (merged) logger.i("Merged place $fromPlaceId into $intoPlaceId (same facility)")
    return merged
  }

  /** 取り消す（[token] がもう新しくなければ何もしない → [UnitOfWork.undo]）。戻せたら true。 */
  suspend fun undo(token: UndoToken): Boolean = unitOfWork.undo(token)

  private suspend fun mergeIn(scope: UnitOfWorkScope, fromId: PlaceId, intoId: PlaceId, loadedFrom: Place? = null): Boolean {
    if (fromId == intoId) return false
    val from = loadedFrom ?: scope.load(places, fromId) ?: return false
    val into = scope.load(places, intoId) ?: return false
    if (!into.absorb(from, clock.instant())) return false
    // 消える方を先に保存する（外した施設を、残る方に付けるため。施設は 1 つの場所にしか付かない）。
    scope.save(places, from)
    scope.save(places, into)
    scope.delete(places, from)
    // 確かめる仕事は消える場所と一緒に消えるので、残る場所で積み直す。
    if (into.awaitsFacility) scope.defer(ResolvePlaceName(into.id))
    return true
  }
}
