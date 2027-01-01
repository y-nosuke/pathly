package com.pathly.domain.usecase

import com.pathly.domain.gateway.PlaceNameLookup
import com.pathly.domain.place.Place
import com.pathly.domain.place.PlaceRepository
import com.pathly.domain.place.ResolvePlaceName
import com.pathly.domain.query.PlaceAllocationQueries
import com.pathly.domain.query.PlaceNameQueries
import com.pathly.domain.shared.Coordinate
import com.pathly.domain.shared.PlaceId
import com.pathly.domain.shared.TrackId
import com.pathly.domain.shared.UnitOfWork
import com.pathly.domain.shared.UnitOfWorkScope
import com.pathly.util.Logger
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.uuid.Uuid

/**
 * 場所の名前（施設）を Places で引いて、場所の集約に書く（→ adr/0014・0025・0037・0074）。
 *
 * **Places に問い合わせるのは Unit of Work の外**で、結果だけを Unit of Work で書く（ロックを持ったまま通信しない → adr/0067）。
 * 問い合わせている間に場所がまとめられた・消されたら、何も書かずに終える（正常）。
 *
 * 地図のアイコンで選んだ施設をまだ確かめていない場所（[Place.awaitsFacility]）は、座標の最寄りではなくアイコンの ID で引く（→ adr/0083）。
 *
 * - [resolveDeferred]: アウトボックスのワーカーから（後で処理するイベント [ResolvePlaceName]）。まだ引いていない場所だけ引く（1 つの場所に 1 回）。
 * - [resolveAgain]: 経路詳細の「場所を取得」から（ユーザーが待つので同期。引いたが見つからなかった場所も引き直す）。
 */
@Singleton
class ResolvePlaceNameUseCase @Inject constructor(
  private val unitOfWork: UnitOfWork,
  private val places: PlaceRepository,
  private val lookup: PlaceNameLookup,
  private val holders: PlaceAllocationQueries,
  private val targets: PlaceNameQueries,
  private val mergePlaces: MergePlacesUseCase,
  private val clock: Clock,
) {

  /** 1 つの場所を引いた結果。 */
  enum class Outcome {
    /** 施設を付けた・同じ施設の場所へまとめた・引くまでもなかった（もう引いてある・場所が無い）。 */
    DONE,

    /** 決められる施設が無かった（無い・競っている）。引いた記録だけ残した。 */
    NOT_FOUND,

    /** 同じ施設をほかの場所が持っていて、まとめられないので施設を付けなかった（確認待ち → adr/0037）。 */
    REFUSED,

    /** 問い合わせなかった（オフライン・失敗）。何も書いていない。後でまた引く。 */
    NOT_ATTEMPTED,
  }

  /**
   * アウトボックスの [ResolvePlaceName] を処理する。済んだら（[Outcome.NOT_ATTEMPTED] 以外）イベントを同じトランザクションで消す。
   * まだ引いていない場所だけ引く（解決の記録があれば問い合わせない → 何度積まれても呼び出しは増えない）。
   */
  suspend fun resolveDeferred(placeId: PlaceId): Outcome {
    val request = ResolvePlaceName(placeId)
    val target = unitOfWork.run {
      val place = load(places, placeId)?.takeIf { it.resolution == null }
      if (place == null) completeDeferred(request)
      place?.let(::LookupTarget)
    } ?: return Outcome.DONE
    return resolve(placeId, target, force = false, request)
  }

  /**
   * [trackId] の立ち寄りの、施設が付いていない場所を引き直す（手動。[PlaceNameQueries.loadPlacesWithoutFacility]）。
   *
   * @return 施設を付けられなかった件数（画面がまとめるかを聞き、決められなかったことを知らせるのに使う）。
   */
  suspend fun resolveAgain(trackId: Uuid): ResolveAgainResult {
    val found = unitOfWork.run {
      loadAll(places, targets.loadPlacesWithoutFacility(TrackId(trackId))).map { it.id to LookupTarget(it) }
    }
    val outcomes = found.map { (placeId, target) -> resolve(placeId, target, force = true, request = null) }
    return ResolveAgainResult(
      refused = outcomes.count { it == Outcome.REFUSED },
      notFound = outcomes.count { it == Outcome.NOT_FOUND },
    )
  }

  /**
   * 手で引き直した結果のうち、施設を付けられなかったもの。
   *
   * @property refused 同じ施設をほかの場所が持っていた件数（→ adr/0037）。
   * @property notFound 決められる施設が無かった件数（無い・競っている → adr/0097）。
   */
  data class ResolveAgainResult(val refused: Int, val notFound: Int)

  /**
   * [target] で引き、[placeId] の場所に書く。[force] が false なら、書く時点で解決の記録がもうあれば何もしない（ほかで引いた）。
   * [request] があれば、書くのと同じトランザクションで済んだことにする。
   */
  private suspend fun resolve(placeId: PlaceId, target: LookupTarget, force: Boolean, request: ResolvePlaceName?): Outcome {
    val result = lookUp(target)
    if (result == PlaceNameLookup.Result.NotAttempted) return Outcome.NOT_ATTEMPTED
    return unitOfWork.run {
      request?.let { completeDeferred(it) }
      val place = load(places, placeId) ?: return@run Outcome.DONE
      if (!force && place.resolution != null) return@run Outcome.DONE
      val now = clock.instant()
      when (result) {
        is PlaceNameLookup.Result.Found -> link(this, place, result, now)

        PlaceNameLookup.Result.NoMatch -> {
          // 見つからなかった印を付ける（以後、自動では引かない）。手動で引き直したときは、もう印があるのでそのまま。
          if (place.markFacilityResolved(now)) save(places, place)
          Outcome.NOT_FOUND
        }

        PlaceNameLookup.Result.NotAttempted -> error("上で返している")
      }
    }
  }

  /** 何で引くか。アイコンで選んだ施設ならアイコンの ID、そうでなければアンカーの最寄り。 */
  private class LookupTarget(place: Place) {
    val anchor: Coordinate = place.anchor
    val mapPoiIds: List<String> = if (place.facility == null) place.mapPois.map { it.id } else emptyList()
  }

  /** アイコンの ID は順に引き、見つかったものを使う。見つからなくても最寄りの施設にはしない（選んだ施設と違うものが付くため）。 */
  private suspend fun lookUp(target: LookupTarget): PlaceNameLookup.Result {
    if (target.mapPoiIds.isEmpty()) return lookup.lookup(target.anchor)
    var result: PlaceNameLookup.Result = PlaceNameLookup.Result.NoMatch
    for (id in target.mapPoiIds) {
      when (val r = lookup.lookupMapPoi(id)) {
        is PlaceNameLookup.Result.Found -> return r
        PlaceNameLookup.Result.NotAttempted -> result = r
        PlaceNameLookup.Result.NoMatch -> Unit
      }
    }
    return result
  }

  private suspend fun link(scope: UnitOfWorkScope, place: Place, found: PlaceNameLookup.Result.Found, now: Instant): Outcome {
    val placeId = place.id
    val googlePlaceId = found.facility.googlePlaceId
    val holder = holders.loadPlaceHolding(googlePlaceId)
    if (holder == null || holder == placeId) {
      place.linkFacility(found.facility, now)
      scope.save(places, place)
      return Outcome.DONE
    }
    // 同じ施設の場所がもうある: 中身の無い場所なら聞かずにまとめる（→ adr/0037）。
    if (mergePlaces.mergeWithoutAsking(scope, placeId.value, holder.value)) return Outcome.DONE
    // 名前・メモなどを入れた場所は勝手にまとめない。施設は 1 つの場所にしか付かないので、施設を付けずにどの施設か分かったことだけ記録する
    // （確認待ち。同じ問い合わせは繰り返さない → adr/0025）。
    logger.i("Skipped linking place ${placeId.value}: the same facility is already held by place ${holder.value}")
    place.refuseFacility(googlePlaceId, now)
    scope.save(places, place)
    return Outcome.REFUSED
  }

  private companion object {
    val logger = Logger("ResolvePlaceNameUseCase")
  }
}
